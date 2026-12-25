package ch.lkmc.bangnidraw.ui.canvas

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import ch.lkmc.bangnidraw.engine.core.CanvasSize
import ch.lkmc.bangnidraw.engine.core.DeviceMemory
import ch.lkmc.bangnidraw.engine.core.EngineUpdate
import ch.lkmc.bangnidraw.engine.core.EngineUpdatePolicy
import ch.lkmc.bangnidraw.engine.core.Hand
import ch.lkmc.bangnidraw.engine.core.LayerId
import ch.lkmc.bangnidraw.engine.core.LayerStack
import ch.lkmc.bangnidraw.engine.core.MemoryBudget
import ch.lkmc.bangnidraw.engine.core.TileKey
import ch.lkmc.bangnidraw.engine.core.TracingReference
import ch.lkmc.bangnidraw.engine.core.ViewTransform
import ch.lkmc.bangnidraw.engine.gl.platform.BundleEngineAssets
import ch.lkmc.bangnidraw.input.CanvasTouchHandler
import ch.lkmc.bangnidraw.input.IosCanvasInput
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import platform.Foundation.NSProcessInfo

/** The [GlCanvasView] the engine draws into, hosted in Compose. */
@Composable
internal fun CanvasSurface(
    canvas: CanvasSize,
    stack: LayerStack,
    paperColor: Int,
    appearance: CanvasAppearance,
    tracingReference: TracingReference?,
    view: ViewTransform,
    canvasDescription: String,
    undoLabel: String,
    redoLabel: String,
    undoAvailability: ActionAvailability,
    redoAvailability: ActionAvailability,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    // Android's gesture exclusion. iOS defers the edges of the whole screen
    // instead; ImmersiveEffect asks for it.
    @Suppress("UNUSED_PARAMETER") gestureExclusionSide: Hand?,
    @Suppress("UNUSED_PARAMETER") gestureExclusionWidthDp: Int,
    modifier: Modifier = Modifier,
    debugBuild: Boolean,
    onSession: (EngineSession?) -> Unit,
    touchHandler: CanvasTouchHandler? = null,
    onTile: ((LayerId, TileKey, Int, ByteBuffer) -> Unit)? = null,
    revisions: AtomicInteger = AtomicInteger(0),
) {
    val context = LocalContext.current
    val budget = remember(canvas) { MemoryBudget.compute(readDeviceMemory(context), canvas) }
    val input = remember(touchHandler) { touchHandler?.let(::IosCanvasInput) }
    val historyActions = availableCanvasHistoryActions(undoAvailability, redoAvailability)
    val accessibility = Modifier.semantics {
        contentDescription = canvasDescription
        customActions = historyActions.map { action ->
            when (action) {
                CanvasHistoryAction.UNDO -> CustomAccessibilityAction(undoLabel) { onUndo(); true }
                CanvasHistoryAction.REDO -> CustomAccessibilityAction(redoLabel) { onRedo(); true }
            }
        }
    }

    // A session takes its canvas size at construction and cannot change it.
    key(canvas) {
        val host = remember { SurfaceHost() }
        UIKitView(
            modifier = modifier
                .then(accessibility)
                .onSizeChanged { touchHandler?.setViewport(canvas, it.width, it.height) },
            factory = {
                GlCanvasView().also { surface ->
                    surface.setVoidColor(appearance.canvasVoid)
                    val session = EngineSession(
                        view = surface,
                        canvas = canvas,
                        budget = budget,
                        assets = BundleEngineAssets,
                        debugBuild = debugBuild,
                        onTile = onTile,
                        revisions = revisions,
                    )
                    session.configure(stack, paperColor, appearance, view, tracingReference)
                    host.session = session
                    host.stack = stack
                    host.paperColor = paperColor
                    host.tracingReference = tracingReference
                    host.view = view
                    onSession(session)
                }
            },
            update = { surface ->
                // A replacement owns different buffered state; roll back the
                // old gesture first.
                if (host.touchHandler !== touchHandler) {
                    host.touchHandler?.reset()
                    host.touchHandler = touchHandler
                }
                surface.input = input
                host.apply(stack, paperColor, tracingReference, view)
            },
            // The canvas owns every touch from the first one, undelayed, and
            // the semantics above describe it to VoiceOver.
            properties = UIKitInteropProperties(
                interactionMode = UIKitInteropInteractionMode.NonCooperative,
                isNativeAccessibilityEnabled = false,
            ),
        )

        DisposableEffect(Unit) {
            onDispose {
                host.touchHandler?.dispose()
                host.touchHandler = null
                onSession(null)
                host.session?.release()
                host.session = null
            }
        }
    }
}

/** The session and the document values it last received. */
private class SurfaceHost {
    var session: EngineSession? = null
    var touchHandler: CanvasTouchHandler? = null
    var stack: LayerStack? = null
    var paperColor: Int? = null
    var tracingReference: TracingReference? = null
    var view: ViewTransform? = null

    fun apply(stack: LayerStack, paperColor: Int, reference: TracingReference?, view: ViewTransform) {
        val session = session ?: return
        if (EngineUpdatePolicy.decideStack(this.stack, stack, session.layerEditPhase) == EngineUpdate.APPLY) {
            this.stack = stack
            session.setStack(stack)
        }
        if (EngineUpdatePolicy.decide(this.paperColor, paperColor) == EngineUpdate.APPLY) {
            this.paperColor = paperColor
            session.setPaperColor(paperColor)
        }
        if (tracingReference != reference) {
            tracingReference = reference
            session.setTracingReference(reference)
        }
        if (EngineUpdatePolicy.decide(this.view, view) == EngineUpdate.APPLY) {
            this.view = view
            session.setView(view)
        }
    }
}

internal fun readDeviceMemory(@Suppress("UNUSED_PARAMETER") context: Context): DeviceMemory = DeviceMemory(
    totalMemBytes = NSProcessInfo.processInfo.physicalMemory.toLong(),
    isLowRamDevice = false,
    largeMemoryClassMb = 0,
    glMaxArrayLayers = 0,
    glMaxTextureSize = 0,
)
