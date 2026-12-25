package ch.lkmc.bangnidraw.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import ch.lkmc.bangnidraw.IosFiles
import ch.lkmc.bangnidraw.engine.core.CanvasSize
import ch.lkmc.bangnidraw.engine.core.PerfConstants.TILE_BYTES
import ch.lkmc.bangnidraw.engine.core.PerfConstants.TILE_SIZE
import ch.lkmc.bangnidraw.engine.core.TileGrid
import ch.lkmc.bangnidraw.engine.core.TileKey
import ch.lkmc.bangnidraw.engine.core.TracingReference
import ch.lkmc.bangnidraw.engine.core.TracingReferencePolicy
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFURLRef
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateWithName
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.CoreGraphics.kCGColorSpaceSRGB
import platform.CoreGraphics.kCGInterpolationHigh
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSDictionary
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithURL
import platform.ImageIO.CGImageSourceRef
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize

/** ImageIO decoding for tracing references: HEIC, orientation and all. */
class ReferenceImageCodec internal constructor(private val store: ProjectStore) {
    data class Normalized(val width: Int, val height: Int)

    fun importAsset(
        projectId: String,
        assetName: String,
        uri: Uri,
        canvas: CanvasSize,
        maxPixelBytes: Long,
    ): Normalized {
        val picked = uri.toFile() ?: throw IOException("not a file: $uri")
        try {
            var normalized: Normalized? = null
            store.writeReferenceAsset(projectId, assetName) { output ->
                normalized = normalize(picked, canvas, maxPixelBytes, output)
            }
            return normalized ?: throw IOException("reference asset writer did not run")
        } finally {
            // The picker's copy; the project now has its own.
            if (picked.path.startsWith(IosFiles.imports.path + File.separator)) picked.delete()
        }
    }

    fun discardAsset(projectId: String, assetName: String) {
        store.discardReferenceAsset(projectId, assetName)
    }

