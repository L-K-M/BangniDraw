package ch.lkmc.bangnidraw.ui.canvas

import ch.lkmc.bangnidraw.engine.gl.platform.FramebufferColors
import ch.lkmc.bangnidraw.engine.gl.platform.GLES30
import kotlin.concurrent.Volatile
import kotlinx.cinterop.autoreleasepool
import platform.EAGL.EAGLContext
import platform.EAGL.kEAGLRenderingAPIOpenGLES3
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_attr_make_with_qos_class
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_sync
import platform.darwin.dispatch_time
import platform.gles3.glFinish
import platform.posix.QOS_CLASS_USER_INTERACTIVE

/**
 * One ES 3.0 context and the serial queue that owns it: strict FIFO, one block
 * at a time, which is what graphics-core's `GLRenderer` is to the Android
 * session.
 *
 * iOS kills a process that issues GL while it is in the background, so
 * [suspendAfter] parks the queue: blocks sent meanwhile are kept and run, in
 * order, after [resume].
 */
internal class GlQueue {
    val context = EAGLContext(kEAGLRenderingAPIOpenGLES3)
    private val framebuffers = FramebufferColors()
    private val queue = dispatch_queue_create(
        "ch.lkmc.bangnidraw.gl",
        dispatch_queue_attr_make_with_qos_class(null, QOS_CLASS_USER_INTERACTIVE, 0),
    )

    @Volatile
    private var stopped = false

    /** Read and written on the queue only. */
    var isSuspended = false
        private set
    private val parked = ArrayDeque<() -> Unit>()

    fun execute(block: () -> Unit) {
        if (!stopped) dispatch_async(queue) { withContext { runOrPark(block) } }
    }

    fun executeAfter(millis: Long, block: () -> Unit) {
        if (stopped) return
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, millis * NANOS_PER_MILLI), queue) {
            // The delay may outlive the session.
            if (!stopped) withContext { runOrPark(block) }
        }
    }

    /** For work that must finish in the background too, and so checks [isSuspended] itself. */
    fun executeEvenSuspended(block: () -> Unit) {
        if (!stopped) dispatch_async(queue) { withContext(block) }
    }

    /** Blocks the caller; the queue never waits for the main thread. */
    fun executeAndWait(block: () -> Unit) {
        if (!stopped) dispatch_sync(queue) { withContext { runOrPark(block) } }
    }

    /** Runs [finish], waits for the GPU, and parks everything that follows. */
    fun suspendAfter(finish: () -> Unit) = executeAndWait {
        finish()
        glFinish()
        isSuspended = true
    }

    fun resume() = executeEvenSuspended {
        isSuspended = false
        while (true) (parked.removeFirstOrNull() ?: break)()
    }

    /** What is already queued still runs; nothing new is accepted. */
    fun stop() {
        stopped = true
    }

    private fun runOrPark(block: () -> Unit) {
        if (isSuspended) parked.addLast(block) else block()
    }

    /**
     * A queue's blocks move between threads, so each makes the context current
     * for itself and leaves none behind to keep it alive.
     */
    private fun withContext(block: () -> Unit) = autoreleasepool {
        check(EAGLContext.setCurrentContext(context)) { "could not make the GL context current" }
        GLES30.framebuffers = framebuffers
        try {
            block()
        } finally {
            GLES30.framebuffers = null
            EAGLContext.setCurrentContext(null)
        }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
