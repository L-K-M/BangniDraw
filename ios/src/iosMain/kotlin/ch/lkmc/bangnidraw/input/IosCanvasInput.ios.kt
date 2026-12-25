package ch.lkmc.bangnidraw.input

import android.os.Build
import ch.lkmc.bangnidraw.engine.core.ButtonState
import ch.lkmc.bangnidraw.engine.core.PointerTool
import ch.lkmc.bangnidraw.postToMain
import java.lang.System
import kotlin.math.PI
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Runnable
import platform.UIKit.UIEvent
import platform.UIKit.UITouch
import platform.UIKit.UITouchTypeIndirectPointer
import platform.UIKit.UITouchTypePencil
import platform.UIKit.UIView

/**
 * UIKit touches as the shared handler's [PointerSample]s: the counterpart of
 * `AndroidCanvasInput`.
 *
 * UIKit names touches by object where Android numbers them, and delivers one
 * touch's in-between samples separately from the others', so this keeps the
 * numbering and lines the samples up into whole steps.
 */
internal class IosCanvasInput(private val handler: CanvasTouchHandler) {
    private val fingers = arrayOfNulls<UITouch>(MAX_TOUCHES)
    private val sample = PointerSample()
    private val deadlines = MainDeadlineScheduler()
    private var pencilToggled = false

    init {
        handler.attachDeadlineScheduler(deadlines)
    }

    fun dispose() = deadlines.dispose()

    fun onTouchesBegan(touches: List<UITouch>, view: UIView) {
        for (touch in touches.sortedBy { it.timestamp }) {
            val id = fingers.indexOfFirst { it == null }
            if (id < 0) return

            fingers[id] = touch
            fill(id, touch, view)
            sample.tool = toolOf(touch)
            handler.onPointerDown(sample)
        }
    }

    fun onTouchesMoved(touches: List<UITouch>, event: UIEvent?, view: UIView) {
        val moved = touches.mapNotNull { touch ->
            idOf(touch)?.let { it to samplesOf(touch, event) }
        }
        // Align on the newest: a fast Pencil has more samples than the palm beside it.
        val steps = moved.maxOfOrNull { it.second.size } ?: return
        for (step in 0 until steps) {
            var timeNs = 0L
            for ((id, samples) in moved) {
                val touch = samples.getOrNull(step - (steps - samples.size)) ?: continue
                fill(id, touch, view)
                timeNs = maxOf(timeNs, sample.timeNs)
                handler.onPointerMove(sample)
            }
            handler.onPointerMoveEnd(timeNs)
        }
    }

    fun onTouchesEnded(touches: List<UITouch>, event: UIEvent?, view: UIView) {
        // The lift can carry movement no moved event reported.
        val trailing = touches.filter { samplesOf(it, event).size > 1 }
        if (trailing.isNotEmpty()) onTouchesMoved(trailing, event, view)
        for (touch in touches) {
            val id = idOf(touch) ?: continue
            fingers[id] = null
            handler.onPointerUp(fill(id, touch, view))
        }
    }

    /** The system took these touches back: for a drawing finger, the stroke never happened. */
    fun onTouchesCancelled(touches: List<UITouch>) {
        for (touch in touches) {
            val id = idOf(touch) ?: continue
            fingers[id] = null
            val timeNs = touch.timestamp.toNanos()
            val consumed = handler.onPlatformCanceledUp(
                kind = if (fingers.all { it == null }) PointerUpKind.UP else PointerUpKind.POINTER_UP,
                flagged = true,
                apiLevel = Build.VERSION.SDK_INT,
                pointerId = id,
                timeNs = timeNs,
            )
            if (!consumed) {
                handler.onPointerUp(sample.setWithoutTool(id, sample.x, sample.y, 0f, 0f, 0f, timeNs))
            }
        }
    }

    /** The Pencil has no button to hold, so a double-tap latches it. */
    fun onPencilDoubleTap() {
        pencilToggled = !pencilToggled
        handler.onStylusButton(if (pencilToggled) ButtonState.Pressed else ButtonState.Released)
    }

    private fun idOf(touch: UITouch): Int? = fingers.indexOfFirst { it == touch }.takeIf { it >= 0 }

    private fun samplesOf(touch: UITouch, event: UIEvent?): List<UITouch> =
        event?.coalescedTouchesForTouch(touch)?.filterIsInstance<UITouch>()?.ifEmpty { null }
            ?: listOf(touch)

    private fun fill(id: Int, touch: UITouch, view: UIView): PointerSample {
        val scale = view.contentScaleFactor
        val pencil = touch.type == UITouchTypePencil
        val (x, y) = touch.preciseLocationInView(view).useContents { x * scale to y * scale }
        val strongest = touch.maximumPossibleForce
        return sample.setWithoutTool(
            pointerId = id,
            x = x.toFloat(),
            y = y.toFloat(),
            pressure = if (pencil && strongest > 0) (touch.force / strongest).toFloat() else 1f,
            // Altitude is measured from the glass, tilt from the perpendicular.
            tilt = if (pencil) (PI / 2 - touch.altitudeAngle).toFloat() else 0f,
            orientation = if (pencil) orientationOf(touch.azimuthAngleInView(view)) else 0f,
            timeNs = touch.timestamp.toNanos(),
        )
    }

    /**
     * Azimuth is where the Pencil's far end points, from the x axis;
     * orientation is where its tip points, from screen-up.
     */
    private fun orientationOf(azimuth: Double): Float {
        val angle = azimuth - PI / 2
        return (if (angle <= -PI) angle + 2 * PI else if (angle > PI) angle - 2 * PI else angle).toFloat()
    }

    private fun toolOf(touch: UITouch): PointerTool = when (touch.type) {
        UITouchTypePencil -> PointerTool.STYLUS
        UITouchTypeIndirectPointer -> PointerTool.MOUSE
        else -> PointerTool.FINGER
    }

    private fun Double.toNanos(): Long = (this * NANOS_PER_SECOND).toLong()

    /** One pending wake-up for a finger that is holding still. */
    private class MainDeadlineScheduler : GestureDeadlineScheduler {
        private var pending: Runnable? = null
        private var generation = 0

        override fun scheduleAt(deadlineNs: Long, callback: Runnable) {
            val scheduled = ++generation
            pending = callback
            postToMain(deadlineNs - System.nanoTime()) {
                if (scheduled != generation) return@postToMain
                pending = null
                callback.run()
            }
        }

        override fun cancel(callback: Runnable) {
            if (pending === callback) dispose()
        }

        fun dispose() {
            generation++
            pending = null
        }
    }

    private companion object {
        const val MAX_TOUCHES = 10
        const val NANOS_PER_SECOND = 1e9
    }
}
