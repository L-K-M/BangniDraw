package ch.lkmc.bangnidraw.ui.canvas

/** Renderer chrome queued before bootstrap and reused for later theme changes. */
internal data class CanvasAppearance(
    val checkerPx: Float,
    val checkerA: Int,
    val checkerB: Int,
    val canvasVoid: Int,
)
