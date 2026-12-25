package ch.lkmc.bangnidraw.ui.canvas

import ch.lkmc.bangnidraw.engine.core.BlendMode
import ch.lkmc.bangnidraw.engine.core.IdSource
import ch.lkmc.bangnidraw.engine.core.LayerId
import ch.lkmc.bangnidraw.engine.core.LayerStack
import ch.lkmc.bangnidraw.engine.core.LayerTileUpdates
import ch.lkmc.bangnidraw.engine.core.StackResult
import ch.lkmc.bangnidraw.engine.core.TileKey
import ch.lkmc.bangnidraw.engine.core.TilePresence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CanvasDocumentActionTest {

    private val before = twoLayers()

    /** A stroke on each layer, folded in as its readback would be. */
    private val after = LayerTileUpdates.apply(
        before,
        before.layers.associate { (it.id to TileKey(1, 2)) to TilePresence.PAINTED },
    )

    /**
     * Merging down right after a stroke used to drop the stroke, and undo
     * could not restore it: the edit was computed from [before].
     */
    @Test
    fun `an edit that depends on the newest strokes waits for them`() {
        for (action in STACK_ACTIONS) {
            val dependsOnTiles = outcome(action, before) != outcome(action, after)

            assertEquals(dependsOnTiles, action is CanvasDocumentAction.OnPixels, "$action")
        }
    }

    /** What the engine and the journal get, or the refusal. */
    private fun outcome(action: CanvasDocumentAction, stack: LayerStack): Any =
        when (val result = edit(action, stack)) {
            is StackResult.Ok -> result.edit.pixels to result.edit.entry
            is StackResult.Refused -> result.reason
        }

    private fun edit(action: CanvasDocumentAction, stack: LayerStack): StackResult =
        when (action) {
            CanvasDocumentAction.AddLayer -> stack.add(ids(), MAX_LAYERS)
            is CanvasDocumentAction.DeleteLayer -> stack.delete(action.index)
            is CanvasDocumentAction.DuplicateLayer -> stack.duplicate(action.index, ids(), MAX_LAYERS)
            is CanvasDocumentAction.MoveLayer -> stack.move(action.from, action.to)
            is CanvasDocumentAction.MergeDown -> stack.mergeDown(action.index)
            CanvasDocumentAction.Flatten -> stack.flatten(ids())
            is CanvasDocumentAction.ClearLayer -> stack.clear(action.index)
            is CanvasDocumentAction.RenameLayer -> stack.rename(action.index, action.name)
            is CanvasDocumentAction.SetLayerOpacity -> stack.setOpacity(action.index, action.opacity)
            is CanvasDocumentAction.ToggleLayerVisibility -> stack.setVisible(action.index, false)
            is CanvasDocumentAction.SetLayerBlendMode -> stack.setBlendMode(action.index, action.mode)
            is CanvasDocumentAction.ToggleLayerAlphaLock -> stack.setAlphaLock(action.index, true)
            is CanvasDocumentAction.ToggleLayerLock -> stack.setLocked(action.index, true)
            CanvasDocumentAction.Undo,
            CanvasDocumentAction.Redo,
            is CanvasDocumentAction.SelectLayer,
            is CanvasDocumentAction.SetPaperColor,
            CanvasDocumentAction.Leave,
            -> error("$action is not a stack edit")
        }

    private fun twoLayers(): LayerStack =
        assertIs<StackResult.Ok>(LayerStack.initial(ids("bottom")).add(ids("top"), MAX_LAYERS)).edit.stack

    private fun ids(name: String = "new") = IdSource { LayerId(name) }

    private companion object {
        const val MAX_LAYERS = 16
        val STACK_ACTIONS = listOf(
            CanvasDocumentAction.AddLayer,
            CanvasDocumentAction.DeleteLayer(1),
            CanvasDocumentAction.DuplicateLayer(1),
            CanvasDocumentAction.MoveLayer(0, 1),
            CanvasDocumentAction.MergeDown(1),
            CanvasDocumentAction.Flatten,
            CanvasDocumentAction.ClearLayer(1),
            CanvasDocumentAction.RenameLayer(1, "sky"),
            CanvasDocumentAction.SetLayerOpacity(1, 0.5f),
            CanvasDocumentAction.ToggleLayerVisibility(1),
            CanvasDocumentAction.SetLayerBlendMode(1, BlendMode.MULTIPLY),
            CanvasDocumentAction.ToggleLayerAlphaLock(1),
            CanvasDocumentAction.ToggleLayerLock(1),
        )
    }
}
