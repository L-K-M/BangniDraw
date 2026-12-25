package ch.lkmc.bangnidraw.engine.mixbox

import ch.lkmc.bangnidraw.engine.core.LatentColorMixer
import kotlin.math.roundToInt

/**
 * Mixbox 2.0's CPU mixing over the vendored lookup texture, for platforms the
 * Java library does not reach (the iOS app).
 *
 * The same table and polynomial as `mixbox.glsl` and `com.scrtwpns.Mixbox`,
 * in the Java library's seven-component latent layout, so a dish mixed here
 * and one mixed on Android agree; `LutMixboxMixerTest` compares the two.
 *
 * Mixbox is (c) 2022 Secret Weapons, CC BY-NC 4.0 — `third-party/mixbox/`.
 *
 * [lut] is the texture's pixels as tightly packed RGBA, top row first.
 */
class LutMixboxMixer(private val lut: ByteArray) : LatentColorMixer {
    init {
        require(lut.size == LUT_EDGE * LUT_EDGE * CHANNELS) { "not a Mixbox table: ${lut.size} bytes" }
    }

    override val isPigment = true
    override val latentSize: Int = LATENT_SIZE

    override fun mix(a: Int, b: Int, t: Float): Int {
        val amount = if (t.isFinite()) t.coerceIn(0f, 1f) else 0f
        val from = FloatArray(LATENT_SIZE).also { toLatent(a, it) }
        val to = FloatArray(LATENT_SIZE).also { toLatent(b, it) }
        for (index in from.indices) from[index] = (1f - amount) * from[index] + amount * to[index]

        return fromLatent(from)
    }

    override fun toLatent(argb: Int, out: FloatArray) {
        require(out.size == LATENT_SIZE) { "Mixbox latent output must have $LATENT_SIZE components" }

        val red = (argb ushr 16 and 0xFF) / 255f
        val green = (argb ushr 8 and 0xFF) / 255f
        val blue = (argb and 0xFF) / 255f
        for (pigment in 0 until PIGMENTS) out[pigment] = concentration(red, green, blue, pigment)
        out[3] = 1f - (out[0] + out[1] + out[2])
        val mixed = polynomial(out[0], out[1], out[2], out[3])
        out[4] = red - mixed[0]
        out[5] = green - mixed[1]
        out[6] = blue - mixed[2]
    }

    override fun fromLatent(latent: FloatArray): Int {
        require(latent.size == LATENT_SIZE) { "Mixbox latent input must have $LATENT_SIZE components" }

        val mixed = polynomial(latent[0], latent[1], latent[2], latent[3])
        return (0xFF shl 24) or
            (channel(mixed[0] + latent[4]) shl 16) or
            (channel(mixed[1] + latent[5]) shl 8) or
            channel(mixed[2] + latent[6])
    }

    private fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt()

    /** One pigment's share at a color: trilinear over the 64³ table. */
    private fun concentration(red: Float, green: Float, blue: Float, pigment: Int): Float {
        val x = red * GRID_MAX
        val y = green * GRID_MAX
        val z = blue * GRID_MAX
        val ix = x.toInt()
        val iy = y.toInt()
        val iz = z.toInt()
        var sum = 0f
        for (corner in 0 until CORNERS) {
            val dx = corner and 1
            val dy = corner shr 1 and 1
            val dz = corner shr 2 and 1
            val weight = share(x - ix, dx) * share(y - iy, dy) * share(z - iz, dz)
            // Zero weight is also what keeps the last cell inside the table.
            if (weight == 0f) continue

            sum += weight * texel(ix + dx, iy + dy, iz + dz, pigment)
        }
        return sum / 255f
    }

    private fun share(fraction: Float, side: Int): Float = if (side == 0) 1f - fraction else fraction

    /** The blue axis is laid out as an 8×8 grid of 64×64 red-green tiles. */
    private fun texel(red: Int, green: Int, blue: Int, pigment: Int): Int {
        val column = blue % TILES * GRID + red
        val row = blue / TILES * GRID + green
        return lut[(row * LUT_EDGE + column) * CHANNELS + pigment].toInt() and 0xFF
    }

    private fun polynomial(c0: Float, c1: Float, c2: Float, c3: Float): FloatArray {
        val terms = floatArrayOf(
            c0 * c0 * c0, c1 * c1 * c1, c2 * c2 * c2, c3 * c3 * c3,
            c0 * c0 * c1, c0 * c1 * c1, c0 * c0 * c2, c0 * c2 * c2,
            c0 * c0 * c3, c0 * c3 * c3, c1 * c1 * c2, c1 * c2 * c2,
            c1 * c1 * c3, c1 * c3 * c3, c2 * c2 * c3, c2 * c3 * c3,
            c0 * c1 * c2, c0 * c1 * c3, c0 * c2 * c3, c1 * c2 * c3,
        )
        val out = FloatArray(3)
        for (term in terms.indices) {
            for (channel in out.indices) out[channel] += terms[term] * WEIGHTS[term * 3 + channel]
        }
        return out
    }

    companion object {
        const val LUT_EDGE = 512
        const val CHANNELS = 4
        private const val LATENT_SIZE = 7
        private const val PIGMENTS = 3
        private const val CORNERS = 8
        private const val GRID = 64
        private const val GRID_MAX = 63f
        private const val TILES = 8

        /** `mixbox_eval_polynomial`'s coefficients, in its order. */
        private val WEIGHTS = floatArrayOf(
            0.07717053f, 0.02826978f, 0.24832992f,
            0.95912302f, 0.80256528f, 0.03561839f,
            0.74683774f, 0.04868586f, 0.00000000f,
            0.99518138f, 0.99978149f, 0.99704802f,
            0.04819146f, 0.83363781f, 0.32515377f,
            -0.68146950f, 1.46107803f, 1.06980936f,
            0.27058419f, -0.15324870f, 1.98735057f,
            0.80478189f, 0.67093710f, 0.18424500f,
            -0.35031003f, 1.37855826f, 3.68865000f,
            1.05128046f, 1.97815239f, 2.82989073f,
            3.21607125f, 0.81270228f, 1.03384539f,
            2.78893374f, 0.41565549f, -0.04487295f,
            3.02162577f, 2.55374103f, 0.32766114f,
            2.95124691f, 2.81201112f, 1.17578442f,
            2.82677043f, 0.79933038f, 1.81715262f,
            2.99691099f, 1.22593053f, 1.80653661f,
            1.87394106f, 2.05027182f, -0.29835996f,
            2.56609566f, 7.03428198f, 0.62575374f,
            4.08329484f, -1.40408358f, 2.14995522f,
            6.00078678f, 2.55552042f, 1.90739502f,
        )
    }
}