    private fun normalize(
        file: File,
        canvas: CanvasSize,
        maxPixelBytes: Long,
        output: OutputStream,
    ): Normalized {
        val source = openSource(file) ?: throw IOException("not an image this device can read")
        try {
            val (sourceWidth, sourceHeight) = orientedSize(source)
            val (width, height) = TracingReferencePolicy.normalizedSize(
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                canvasWidth = canvas.width,
                canvasHeight = canvas.height,
                maxPixelBytes = maxPixelBytes,
            )
            val bitmap = render(source, width, height)
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IOException("reference PNG encode failed")
                }
            } finally {
                bitmap.recycle()
            }
            return Normalized(width, height)
        } finally {
            CFRelease(source)
        }
    }

    private fun openSource(file: File): CGImageSourceRef? {
        val url = CFBridgingRetain(NSURL.fileURLWithPath(file.absolutePath))
        try {
            @Suppress("UNCHECKED_CAST")
            return CGImageSourceCreateWithURL(url as CFURLRef, null)
        } finally {
            CFRelease(url)
        }
    }

    /** Header only, with the axes swapped for a sideways photo. */
    private fun orientedSize(source: CGImageSourceRef): Pair<Int, Int> {
        val properties = CGImageSourceCopyPropertiesAtIndex(source, 0.convert(), null)
            ?: throw IOException("the image has no readable header")
        val values = CFBridgingRelease(properties) as NSDictionary
        fun number(key: Any?) = (values.objectForKey(key) as? NSNumber)?.intValue
        val width = number(keyOf(kCGImagePropertyPixelWidth)) ?: 0
        val height = number(keyOf(kCGImagePropertyPixelHeight)) ?: 0
        if (width <= 0 || height <= 0) throw IOException("the image has no size")

        val orientation = number(keyOf(kCGImagePropertyOrientation)) ?: 1
        return if (orientation >= FIRST_SIDEWAYS_ORIENTATION) height to width else width to height
    }

    /** Decodes upright at about the target size, then draws at exactly that size in sRGB. */
    private fun render(source: CGImageSourceRef, width: Int, height: Int): Bitmap {
        val options = optionsOf(
            kCGImageSourceCreateThumbnailFromImageAlways to true,
            kCGImageSourceCreateThumbnailWithTransform to true,
            kCGImageSourceThumbnailMaxPixelSize to maxOf(width, height),
        )
        val retained = CFBridgingRetain(options)
        val image = try {
            @Suppress("UNCHECKED_CAST")
            CGImageSourceCreateThumbnailAtIndex(source, 0.convert(), retained as CFDictionaryRef)
        } finally {
            CFRelease(retained)
        } ?: throw IOException("the image could not be decoded")
        try {
            return draw(image, width, height)
        } finally {
            CGImageRelease(image)
        }
    }

    /** A CFString constant as an NSDictionary key; the constant stays the system's. */
    private fun keyOf(constant: CFStringRef?): Any? = CFBridgingRelease(CFRetain(constant))

    private fun optionsOf(vararg entries: Pair<CFStringRef?, Any>): Map<Any?, *> =
        entries.associate { (key, value) -> keyOf(key) to value }

    private fun draw(image: CGImageRef, width: Int, height: Int): Bitmap {
        val rowBytes = width * CHANNELS
        val pixels = ByteArray(rowBytes * height)
        val colorSpace = CGColorSpaceCreateWithName(kCGColorSpaceSRGB)
        try {
            pixels.usePinned { pinned ->
                val context = CGBitmapContextCreate(
                    pinned.addressOf(0), width.convert(), height.convert(), 8.convert(),
                    rowBytes.convert(), colorSpace,
                    CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big,
                ) ?: throw IOException("no bitmap context for ${width}x$height")
                CGContextSetInterpolationQuality(context, kCGInterpolationHigh)
                CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), image)
                CGContextRelease(context)
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            .also { it.copyPixelsFromBuffer(ByteBuffer.wrap(pixels)) }
    }

    /** The private PNG as straight ARGB for the copy that includes it, or null. */
    internal fun decodeFlatReference(
        projectId: String,
        reference: TracingReference,
    ): CpuFlatten.FlatReference? = withAsset(projectId, reference) { bitmap ->
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb)
        CpuFlatten.FlatReference(reference, argb)
    }

    /** Decodes the private PNG into premultiplied RGBA tile batches. */
    internal fun streamTiles(
        projectId: String,
        reference: TracingReference,
        batchSize: Int,
        onBatch: (List<Pair<TileKey, ByteArray>>) -> Unit,
    ): Boolean {
        require(batchSize > 0) { "batch size must be positive" }
        return withAsset(projectId, reference) { bitmap ->
            val pixels = ByteBuffer.allocate(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(pixels)
            val grid = TileGrid(bitmap.width, bitmap.height)
            val batch = ArrayList<Pair<TileKey, ByteArray>>(batchSize)
            for (ty in 0 until grid.tilesY) {
                for (tx in 0 until grid.tilesX) {
                    val key = TileKey(tx, ty)
                    batch += key to tilePixels(pixels.array(), bitmap.width, grid, key)
                    if (batch.size < batchSize) continue

                    onBatch(ArrayList(batch))
                    batch.clear()
                }
            }
            if (batch.isNotEmpty()) onBatch(ArrayList(batch))
            true
        } ?: false
    }

    private fun tilePixels(source: ByteArray, width: Int, grid: TileGrid, key: TileKey): ByteArray {
        val rect = grid.tileRect(key)
        val tile = ByteArray(TILE_BYTES)
        for (row in 0 until rect.height) {
            val from = ((rect.top + row) * width + rect.left) * CHANNELS
            source.copyInto(tile, row * TILE_SIZE * CHANNELS, from, from + rect.width * CHANNELS)
        }
        return tile
    }

    /** Null when the asset is gone, unreadable, or not the size its record says. */
    private fun <R> withAsset(projectId: String, reference: TracingReference, use: (Bitmap) -> R): R? {
        val file = store.referenceFile(projectId, reference.assetName)
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            expectedWidth = reference.imageWidth,
            expectedHeight = reference.imageHeight,
        )
        if (bitmap == null) {
            Log.w(TAG, "reference asset is missing or does not match its record")
            return null
        }
        try {
            return use(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val TAG = "ReferenceImageCodec"
        const val CHANNELS = 4

        /** EXIF 5 to 8 are the orientations turned by a quarter. */
        const val FIRST_SIDEWAYS_ORIENTATION = 5
    }
}
