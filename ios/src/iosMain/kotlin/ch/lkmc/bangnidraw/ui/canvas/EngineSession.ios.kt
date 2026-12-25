package ch.lkmc.bangnidraw.ui.canvas

import android.util.Log
import ch.lkmc.bangnidraw.engine.core.BufferMode
import ch.lkmc.bangnidraw.engine.core.CanvasSize
import ch.lkmc.bangnidraw.engine.core.Coverage
import ch.lkmc.bangnidraw.engine.core.DabBatch
import ch.lkmc.bangnidraw.engine.core.DabRing
import ch.lkmc.bangnidraw.engine.core.EyedropperParams
import ch.lkmc.bangnidraw.engine.core.FillReference
import ch.lkmc.bangnidraw.engine.core.IntRect
import ch.lkmc.bangnidraw.engine.core.LayerEditPhase
import ch.lkmc.bangnidraw.engine.core.LayerId
import ch.lkmc.bangnidraw.engine.core.LayerStack
import ch.lkmc.bangnidraw.engine.core.LayerThumbnail
import ch.lkmc.bangnidraw.engine.core.MemoryBudget
import ch.lkmc.bangnidraw.engine.core.PendingBatchDrainScope
import ch.lkmc.bangnidraw.engine.core.PendingBatchDrainWindow
import ch.lkmc.bangnidraw.engine.core.PixelOp
import ch.lkmc.bangnidraw.engine.core.ReadbackDrainResult
import ch.lkmc.bangnidraw.engine.core.ReadbackPolicy
import ch.lkmc.bangnidraw.engine.core.SandwichPolicy
import ch.lkmc.bangnidraw.engine.core.StrokeCommitDecision
import ch.lkmc.bangnidraw.engine.core.StrokeSpec
import ch.lkmc.bangnidraw.engine.core.TileKey
import ch.lkmc.bangnidraw.engine.core.TiledPixelSource
import ch.lkmc.bangnidraw.engine.core.TracingReference
import ch.lkmc.bangnidraw.engine.core.ViewTransform
import ch.lkmc.bangnidraw.engine.core.WatercolorOverlayKernel
import ch.lkmc.bangnidraw.engine.gl.CanvasRenderer
import ch.lkmc.bangnidraw.engine.gl.platform.EngineAssets
import ch.lkmc.bangnidraw.observeNotification
import ch.lkmc.bangnidraw.postToMain
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.Volatile
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationWillEnterForegroundNotification

internal enum class LayerEditResult { APPLIED, REFUSED }
internal enum class StrokeCancelMode { BUFFERED, READ_MODIFY_WRITE }

/**
 * The per-canvas façade over the engine, with Android's contract: every
 * command is queued to the GL thread, results come back on Main, and each
 * stroke reports merged or not merged exactly once.
 *
 * Presentation is simpler than Android's. There is one layer rather than a
 * front and a multi buffer, so there is no attachment gate and no front-buffer
 * bookkeeping: `CanvasRenderer.drawFrame` already composites a live stroke,
 * and the layer keeps its pixels, so live ink redraws only its own rectangle.
 *
 * Every change marks the frame dirty **on the GL thread, after making it**. A
 * request made from Main could be satisfied by a frame already queued ahead of
 * the change, and the change would then never be drawn.
 */
