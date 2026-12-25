package ch.lkmc.bangnidraw.engine.core

import kotlin.test.Test
import kotlin.test.assertEquals

class EngineUpdatePolicyTest {

    @Test
    fun `the first value reaches the engine`() {
        assertEquals(
            EngineUpdate.APPLY,
            EngineUpdatePolicy.decide(previous = null, next = ViewTransform()),
        )
    }

    @Test
    fun `an equal recomposition does not redraw`() {
        val previous = ViewTransform(scale = 2f, tx = 10f)

        assertEquals(
            EngineUpdate.KEEP,
            EngineUpdatePolicy.decide(previous, previous.copy()),
        )
    }

    @Test
    fun `a changed value reaches the engine`() {
        assertEquals(
            EngineUpdate.APPLY,
            EngineUpdatePolicy.decide(ViewTransform(), ViewTransform(scale = 2f)),
        )
    }

    @Test
    fun `a stack composed before a layer edit finished never reaches the engine`() {
        val before = stackOf("a")
        val published = before.copy(nextName = before.nextName + 1)

        assertEquals(
            EngineUpdate.KEEP,
            EngineUpdatePolicy.decideStack(before, published, LayerEditPhase.IN_FLIGHT),
        )
        assertEquals(
            EngineUpdate.APPLY,
            EngineUpdatePolicy.decideStack(before, published, LayerEditPhase.IDLE),
        )
    }

    private fun stackOf(id: String) = LayerStack(
        layers = listOf(Layer(LayerProps(LayerId(id), name = id), emptySet())),
        activeIndex = 0,
        nextName = 2,
    )
}
