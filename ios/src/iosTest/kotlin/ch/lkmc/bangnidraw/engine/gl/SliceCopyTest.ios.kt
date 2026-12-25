package ch.lkmc.bangnidraw.engine.gl

import ch.lkmc.bangnidraw.engine.gl.platform.FramebufferColors
import ch.lkmc.bangnidraw.engine.gl.platform.GLES30
import java.nio.ByteBuffer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import platform.EAGL.EAGLContext
import platform.EAGL.kEAGLRenderingAPIOpenGLES3

/**
 * Copies that read a slice of a texture array. The simulator's driver gets a
 * plain blit right, so this pins what replaces it; that an iPhone needs the
 * replacement shows only on an iPhone.
 */
class SliceCopyTest {
    private val pages = IntArray(2)
    private val scratch = IntArray(1)
    private val framebuffers = IntArray(2)

    @BeforeTest
    fun open() {
        assertNotNull(EAGLContext(kEAGLRenderingAPIOpenGLES3).also { EAGLContext.setCurrentContext(it) })
        GLES30.framebuffers = FramebufferColors()
        GLES30.glGenTextures(2, pages, 0)
        for (page in pages) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, page)
            GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, 1, GLES30.GL_RGBA8, SIZE, SIZE, SLICES)
        }
        GLES30.glGenTextures(1, scratch, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, scratch[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, SIZE, SIZE)
        GLES30.glGenFramebuffers(2, framebuffers, 0)
        for (slice in 0 until SLICES) fill(pages[0], slice, red = 10 * (slice + 1))
    }

    @AfterTest
    fun close() {
        GLES30.framebuffers = null
        EAGLContext.setCurrentContext(null)
    }

    @Test
    fun `a copy into a texture reads the attached slice`() {
        for (slice in listOf(2, 0, 3)) {
            attachSlice(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0], pages[0], slice)
            attachScratch(GLES30.GL_DRAW_FRAMEBUFFER, framebuffers[1])
            blit(from = 0, to = 0, size = SIZE)

            attachScratch(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0])
            assertEquals(10 * (slice + 1), redAt(1))
        }
    }

    @Test
    fun `a copy between pages keeps both slices apart`() {
        for (slice in 0 until SLICES) fill(pages[1], slice, red = 200)
        attachSlice(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0], pages[0], 3)
        attachSlice(GLES30.GL_DRAW_FRAMEBUFFER, framebuffers[1], pages[1], 1)
        blit(from = 0, to = 0, size = SIZE)

        for ((slice, red) in listOf(0 to 200, 1 to 40, 2 to 200)) {
            attachSlice(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0], pages[1], slice)
            assertEquals(red, redAt(1), "slice $slice")
        }
    }

    @Test
    fun `a partial copy lands where the blit would put it`() {
        fill(pages[1], 0, red = 0)
        attachSlice(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0], pages[0], 2)
        attachSlice(GLES30.GL_DRAW_FRAMEBUFFER, framebuffers[1], pages[1], 0)
        blit(from = 0, to = 4, size = 2)

        attachSlice(GLES30.GL_READ_FRAMEBUFFER, framebuffers[0], pages[1], 0)
        assertEquals(listOf(0, 30, 30, 0), listOf(3, 4, 5, 6).map(::redAt))
    }

    private fun fill(page: Int, slice: Int, red: Int) {
        attachSlice(GLES30.GL_FRAMEBUFFER, framebuffers[1], page, slice)
        GLES30.glClearColor(red / 255f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    private fun attachSlice(target: Int, framebuffer: Int, page: Int, slice: Int) {
        GLES30.glBindFramebuffer(target, framebuffer)
        GLES30.glFramebufferTextureLayer(target, GLES30.GL_COLOR_ATTACHMENT0, page, 0, slice)
    }

    private fun attachScratch(target: Int, framebuffer: Int) {
        GLES30.glBindFramebuffer(target, framebuffer)
        GLES30.glFramebufferTexture2D(
            target, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, scratch[0], 0,
        )
    }

    private fun blit(from: Int, to: Int, size: Int) = GLES30.glBlitFramebuffer(
        from, from, from + size, from + size,
        to, to, to + size, to + size,
        GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST,
    )

    private fun redAt(position: Int): Int {
        val pixel = ByteBuffer.allocateDirect(4)
        GLES30.glReadPixels(position, position, 1, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixel)
        return pixel.get(0).toInt() and 0xFF
    }

    private companion object {
        const val SIZE = 8
        const val SLICES = 4
    }
}
