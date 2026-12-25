package ch.lkmc.bangnidraw.ui.canvas

import ch.lkmc.bangnidraw.input.IosCanvasInput
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import platform.CoreGraphics.CGRectZero
import platform.EAGL.EAGLContext
import platform.EAGL.kEAGLColorFormatRGBA8
import platform.EAGL.kEAGLDrawablePropertyColorFormat
import platform.EAGL.kEAGLDrawablePropertyRetainedBacking
import platform.EAGL.presentRenderbuffer
import platform.EAGL.renderbufferStorage
import platform.QuartzCore.CAEAGLLayer
import platform.UIKit.UIColor
import platform.UIKit.UIEvent
import platform.UIKit.UIPencilInteraction
import platform.UIKit.UIPencilInteractionDelegateProtocol
import platform.UIKit.UIScreen
import platform.UIKit.UITouch
import platform.UIKit.UIView
import platform.UIKit.UIViewMeta
import platform.UIKit.addInteraction
import platform.darwin.NSObject
import platform.gles3.GL_COLOR_ATTACHMENT0
import platform.gles3.GL_FRAMEBUFFER
import platform.gles3.GL_FRAMEBUFFER_COMPLETE
import platform.gles3.GL_RENDERBUFFER
import platform.gles3.GL_RENDERBUFFER_HEIGHT
import platform.gles3.GL_RENDERBUFFER_WIDTH
import platform.gles3.glBindFramebuffer
import platform.gles3.glBindRenderbuffer
import platform.gles3.glCheckFramebufferStatus
import platform.gles3.glDeleteFramebuffers
import platform.gles3.glDeleteRenderbuffers
import platform.gles3.glFramebufferRenderbuffer
import platform.gles3.glGenFramebuffers
import platform.gles3.glGenRenderbuffers
import platform.gles3.glGetRenderbufferParameteriv
import platform.glescommon.GLintVar
import platform.glescommon.GLuintVar

/** The view the engine draws into and the one owner of canvas touches. */
internal class GlCanvasView : UIView(CGRectZero.readValue()) {
    companion object : UIViewMeta() {
        override fun layerClass() = CAEAGLLayer
    }

    private val glLayer get() = layer as CAEAGLLayer
    private val pencil = PencilTaps { input?.onPencilDoubleTap() }

    var input: IosCanvasInput? = null
        set(value) {
            if (field === value) return
            field?.dispose()
            field = value
        }

    /** Called with the layer's new size in pixels; zero while there is none. */
    var onResized: ((width: Int, height: Int) -> Unit)? = null
    private var pixelWidth = 0
    private var pixelHeight = 0

    init {
        multipleTouchEnabled = true
        opaque = true
        contentScaleFactor = UIScreen.mainScreen.scale
        glLayer.opaque = true
        glLayer.drawableProperties = mapOf<Any?, Any?>(
            // Live ink redraws only the rectangle it changed.
            kEAGLDrawablePropertyRetainedBacking to true,
            kEAGLDrawablePropertyColorFormat to kEAGLColorFormatRGBA8,
        )
        addInteraction(UIPencilInteraction().apply { delegate = pencil })
    }

    /** What shows until the first frame arrives. */
    fun setVoidColor(argb: Int) {
        fun channel(shift: Int) = (argb ushr shift and 0xFF) / 255.0
        backgroundColor = UIColor(red = channel(16), green = channel(8), blue = channel(0), alpha = 1.0)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        val scale = contentScaleFactor
        val (width, height) = bounds.useContents {
            (size.width * scale).toInt() to (size.height * scale).toInt()
        }
        if (width == pixelWidth && height == pixelHeight) return

        pixelWidth = width
        pixelHeight = height
        onResized?.invoke(width, height)
    }

    override fun touchesBegan(touches: Set<*>, withEvent: UIEvent?) {
        input?.onTouchesBegan(touches.touches(), this)
    }

    override fun touchesMoved(touches: Set<*>, withEvent: UIEvent?) {
        input?.onTouchesMoved(touches.touches(), withEvent, this)
    }

    override fun touchesEnded(touches: Set<*>, withEvent: UIEvent?) {
        input?.onTouchesEnded(touches.touches(), withEvent, this)
    }

    override fun touchesCancelled(touches: Set<*>, withEvent: UIEvent?) {
        input?.onTouchesCancelled(touches.touches())
    }

    private fun Set<*>.touches(): List<UITouch> = filterIsInstance<UITouch>()

    /** GL thread, while the main thread waits in [layoutSubviews]. */
    fun createDrawable(context: EAGLContext): GlDrawable? = GlDrawable.create(context, glLayer)

    private class PencilTaps(private val onTap: () -> Unit) : NSObject(), UIPencilInteractionDelegateProtocol {
        override fun pencilInteractionDidTap(interaction: UIPencilInteraction) = onTap()
    }
}

/** The layer's renderbuffer at one size. GL thread only. */
internal class GlDrawable private constructor(
    private val context: EAGLContext,
    val framebuffer: Int,
    private val renderbuffer: UInt,
    val width: Int,
    val height: Int,
) {
    /**
     * Window pixels, top row first, to GL rows, bottom row first. The renderer
     * writes the canvas top at row zero, which this puts at the layer's top.
     */
    val transform: FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, -1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, height.toFloat(), 0f, 1f,
    )

    fun present() {
        glBindRenderbuffer(GL_RENDERBUFFER.toUInt(), renderbuffer)
        context.presentRenderbuffer(GL_RENDERBUFFER.toULong())
    }

    fun release() = memScoped {
        val name = alloc<GLuintVar>()
        name.value = framebuffer.toUInt()
        glDeleteFramebuffers(1, name.ptr)
        name.value = renderbuffer
        glDeleteRenderbuffers(1, name.ptr)
    }

    companion object {
        /** Null when the layer has no area or the driver refuses it. */
        fun create(context: EAGLContext, layer: CAEAGLLayer): GlDrawable? = memScoped {
            val name = alloc<GLuintVar>()
            glGenRenderbuffers(1, name.ptr)
            val renderbuffer = name.value
            glBindRenderbuffer(GL_RENDERBUFFER.toUInt(), renderbuffer)
            val stored = context.renderbufferStorage(GL_RENDERBUFFER.toULong(), fromDrawable = layer)
            val size = alloc<GLintVar>()
            glGetRenderbufferParameteriv(GL_RENDERBUFFER.toUInt(), GL_RENDERBUFFER_WIDTH.toUInt(), size.ptr)
            val width = size.value
            glGetRenderbufferParameteriv(GL_RENDERBUFFER.toUInt(), GL_RENDERBUFFER_HEIGHT.toUInt(), size.ptr)
            val height = size.value

            glGenFramebuffers(1, name.ptr)
            val framebuffer = name.value
            glBindFramebuffer(GL_FRAMEBUFFER.toUInt(), framebuffer)
            glFramebufferRenderbuffer(
                GL_FRAMEBUFFER.toUInt(), GL_COLOR_ATTACHMENT0.toUInt(), GL_RENDERBUFFER.toUInt(), renderbuffer,
            )
            val status = glCheckFramebufferStatus(GL_FRAMEBUFFER.toUInt()).toInt()
            val drawable = GlDrawable(context, framebuffer.toInt(), renderbuffer, width, height)
            if (stored && width > 0 && height > 0 && status == GL_FRAMEBUFFER_COMPLETE) return drawable

            drawable.release()
            null
        }
    }
}
