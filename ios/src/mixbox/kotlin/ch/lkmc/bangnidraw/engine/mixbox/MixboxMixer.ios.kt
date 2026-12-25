package ch.lkmc.bangnidraw.engine.mixbox

import ch.lkmc.bangnidraw.engine.core.LatentColorMixer
import ch.lkmc.bangnidraw.engine.gl.platform.BundleEngineAssets
import java.nio.ByteBuffer

/** CPU pigment mixer over the same table the shaders sample. */
class MixboxMixer : LatentColorMixer by LutMixboxMixer(table())

private fun table(): ByteArray {
    val png = checkNotNull(BundleEngineAssets.decodeRgbaPng("mixbox/mixbox_lut.png")) {
        "the Mixbox table is missing from the app bundle"
    }
    val pixels = ByteBuffer.allocate(png.rowBytes * png.height)
    png.copyRgbaInto(pixels)
    return pixels.array()
}
