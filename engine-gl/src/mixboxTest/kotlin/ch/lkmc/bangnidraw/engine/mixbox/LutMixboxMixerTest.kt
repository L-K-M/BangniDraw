package ch.lkmc.bangnidraw.engine.mixbox

import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** The table-driven mixer must give the Java library's colors. */
class LutMixboxMixerTest {
    private val library = MixboxMixer()
    private val table = LutMixboxMixer(lut())

    @Test
    fun `mixes agree with the Java library across the color cube`() {
        for (a in COLORS) {
            for (b in COLORS) {
                for (t in AMOUNTS) assertClose(library.mix(a, b, t), table.mix(a, b, t))
            }
        }
    }

    @Test
    fun `latents agree with the Java library`() {
        val expected = FloatArray(library.latentSize)
        val actual = FloatArray(table.latentSize)
        for (color in COLORS) {
            library.toLatent(color, expected)
            table.toLatent(color, actual)
            for (index in expected.indices) {
                assertTrue(
                    abs(expected[index] - actual[index]) < 1e-4f,
                    "component $index of ${color.toUInt().toString(16)}: ${expected[index]} vs ${actual[index]}",
                )
            }
        }
    }

    private fun assertClose(expected: Int, actual: Int) {
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val difference = abs((expected ushr shift and 0xFF) - (actual ushr shift and 0xFF))
            assertTrue(
                difference <= 1,
                "${expected.toUInt().toString(16)} vs ${actual.toUInt().toString(16)}",
            )
        }
    }

    private fun lut(): ByteArray {
        val file = File("src/mixbox/assets/mixbox/mixbox_lut.png").takeIf(File::isFile)
            ?: File("engine-gl/src/mixbox/assets/mixbox/mixbox_lut.png")
        val image = ImageIO.read(file)
        val out = ByteArray(image.width * image.height * LutMixboxMixer.CHANNELS)
        var at = 0
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val argb = image.getRGB(x, y)
                out[at++] = (argb ushr 16).toByte()
                out[at++] = (argb ushr 8).toByte()
                out[at++] = argb.toByte()
                out[at++] = (argb ushr 24).toByte()
            }
        }
        return out
    }

    private companion object {
        /** Off the table's grid as well as on it, corners included. */
        val LEVELS = intArrayOf(0, 5, 97, 128, 200, 255)
        val COLORS = LEVELS.flatMap { r ->
            LEVELS.flatMap { g ->
                LEVELS.map { b -> (0xFF shl 24) or (r shl 16) or (g shl 8) or b }
            }
        }
        val AMOUNTS = floatArrayOf(0f, 0.25f, 0.5f, 0.8f, 1f)
    }
}
