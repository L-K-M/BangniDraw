package ch.lkmc.bangnidraw.desktop

import ch.lkmc.bangnidraw.engine.core.DishWell
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopPickReadsTest {
    private val reads = DesktopPickReads()
    private val well = DesktopPickTarget.Well(DishWell.A)
    private val swatch = DesktopPickTarget.Swatch("mine", 2)
    private val landed = mutableListOf<Pair<DesktopPickTarget?, Int>>()

    private fun apply(target: DesktopPickTarget?, argb: Int) {
        landed += target to argb
    }

    @Test
    fun `a quick pen-up does not divert the last sample to the brush`() {
        var slot: DesktopPickTarget? = well
        val deliver = reads.begin(slot, ::apply)
        deliver(1)
        slot = null
        deliver(2)
        assertEquals(listOf(well to 1, well to 2), landed.toList())
        reads.begin(slot, ::apply)(3)
        assertEquals(null to 3, landed.last())
    }

    @Test
    fun `a cancelled pick cannot write to any destination`() {
        for (target in listOf(well, swatch, null)) {
            val deliver = reads.begin(target, ::apply)
            reads.cancel()
            deliver(1)
        }
        assertTrue(landed.isEmpty())
    }

    @Test
    fun `a new pick supersedes a queued read even for the same slot`() {
        val old = reads.begin(swatch, ::apply)
        val current = reads.begin(swatch, ::apply)
        current(2)
        old(1)
        assertEquals(listOf(swatch to 2), landed.toList())
    }
}