class EngineSession internal constructor(
    private val view: GlCanvasView,
    canvas: CanvasSize,
    budget: MemoryBudget.Result,
    assets: EngineAssets,
    private val debugBuild: Boolean,
    onTile: ((LayerId, TileKey, Int, ByteBuffer) -> Unit)? = null,
    /** Shared across one screen's sessions; see the Android class. */
    private val revisions: AtomicInteger = AtomicInteger(0),
) {
    val renderer = CanvasRenderer(canvas, budget, assets, onTile = onTile)
    private val gl = GlQueue()

    @Volatile
    private var released = false

    var onRmwStarted: ((StrokeSpec) -> Unit)? = null
    var onRmwTilesTouched: ((StrokeSpec, IntArray, Int) -> Unit)? = null
    var onRmwCancelled: ((StrokeSpec, List<TileKey>) -> Unit)? = null

    /** Runs on the GL thread inside the commit; it must not block. */
    var onStrokeMerged: ((StrokeSpec, List<TileKey>, revision: Int) -> Unit)? = null

    /** Reports an empty, refused, failed or released commit on Main, once. */
    var onStrokeNotMerged: (() -> Unit)? = null

    val perf get() = renderer.perf

    @Volatile
    var isSupported: Boolean = true
        private set

    fun describeEngine(): String = renderer.describe()

    fun isEngineReady(): Boolean = renderer.isReady

    // ------------------------------------------------------ GL-thread state

    private var contextReady = false
    private var drawable: GlDrawable? = null
    private var frameQueued = false
    private var sceneDirty = false
    private var strokeOpen = false

    /** A cancelled smudge is still being restored; its half-undone pixels stay off screen. */
    private var restoringRmw = false
    private var wetDirty = IntRect.EMPTY
    private var wetTickQueued = false
    private var pollQueued = false
    private val drainWindow = PendingBatchDrainWindow()

    // ------------------------------------------------------ shared state

    @Volatile
    private var activeStrokeSpec: StrokeSpec? = null
    private val fillResult = AtomicReference<((Boolean) -> Unit)?>(null)
    private val pendingStrokeFallback = AtomicReference<(() -> Unit)?>(null)
    private val dabRing = DabRing(slots = RING_SLOTS)
    private val pendingBatches = ConcurrentLinkedQueue<DabBatch>()
    private val observers: List<Any>

    init {
        renderer.onRmwFirstTouch = { spec, keys, count -> onRmwTilesTouched?.invoke(spec, keys, count) }
        view.onResized = ::onResized
        observers = listOf(
            observeNotification(UIApplicationDidEnterBackgroundNotification, ::suspendGl),
            observeNotification(UIApplicationWillEnterForegroundNotification, ::resumeGl),
        )
        if (UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground) {
            suspendGl()
        }
    }

    /** Maps every finished stroke first, so the leave checkpoint needs no more GL. */
    private fun suspendGl() = gl.suspendAfter {
        if (contextReady && isSupported) renderer.finishReadback()
    }

    private fun resumeGl() {
        gl.resume()
        redraw()
    }

    private fun isLive(): Boolean = !released

    // -------------------------------------------------------------- frames

    /** Main waits, so UIKit commits the layout with storage of the new size behind it. */
    private fun onResized(width: Int, height: Int) = gl.executeAndWait {
        drawable?.release()
        drawable = if (width > 0 && height > 0) view.createDrawable(gl.context) else null
        if (drawable != null) markScene()
    }

    private fun markScene() {
        sceneDirty = true
        queueFrame()
    }

    /** One frame outstanding; everything that arrives meanwhile shares the next. */
    private fun queueFrame() {
        if (frameQueued) return
        frameQueued = true
        gl.execute {
            frameQueued = false
            drawFrame()
        }
    }

    private fun drawFrame() {
        ensureContext()
        if (!isSupported) {
            drainPending(stamp = false, PendingBatchDrainScope.EXHAUSTIVE)
            return
        }
        val target = drawable ?: return
        renderer.onSurfaceChanged(target.width, target.height)
        // Nothing to show before the document arrives; the view's background stands in.
        if (renderer.stack == null) return

        val dirty = drainPending(stamp = true, PendingBatchDrainScope.FRAME_SNAPSHOT).union(wetDirty)
        if (restoringRmw) return
        val whole = sceneDirty || !strokeOpen && !dirty.isEmpty
        val drawn = when {
            whole -> renderer.drawFrame(target.framebuffer, target.width, target.height, target.transform)
            dirty.isEmpty -> return
            else -> renderer.drawStrokeFrame(
                frameBufferId = target.framebuffer,
                bufferWidth = target.width,
                bufferHeight = target.height,
                bufferTransform = target.transform,
                compositeDirtyCanvas = dirty,
                presentDirtyCanvas = dirty,
            )
        }
        if (whole) sceneDirty = false
        if (!drawn) return

        wetDirty = IntRect.EMPTY
        target.present()
    }

    private fun ensureContext() {
        if (contextReady) return
        contextReady = true
        isSupported = renderer.onContextCreated(strict = debugBuild)
        if (!isSupported) Log.w(TAG, "the engine does not support this device")
    }

    /** Consumes published batches and returns the canvas rectangle they changed. */
    private fun drainPending(stamp: Boolean, scope: PendingBatchDrainScope): IntRect {
        var dirty = IntRect.EMPTY
        var stamped = false
        drainWindow.begin(scope, pendingBatches.size)
        while (drainWindow.canPoll()) {
            val next = pendingBatches.poll() ?: break
            if (stamp) {
                if (!stamped) {
                    stamped = true
                    dirty = renderer.clearTail()
                    renderer.beginFrame()
                }
                dirty = dirty.union(renderer.stampDabs(next))
            }
            dabRing.release(next)
        }
        if (stamped && renderer.hasWatercolorOverlay()) queueWetTick()
        return dirty
    }

    // ------------------------------------------------------------ document

    internal fun configure(
        stack: LayerStack,
        paperColor: Int,
        appearance: CanvasAppearance,
        view: ViewTransform,
        tracingReference: TracingReference?,
    ) = change {
        renderer.setStack(stack)
        renderer.setPaperColor(paperColor)
        apply(appearance)
        renderer.setView(view)
        renderer.setTracingReference(tracingReference)
    }

    fun setView(view: ViewTransform) = change { renderer.setView(view) }

    fun setStack(stack: LayerStack) = change { renderer.setStack(stack) }

    fun setTracingReference(reference: TracingReference?) =
        change { renderer.setTracingReference(reference) }

    fun setPaperColor(argb: Int) = change { renderer.setPaperColor(argb) }

    fun setCanvasAppearance(checkerPx: Float, colorA: Int, colorB: Int, canvasVoid: Int) {
        view.setVoidColor(canvasVoid)
        change { apply(CanvasAppearance(checkerPx, colorA, colorB, canvasVoid)) }
    }

    private fun apply(appearance: CanvasAppearance) {
        renderer.checkerPx = appearance.checkerPx
        renderer.checkerA = appearance.checkerA
        renderer.checkerB = appearance.checkerB
        renderer.canvasVoid = appearance.canvasVoid
    }

    fun invalidate(op: SandwichPolicy.Op) = change { renderer.invalidate(op) }

    fun redraw() = change {}

    /** One mutation and the full frame that shows it. */
    private inline fun change(crossinline mutate: () -> Unit) = gl.execute {
        mutate()
        markScene()
    }

    fun execute(block: () -> Unit) = gl.execute(block)

    /** Layer edits whose result has not reached Main. Read and written on Main. */
    private var layerEditsInFlight = 0

    internal val layerEditPhase: LayerEditPhase
        get() = if (layerEditsInFlight > 0) LayerEditPhase.IN_FLIGHT else LayerEditPhase.IDLE

    internal fun applyLayerEdit(
        stack: LayerStack,
        pixelOps: List<PixelOp>,
        invalidation: SandwichPolicy.Op,
        beforeCommit: () -> Boolean,
        onResult: (LayerEditResult) -> Unit,
    ) {
        if (!isLive()) {
            onResult(LayerEditResult.REFUSED)
            return
        }
        layerEditsInFlight++
        val finish = { result: LayerEditResult ->
            layerEditsInFlight--
            onResult(result)
        }
        gl.execute {
            if (!renderer.isReady) {
                postToMain { finish(LayerEditResult.REFUSED) }
                return@execute
            }
            if (ReadbackPolicy.drainResult(renderer.finishReadback()) == ReadbackDrainResult.PENDING) {
                queuePoll()
                postToMain { finish(LayerEditResult.REFUSED) }
                return@execute
            }
            val applied = renderer.applyPixelOps(
                pixelOps, revisions.incrementAndGet(), invalidation, beforeCommit,
            )
            if (applied) {
                renderer.setStack(stack, invalidation)
                queuePoll()
                markScene()
            }
            postToMain { finish(if (applied) LayerEditResult.APPLIED else LayerEditResult.REFUSED) }
        }
    }

    fun sampleColor(x: Float, y: Float, params: EyedropperParams, onColor: (Int?) -> Unit) {
        if (!isLive()) {
            onColor(null)
            return
        }
        gl.execute {
            val color = renderer.sampleColor(x, y, params)
            postToMain { onColor(color) }
        }
    }

    fun requestFillReference(reference: FillReference, onReference: (TiledPixelSource?) -> Unit) {
        if (!isLive()) {
            onReference(null)
            return
        }
        gl.execute {
            val source = renderer.fillReference(reference)
            postToMain { onReference(source) }
        }
    }

    fun applyFill(spec: StrokeSpec, coverage: Coverage, color: Int, onResult: (Boolean) -> Unit) {
        if (!fillResult.compareAndSet(null, onResult)) {
            onResult(false)
            return
        }
        if (!isLive()) {
            completeFill(false)
            return
        }
        val mergedListener = onStrokeMerged
        gl.execute {
            if (ReadbackPolicy.strokeCommit(renderer.finishReadback()) == StrokeCommitDecision.CANCEL) {
                queuePoll()
                postToMain { completeFill(false) }
                return@execute
            }
            val revision = revisions.incrementAndGet()
            val applied = renderer.applyFill(spec, coverage, color, revision) { merged, keys ->
                mergedListener?.invoke(merged, keys, revision)
            }
            queuePoll()
            if (applied) markScene()
            postToMain { completeFill(applied) }
        }
    }

    private fun completeFill(applied: Boolean) {
        fillResult.getAndSet(null)?.invoke(applied)
    }

    // -------------------------------------------------------------- stroke

    fun beginStroke(spec: StrokeSpec, mode: BufferMode, r: Float, g: Float, b: Float) {
        activeStrokeSpec = spec
        gl.execute {
            val rmw = spec.rmw != null
            if (rmw) {
                if (ReadbackPolicy.strokeCommit(renderer.finishReadback()) == StrokeCommitDecision.CANCEL) {
                    queuePoll()
                    refuseRmw(spec)
                    return@execute
                }
                onRmwStarted?.invoke(spec)
            }
            strokeOpen = renderer.beginStroke(spec, mode, r, g, b)
            if (!strokeOpen && rmw) refuseRmw(spec)
        }
    }

    private fun refuseRmw(spec: StrokeSpec) {
        activeStrokeSpec = null
        onRmwCancelled?.invoke(spec, emptyList())
    }

    /** Borrows a ring slot, or null while the GL thread holds them all. */
    fun acquireDabBatch(): DabBatch? = dabRing.acquire()

    /** Borrows for replaceable prediction; never real input's last slot. */
    fun acquirePredictionDabBatch(): DabBatch? = dabRing.acquirePrediction()

    fun releaseDabBatch(batch: DabBatch) = dabRing.release(batch)

    /** Publishes a borrowed batch; the GL thread returns its slot after reading it. */
    fun stampDabs(batch: DabBatch) {
        if (batch.count == 0 || !isSupported || !isLive()) {
            dabRing.release(batch)
            return
        }
        // Queued before the request, so every request finds its own batch.
        pendingBatches.add(batch)
        gl.execute { queueFrame() }
    }

    fun bumpRevision(): Int = revisions.incrementAndGet()

    /** Merges the stroke into its layer; [onCommitted] follows on Main if a tile changed. */
    fun endStroke(opacityCeiling: Float, onCommitted: () -> Unit) {
        activeStrokeSpec = null
        val revision = revisions.incrementAndGet()
        val mergedListener = onStrokeMerged
        val notMergedListener = onStrokeNotMerged
        val fallback: () -> Unit = { notMergedListener?.invoke() }
        if (!pendingStrokeFallback.compareAndSet(null, fallback)) {
            fallback()
            return
        }
        if (!isLive()) {
            completeWithoutMerge(fallback)
            return
        }
        gl.execute {
            strokeOpen = false
            // The previous stroke must be in the mirror before this one is
            // captured, or undoing this one would also revert that one.
            if (ReadbackPolicy.strokeCommit(renderer.finishReadback()) == StrokeCommitDecision.CANCEL) {
                drainPending(stamp = false, PendingBatchDrainScope.EXHAUSTIVE)
                renderer.cancelStroke()
                completeWithoutMerge(fallback)
            } else {
                drainPending(stamp = true, PendingBatchDrainScope.EXHAUSTIVE)
                val merged = renderer.endStroke(revision, opacityCeiling) { spec, keys ->
                    if (pendingStrokeFallback.compareAndSet(fallback, null)) {
                        mergedListener?.invoke(spec, keys, revision)
                        if (keys.isNotEmpty()) postToMain(onCommitted)
                    }
                }
                if (merged == 0) completeWithoutMerge(fallback)
            }
            queuePoll()
            markScene()
        }
    }

    private fun completeWithoutMerge(fallback: () -> Unit) {
        if (pendingStrokeFallback.compareAndSet(fallback, null)) postToMain(fallback)
    }

    /** A cancelled stroke leaves no trace. */
    internal fun cancelStroke(beforeCancel: (StrokeCancelMode) -> Unit = {}): StrokeCancelMode {
        val cancelled = activeStrokeSpec
        val rmw = cancelled?.rmw != null
        val mode = if (rmw) StrokeCancelMode.READ_MODIFY_WRITE else StrokeCancelMode.BUFFERED
        activeStrokeSpec = null
        // The document's barrier goes up before a restore can call back.
        beforeCancel(mode)
        if (!isLive()) {
            if (cancelled != null && rmw) onRmwCancelled?.invoke(cancelled, emptyList())
            return mode
        }
        gl.execute {
            strokeOpen = false
            restoringRmw = rmw
            drainPending(stamp = false, PendingBatchDrainScope.EXHAUSTIVE)
            renderer.cancelStroke { spec, keys -> onRmwCancelled?.invoke(spec, keys) }
            markScene()
        }
        return mode
    }

    fun restoreCancelledRmw(layer: LayerId, tiles: Map<TileKey, ByteArray?>, onDone: (Boolean) -> Unit) {
        if (!isLive()) {
            onDone(false)
            return
        }
        gl.execute {
            val restored = renderer.restoreCancelledRmw(layer, tiles)
            restoringRmw = false
            markScene()
            postToMain { onDone(restored) }
        }
    }

    internal fun completeCancelledRmwRestore() = change { restoringRmw = false }

    // ------------------------------------------------- readback and uploads

    /**
     * Reports whether every finished stroke reached the CPU mirror. Answered
     * in the background too: suspending already mapped everything it could.
     */
    internal fun finishReadback(onDone: (ReadbackDrainResult) -> Unit) {
        if (!isLive()) {
            onDone(ReadbackDrainResult.COMPLETE)
            return
        }
        gl.executeEvenSuspended {
            val pending = if (gl.isSuspended) renderer.readbackPending else renderer.finishReadback()
            if (pending > 0) queuePoll()
            onDone(ReadbackPolicy.drainResult(pending))
        }
    }

    /** Keeps mapping finished tiles and thumbnails when no frame arrives to do it. */
    private fun queuePoll() {
        if (pollQueued) return
        pollQueued = true
        gl.executeAfter(READBACK_POLL_MS) {
            pollQueued = false
            renderer.pollReadback()
            renderer.pollLayerThumbnails()
            if (renderer.readbackPending > 0 || renderer.thumbnailPending > 0) queuePoll()
        }
    }

    /** Redraws the drying sheen until the last wet page expires. */
    private fun queueWetTick() {
        if (wetTickQueued) return
        wetTickQueued = true
        gl.executeAfter(WatercolorOverlayKernel.REFRESH_MILLIS) {
            wetTickQueued = false
            val refresh = renderer.refreshWatercolorOverlay()
            wetDirty = wetDirty.union(refresh.dirty)
            if (!wetDirty.isEmpty) queueFrame()
            if (refresh.action == WatercolorOverlayKernel.Refresh.REDRAW_AND_CONTINUE) queueWetTick()
        }
    }

    internal fun requestLayerThumbnails(
        layers: Collection<LayerId>,
        onThumbnail: (LayerId, LayerThumbnail?) -> Unit,
    ) {
        if (layers.isEmpty()) return
        if (!isLive()) {
            layers.forEach { onThumbnail(it, null) }
            return
        }
        gl.execute {
            renderer.requestLayerThumbnails(layers) { layer, thumbnail ->
                postToMain { onThumbnail(layer, thumbnail) }
            }
            queuePoll()
        }
    }

    fun uploadTiles(layerId: LayerId, tiles: List<Pair<TileKey, ByteArray>>, last: Boolean) {
        if (tiles.isEmpty() && !last) return
        change {
            if (renderer.isReady) {
                renderer.textures(layerId)?.let { textures ->
                    for ((key, pixels) in tiles) textures.upload(key, ByteBuffer.wrap(pixels))
                }
                // Per batch, or the frames in between composite a stale cache.
                renderer.invalidate(SandwichPolicy.Op.UndoRedo)
            }
        }
    }

    fun uploadReferenceTiles(assetName: String, tiles: List<Pair<TileKey, ByteArray>>) {
        if (tiles.isEmpty()) return
        change { if (renderer.isReady) renderer.uploadReferenceTiles(assetName, tiles) }
    }

    // ------------------------------------------------------------- teardown

    fun release() {
        if (released) return
        released = true
        observers.forEach(NSNotificationCenter.defaultCenter::removeObserver)
        view.onResized = null
        gl.executeEvenSuspended {
            while (true) dabRing.release(pendingBatches.poll() ?: break)
            // In the background the context's deletion frees the GL objects.
            if (!gl.isSuspended) {
                drawable?.release()
                renderer.release()
            }
            drawable = null
            val droppedStroke = pendingStrokeFallback.getAndSet(null)
            postToMain {
                droppedStroke?.invoke()
                completeFill(false)
            }
        }
        gl.stop()
    }

    private companion object {
        const val TAG = "EngineSession"
        const val READBACK_POLL_MS = 17L

        /**
         * Input that finds no free slot is ink the user never gets back. UIKit
         * delivers every coalesced sample of a frame at once, so Android's
         * eight are gone within a frame or two of a stall, such as the tile
         * pool growing under a painting's first stroke.
         */
        const val RING_SLOTS = 128
    }
}
