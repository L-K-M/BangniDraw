package ch.lkmc.bangnidraw.engine.gl.platform

import ch.lkmc.bangnidraw.IosFiles
import java.io.File
import java.nio.ByteBuffer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/** Engine assets from the app bundle, at Android's asset-relative paths. */
internal object BundleEngineAssets : EngineAssets {

    override fun readText(path: String): String? = file(path)?.readText()

    override fun decodeRgbaPng(path: String): DecodedPng? = try {
        file(path)?.let { decode(it.readBytes()) }
    } catch (e: Exception) {
        GlLog.e(TAG, "could not decode '$path'", e)
        null
    }

    private fun file(path: String): File? = File(IosFiles.bundle, path).takeIf { it.isFile }

    private fun decode(encoded: ByteArray): DecodedPng {
        val image = Image.makeFromEncoded(encoded)
        val info = ImageInfo(
            // The image's own color space: a conversion would move table values.
            ColorInfo(ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, image.imageInfo.colorInfo.colorSpace),
            image.width,
            image.height,
        )
        val bitmap = Bitmap()
        try {
            check(bitmap.allocPixels(info) && image.readPixels(bitmap)) { "decode failed" }
            val rowBytes = info.minRowBytes
            return RgbaPng(info.width, info.height, checkNotNull(bitmap.readPixels(info, rowBytes)))
        } finally {
            bitmap.close()
            image.close()
        }
    }

    private class RgbaPng(
        override val width: Int,
        override val height: Int,
        private val rgba: ByteArray,
    ) : DecodedPng {
        override val rowBytes: Int get() = width * LUT_CHANNELS
        override val premultiplied: Boolean get() = false

        override fun argbAt(x: Int, y: Int): Int {
            require(x in 0 until width && y in 0 until height) { "($x, $y) is outside ${width}x$height" }
            val at = (y * width + x) * LUT_CHANNELS
            fun channel(offset: Int) = rgba[at + offset].toInt() and 0xFF
            return (channel(3) shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
        }

        override fun copyRgbaInto(out: ByteBuffer) {
            out.put(rgba)
        }
    }

    private const val TAG = "EngineAssets"
    private const val LUT_CHANNELS = 4
}
