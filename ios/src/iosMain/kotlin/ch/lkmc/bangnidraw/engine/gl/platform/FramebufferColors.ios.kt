package ch.lkmc.bangnidraw.engine.gl.platform

import platform.gles3.GL_DRAW_FRAMEBUFFER
import platform.gles3.GL_READ_FRAMEBUFFER

/**
 * What each framebuffer of one GL context has attached as its color, because
 * GL cannot be asked whether an attachment is a slice of a texture array.
 */
internal class FramebufferColors {
    private var textures = IntArray(INITIAL_NAMES)
    private var slices = IntArray(INITIAL_NAMES) { NO_SLICE }
    private var reading = 0
    private var drawing = 0

    val readSlice: Int get() = slices.getOrElse(reading) { NO_SLICE }
    val drawTexture: Int get() = textures.getOrElse(drawing) { 0 }
    val drawSlice: Int get() = slices.getOrElse(drawing) { NO_SLICE }

    fun bind(target: Int, framebuffer: Int) {
        if (target != GL_DRAW_FRAMEBUFFER) reading = framebuffer
        if (target != GL_READ_FRAMEBUFFER) drawing = framebuffer
    }

    /** As in GL, `GL_FRAMEBUFFER` means the draw side. */
    fun attach(target: Int, texture: Int, slice: Int) {
        val framebuffer = if (target == GL_READ_FRAMEBUFFER) reading else drawing
        if (framebuffer >= textures.size) {
            val size = maxOf(framebuffer + 1, textures.size * 2)
            textures = textures.copyOf(size)
            slices = IntArray(size) { slices.getOrElse(it) { NO_SLICE } }
        }
        textures[framebuffer] = texture
        slices[framebuffer] = slice
    }

    companion object {
        const val NO_SLICE = -1
        private const val INITIAL_NAMES = 16
    }
}
