package android.graphics

import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import org.jetbrains.skia.Bitmap as SkiaBitmap
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode

/**
 * An 8-bit premultiplied RGBA bitmap over the Skia that Compose brings.
 *
 * The channel order is stated rather than probed: `RGBA_8888` is asked for by
 * name, so `BitmapLayoutProbe` finds GL's own order on every device.
 */
class Bitmap internal constructor(internal val skia: SkiaBitmap) {
    enum class Config { ARGB_8888 }
    enum class CompressFormat(internal val skia: EncodedImageFormat) {
        PNG(EncodedImageFormat.PNG),
        JPEG(EncodedImageFormat.JPEG),
    }

    val width: Int get() = skia.width
    val height: Int get() = skia.height
    val byteCount: Int get() = skia.rowBytes * skia.height

    fun copyPixelsFromBuffer(source: ByteBuffer) {
        val bytes = ByteArray(width * height * CHANNELS)
        source.get(bytes)
        check(skia.installPixels(skia.imageInfo, bytes, width * CHANNELS)) { "bitmap upload failed" }
    }

    fun copyPixelsToBuffer(target: ByteBuffer) {
        target.put(checkNotNull(skia.readPixels(skia.imageInfo, width * CHANNELS)) { "bitmap read failed" })
    }

    fun compress(format: CompressFormat, quality: Int, out: OutputStream): Boolean {
        val image = Image.makeFromBitmap(skia)
        try {
            val encoded = image.encodeToData(format.skia, quality) ?: return false
            out.write(encoded.bytes)
            return true
        } finally {
            image.close()
        }
    }

    /** Straight-alpha pixels in, premultiplied storage — as on Android. */
    fun setPixels(argb: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        require(x == 0 && y == 0 && width == this.width && height == this.height) {
            "only whole-bitmap writes are supported"
        }
        val bytes = ByteArray(width * height * CHANNELS)
        var at = 0
        for (row in 0 until height) {
            for (column in 0 until width) {
                val color = argb[offset + row * stride + column]
                val alpha = color ushr 24
                bytes[at++] = premultiply(color ushr 16 and 0xFF, alpha)
                bytes[at++] = premultiply(color ushr 8 and 0xFF, alpha)
                bytes[at++] = premultiply(color and 0xFF, alpha)
                bytes[at++] = alpha.toByte()
            }
        }
        check(skia.installPixels(skia.imageInfo, bytes, width * CHANNELS)) { "bitmap upload failed" }
    }

    /** The whole bitmap as straight-alpha ARGB. */
    fun getPixels(argb: IntArray) {
        require(argb.size == width * height) { "${argb.size} pixels for ${width}x$height" }
        val straight = skia.imageInfo.withColorAlphaType(ColorAlphaType.UNPREMUL)
        val bytes = checkNotNull(skia.readPixels(straight, width * CHANNELS)) { "bitmap read failed" }
        for (index in argb.indices) {
            fun channel(offset: Int) = bytes[index * CHANNELS + offset].toInt() and 0xFF
            argb[index] = (channel(3) shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
        }
    }

    private fun premultiply(channel: Int, alpha: Int): Byte = ((channel * alpha + 127) / 255).toByte()

    fun eraseColor(argb: Int) = skia.erase(argb)

    fun recycle() = skia.close()

    companion object {
        internal const val CHANNELS = 4

        internal fun info(width: Int, height: Int) = ImageInfo(
            width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB,
        )

        fun createBitmap(width: Int, height: Int, @Suppress("UNUSED_PARAMETER") config: Config): Bitmap {
            val skia = SkiaBitmap()
            check(skia.allocPixels(info(width, height))) { "could not allocate a ${width}x$height bitmap" }
            skia.erase(0)
            return Bitmap(skia)
        }

        fun createBitmap(argb: IntArray, width: Int, height: Int, config: Config): Bitmap =
            createBitmap(width, height, config).also { it.setPixels(argb, 0, width, 0, 0, width, height) }
    }
}

object BitmapFactory {
    /** Null for a missing or undecodable file. */
    fun decodeFile(path: String): Bitmap? = decode(path) { _, _ -> true }

    /** Also null when the header gives another size; nothing is decoded then. */
    fun decodeFile(path: String, expectedWidth: Int, expectedHeight: Int): Bitmap? =
        decode(path) { width, height -> width == expectedWidth && height == expectedHeight }

    private inline fun decode(path: String, accept: (Int, Int) -> Boolean): Bitmap? = runCatching {
        // Lazy: Skia reads the header here and the pixels in readPixels.
        val image = Image.makeFromEncoded(File(path).readBytes())
        try {
            if (!accept(image.width, image.height)) return null

            val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            check(image.readPixels(bitmap.skia)) { "decode failed" }
            bitmap
        } finally {
            image.close()
        }
    }.getOrNull()
}

class Canvas(bitmap: Bitmap) {
    private val skia = SkiaCanvas(bitmap.skia)

    fun drawColor(argb: Int) {
        skia.drawPaint(SkiaPaint().apply { color = argb })
    }

    fun drawBitmap(bitmap: Bitmap, left: Float, top: Float, paint: Paint?) =
        drawBitmap(
            bitmap,
            Rect(0, 0, bitmap.width, bitmap.height),
            RectF(left, top, left + bitmap.width, top + bitmap.height),
            paint,
        )

    fun drawBitmap(bitmap: Bitmap, source: Rect, target: RectF, paint: Paint?) {
        val image = Image.makeFromBitmap(bitmap.skia)
        try {
            skia.drawImageRect(
                image,
                SkiaRect.makeLTRB(
                    source.left.toFloat(), source.top.toFloat(), source.right.toFloat(), source.bottom.toFloat(),
                ),
                SkiaRect.makeLTRB(target.left, target.top, target.right, target.bottom),
                if (paint?.filtered == true) SamplingMode.LINEAR else SamplingMode.DEFAULT,
                SkiaPaint().apply { alpha = paint?.alpha ?: OPAQUE },
                true,
            )
        } finally {
            image.close()
        }
    }

    private companion object {
        const val OPAQUE = 255
    }
}

class Paint(flags: Int = 0) {
    internal val filtered = flags and FILTER_BITMAP_FLAG != 0
    var alpha: Int = 255

    companion object {
        const val FILTER_BITMAP_FLAG = 2
    }
}

class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int)

class RectF(val left: Float, val top: Float, val right: Float, val bottom: Float)

object Color {
    const val WHITE: Int = -1
}
