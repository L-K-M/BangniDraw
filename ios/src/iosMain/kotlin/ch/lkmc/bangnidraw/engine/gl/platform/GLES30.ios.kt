package ch.lkmc.bangnidraw.engine.gl.platform

import java.nio.Buffer
import java.nio.ByteBuffer
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocPointerTo
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toCPointer
import kotlinx.cinterop.toKString
import kotlinx.cinterop.toLong
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.native.concurrent.ThreadLocal
import platform.gles3.*

@ThreadLocal
private var currentFramebuffers: FramebufferColors? = null

/**
 * The iOS side of the engine's GLES facade: Apple's OpenGL ES 3.0, which runs
 * the engine's `#version 300 es` shaders as written.
 *
 * Same members as the `expect object` in :engine-gl, which this build leaves
 * out; an engine call missing here is a compile error. Generated names map one
 * to one, so only the array, buffer and string forms carry any code.
 */
object GLES30 {

    /** Of the context that is current on this thread; `GlQueue` sets it with the context. */
    internal var framebuffers: FramebufferColors?
        get() = currentFramebuffers
        set(value) {
            currentFramebuffers = value
        }

    // ------------------------------------------------------------ constants

    val GL_ALREADY_SIGNALED: Int = platform.gles3.GL_ALREADY_SIGNALED
    val GL_ARRAY_BUFFER: Int = platform.gles3.GL_ARRAY_BUFFER
    val GL_BLEND: Int = platform.gles3.GL_BLEND
    val GL_CLAMP_TO_EDGE: Int = platform.gles3.GL_CLAMP_TO_EDGE
    val GL_COLOR_ATTACHMENT0: Int = platform.gles3.GL_COLOR_ATTACHMENT0
    val GL_COLOR_BUFFER_BIT: Int = platform.gles3.GL_COLOR_BUFFER_BIT
    val GL_COMPILE_STATUS: Int = platform.gles3.GL_COMPILE_STATUS
    val GL_CONDITION_SATISFIED: Int = platform.gles3.GL_CONDITION_SATISFIED
    val GL_DITHER: Int = platform.gles3.GL_DITHER
    val GL_DRAW_FRAMEBUFFER: Int = platform.gles3.GL_DRAW_FRAMEBUFFER
    val GL_DYNAMIC_DRAW: Int = platform.gles3.GL_DYNAMIC_DRAW
    val GL_EXTENSIONS: Int = platform.gles3.GL_EXTENSIONS
    val GL_FALSE: Int = platform.gles3.GL_FALSE
    val GL_FLOAT: Int = platform.gles3.GL_FLOAT
    val GL_FRAGMENT_SHADER: Int = platform.gles3.GL_FRAGMENT_SHADER
    val GL_FRAMEBUFFER: Int = platform.gles3.GL_FRAMEBUFFER
    val GL_FRAMEBUFFER_COMPLETE: Int = platform.gles3.GL_FRAMEBUFFER_COMPLETE
    val GL_FUNC_ADD: Int = platform.gles3.GL_FUNC_ADD
    val GL_INVALID_ENUM: Int = platform.gles3.GL_INVALID_ENUM
    val GL_INVALID_FRAMEBUFFER_OPERATION: Int = platform.gles3.GL_INVALID_FRAMEBUFFER_OPERATION
    val GL_INVALID_OPERATION: Int = platform.gles3.GL_INVALID_OPERATION
    val GL_INVALID_VALUE: Int = platform.gles3.GL_INVALID_VALUE
    val GL_LINEAR: Int = platform.gles3.GL_LINEAR
    val GL_LINK_STATUS: Int = platform.gles3.GL_LINK_STATUS
    val GL_MAP_READ_BIT: Int = platform.gles3.GL_MAP_READ_BIT
    val GL_MAX: Int = platform.gles3.GL_MAX
    val GL_MAX_ARRAY_TEXTURE_LAYERS: Int = platform.gles3.GL_MAX_ARRAY_TEXTURE_LAYERS
    val GL_MAX_RENDERBUFFER_SIZE: Int = platform.gles3.GL_MAX_RENDERBUFFER_SIZE
    val GL_MAX_TEXTURE_SIZE: Int = platform.gles3.GL_MAX_TEXTURE_SIZE
    val GL_MAX_VIEWPORT_DIMS: Int = platform.gles3.GL_MAX_VIEWPORT_DIMS
    val GL_NEAREST: Int = platform.gles3.GL_NEAREST
    val GL_NO_ERROR: Int = platform.gles3.GL_NO_ERROR
    val GL_ONE: Int = platform.gles3.GL_ONE
    val GL_ONE_MINUS_SRC_ALPHA: Int = platform.gles3.GL_ONE_MINUS_SRC_ALPHA
    val GL_OUT_OF_MEMORY: Int = platform.gles3.GL_OUT_OF_MEMORY
    val GL_PACK_ALIGNMENT: Int = platform.gles3.GL_PACK_ALIGNMENT
    val GL_PIXEL_PACK_BUFFER: Int = platform.gles3.GL_PIXEL_PACK_BUFFER
    val GL_READ_FRAMEBUFFER: Int = platform.gles3.GL_READ_FRAMEBUFFER
    val GL_RENDERER: Int = platform.gles3.GL_RENDERER
    val GL_RGBA: Int = platform.gles3.GL_RGBA
    val GL_RGBA8: Int = platform.gles3.GL_RGBA8
    val GL_SCISSOR_TEST: Int = platform.gles3.GL_SCISSOR_TEST
    val GL_STATIC_DRAW: Int = platform.gles3.GL_STATIC_DRAW
    val GL_STREAM_DRAW: Int = platform.gles3.GL_STREAM_DRAW
    val GL_STREAM_READ: Int = platform.gles3.GL_STREAM_READ
    val GL_SYNC_FLUSH_COMMANDS_BIT: Int = platform.gles3.GL_SYNC_FLUSH_COMMANDS_BIT
    val GL_SYNC_GPU_COMMANDS_COMPLETE: Int = platform.gles3.GL_SYNC_GPU_COMMANDS_COMPLETE
    val GL_TEXTURE0: Int = platform.gles3.GL_TEXTURE0
    val GL_TEXTURE_2D: Int = platform.gles3.GL_TEXTURE_2D
    val GL_TEXTURE_2D_ARRAY: Int = platform.gles3.GL_TEXTURE_2D_ARRAY
    val GL_TEXTURE_MAG_FILTER: Int = platform.gles3.GL_TEXTURE_MAG_FILTER
    val GL_TEXTURE_MAX_LEVEL: Int = platform.gles3.GL_TEXTURE_MAX_LEVEL
    val GL_TEXTURE_MIN_FILTER: Int = platform.gles3.GL_TEXTURE_MIN_FILTER
    val GL_TEXTURE_WRAP_S: Int = platform.gles3.GL_TEXTURE_WRAP_S
    val GL_TEXTURE_WRAP_T: Int = platform.gles3.GL_TEXTURE_WRAP_T
    val GL_TIMEOUT_EXPIRED: Int = platform.gles3.GL_TIMEOUT_EXPIRED
    val GL_TRIANGLES: Int = platform.gles3.GL_TRIANGLES
    val GL_TRIANGLE_STRIP: Int = platform.gles3.GL_TRIANGLE_STRIP
    val GL_TRUE: Int = platform.gles3.GL_TRUE
    val GL_UNPACK_ALIGNMENT: Int = platform.gles3.GL_UNPACK_ALIGNMENT
    val GL_UNSIGNED_BYTE: Int = platform.gles3.GL_UNSIGNED_BYTE
    val GL_VENDOR: Int = platform.gles3.GL_VENDOR
    val GL_VERSION: Int = platform.gles3.GL_VERSION
    val GL_VERTEX_SHADER: Int = platform.gles3.GL_VERTEX_SHADER

    // ------------------------------------------------------------ functions

    fun glActiveTexture(texture: Int) = platform.gles3.glActiveTexture(texture.toUInt())

    fun glAttachShader(program: Int, shader: Int) =
        platform.gles3.glAttachShader(program.toUInt(), shader.toUInt())

    fun glBindBuffer(target: Int, buffer: Int) =
        platform.gles3.glBindBuffer(target.toUInt(), buffer.toUInt())

    fun glBindFramebuffer(target: Int, framebuffer: Int) {
        framebuffers?.bind(target, framebuffer)
        platform.gles3.glBindFramebuffer(target.toUInt(), framebuffer.toUInt())
    }

    fun glBindTexture(target: Int, texture: Int) =
        platform.gles3.glBindTexture(target.toUInt(), texture.toUInt())

    fun glBindVertexArray(array: Int) = platform.gles3.glBindVertexArray(array.toUInt())

    fun glBlendEquation(mode: Int) = platform.gles3.glBlendEquation(mode.toUInt())

    fun glBlendFunc(sfactor: Int, dfactor: Int) =
        platform.gles3.glBlendFunc(sfactor.toUInt(), dfactor.toUInt())

    /**
     * On an iPhone, a blit whose source is a slice of a texture array reads
     * slice 0, whichever slice is attached (A18, iOS 27; the simulator is
     * right). `glCopyTexSubImage` reads the attached one, so those blits are
     * copies here. A copy cannot scale and ignores the scissor, and no caller
     * wants either.
     */
    fun glBlitFramebuffer(
        srcX0: Int,
        srcY0: Int,
        srcX1: Int,
        srcY1: Int,
        dstX0: Int,
        dstY0: Int,
        dstX1: Int,
        dstY1: Int,
        mask: Int,
        filter: Int,
    ) {
        val colors = framebuffers
        if (colors == null || colors.readSlice == FramebufferColors.NO_SLICE) {
            platform.gles3.glBlitFramebuffer(
                srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask.toUInt(), filter.toUInt(),
            )
            return
        }

        val width = srcX1 - srcX0
        val height = srcY1 - srcY0
        require(width == dstX1 - dstX0 && height == dstY1 - dstY0) { "a slice is copied at its own size" }
        val texture = colors.drawTexture
        val slice = colors.drawSlice
        if (slice == FramebufferColors.NO_SLICE) {
            withTexture(GL_TEXTURE_2D, platform.gles3.GL_TEXTURE_BINDING_2D, texture) {
                platform.gles3.glCopyTexSubImage2D(it, 0, dstX0, dstY0, srcX0, srcY0, width, height)
            }
        } else {
            withTexture(GL_TEXTURE_2D_ARRAY, platform.gles3.GL_TEXTURE_BINDING_2D_ARRAY, texture) {
                platform.gles3.glCopyTexSubImage3D(it, 0, dstX0, dstY0, slice, srcX0, srcY0, width, height)
            }
        }
    }

    /** Binds [texture] for [block] and puts the unit's own texture back, as a blit leaves it. */
    private inline fun withTexture(target: Int, binding: Int, texture: Int, block: (UInt) -> Unit) = memScoped {
        val before = alloc<IntVar>()
        platform.gles3.glGetIntegerv(binding.toUInt(), before.ptr)
        platform.gles3.glBindTexture(target.toUInt(), texture.toUInt())
        block(target.toUInt())
        platform.gles3.glBindTexture(target.toUInt(), before.value.toUInt())
    }

    fun glBufferData(target: Int, size: Int, data: Buffer?, usage: Int) = data.withPointer {
        platform.gles3.glBufferData(target.toUInt(), size.convert(), it, usage.toUInt())
    }

    fun glBufferSubData(target: Int, offset: Int, size: Int, data: Buffer) = data.withPointer {
        platform.gles3.glBufferSubData(target.toUInt(), offset.convert(), size.convert(), it)
    }

    fun glCheckFramebufferStatus(target: Int): Int =
        platform.gles3.glCheckFramebufferStatus(target.toUInt()).toInt()

    fun glClear(mask: Int) = platform.gles3.glClear(mask.toUInt())

    fun glClearColor(red: Float, green: Float, blue: Float, alpha: Float) =
        platform.gles3.glClearColor(red, green, blue, alpha)

    fun glClientWaitSync(sync: Long, flags: Int, timeoutNanos: Long): Int =
        platform.gles3.glClientWaitSync(sync.toCPointer(), flags.toUInt(), timeoutNanos.toULong()).toInt()

    fun glColorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) =
        platform.gles3.glColorMask(red.gl, green.gl, blue.gl, alpha.gl)

    fun glCompileShader(shader: Int) = platform.gles3.glCompileShader(shader.toUInt())

    fun glCreateProgram(): Int = platform.gles3.glCreateProgram().toInt()

    fun glCreateShader(type: Int): Int = platform.gles3.glCreateShader(type.toUInt()).toInt()

    fun glDeleteBuffers(n: Int, buffers: IntArray, offset: Int) =
        buffers.names(n, offset) { platform.gles3.glDeleteBuffers(n, it) }

    fun glDeleteFramebuffers(n: Int, framebuffers: IntArray, offset: Int) =
        framebuffers.names(n, offset) { platform.gles3.glDeleteFramebuffers(n, it) }

    fun glDeleteProgram(program: Int) = platform.gles3.glDeleteProgram(program.toUInt())

    fun glDeleteShader(shader: Int) = platform.gles3.glDeleteShader(shader.toUInt())

    fun glDeleteSync(sync: Long) = platform.gles3.glDeleteSync(sync.toCPointer())

    fun glDeleteTextures(n: Int, textures: IntArray, offset: Int) =
        textures.names(n, offset) { platform.gles3.glDeleteTextures(n, it) }

    fun glDeleteVertexArrays(n: Int, arrays: IntArray, offset: Int) =
        arrays.names(n, offset) { platform.gles3.glDeleteVertexArrays(n, it) }

    fun glDetachShader(program: Int, shader: Int) =
        platform.gles3.glDetachShader(program.toUInt(), shader.toUInt())

    fun glDisable(cap: Int) = platform.gles3.glDisable(cap.toUInt())

    fun glDrawArrays(mode: Int, first: Int, count: Int) =
        platform.gles3.glDrawArrays(mode.toUInt(), first, count)

    fun glDrawArraysInstanced(mode: Int, first: Int, count: Int, instanceCount: Int) =
        platform.gles3.glDrawArraysInstanced(mode.toUInt(), first, count, instanceCount)

    fun glEnable(cap: Int) = platform.gles3.glEnable(cap.toUInt())

    fun glEnableVertexAttribArray(index: Int) =
        platform.gles3.glEnableVertexAttribArray(index.toUInt())

    fun glFenceSync(condition: Int, flags: Int): Long =
        platform.gles3.glFenceSync(condition.toUInt(), flags.toUInt()).toLong()

    fun glFramebufferTexture2D(target: Int, attachment: Int, textarget: Int, texture: Int, level: Int) {
        framebuffers?.attach(target, texture, FramebufferColors.NO_SLICE)
        platform.gles3.glFramebufferTexture2D(
            target.toUInt(), attachment.toUInt(), textarget.toUInt(), texture.toUInt(), level,
        )
    }

    fun glFramebufferTextureLayer(target: Int, attachment: Int, texture: Int, level: Int, layer: Int) {
        framebuffers?.attach(target, texture, layer)
        platform.gles3.glFramebufferTextureLayer(
            target.toUInt(), attachment.toUInt(), texture.toUInt(), level, layer,
        )
    }

    fun glGenBuffers(n: Int, buffers: IntArray, offset: Int) =
        buffers.names(n, offset) { platform.gles3.glGenBuffers(n, it) }

    fun glGenFramebuffers(n: Int, framebuffers: IntArray, offset: Int) =
        framebuffers.names(n, offset) { platform.gles3.glGenFramebuffers(n, it) }

    fun glGenTextures(n: Int, textures: IntArray, offset: Int) =
        textures.names(n, offset) { platform.gles3.glGenTextures(n, it) }

    fun glGenVertexArrays(n: Int, arrays: IntArray, offset: Int) =
        arrays.names(n, offset) { platform.gles3.glGenVertexArrays(n, it) }

    fun glGetError(): Int = platform.gles3.glGetError().toInt()

    fun glGetIntegerv(pname: Int, params: IntArray, offset: Int) =
        params.usePinned { platform.gles3.glGetIntegerv(pname.toUInt(), it.addressOf(offset)) }

    fun glGetProgramInfoLog(program: Int): String? = infoLog(
        length = { platform.gles3.glGetProgramiv(program.toUInt(), GL_INFO_LOG_LENGTH.toUInt(), it) },
        read = { size, out -> platform.gles3.glGetProgramInfoLog(program.toUInt(), size, null, out) },
    )

    fun glGetProgramiv(program: Int, pname: Int, params: IntArray, offset: Int) = params.usePinned {
        platform.gles3.glGetProgramiv(program.toUInt(), pname.toUInt(), it.addressOf(offset))
    }

    fun glGetShaderInfoLog(shader: Int): String? = infoLog(
        length = { platform.gles3.glGetShaderiv(shader.toUInt(), GL_INFO_LOG_LENGTH.toUInt(), it) },
        read = { size, out -> platform.gles3.glGetShaderInfoLog(shader.toUInt(), size, null, out) },
    )

    fun glGetShaderiv(shader: Int, pname: Int, params: IntArray, offset: Int) = params.usePinned {
        platform.gles3.glGetShaderiv(shader.toUInt(), pname.toUInt(), it.addressOf(offset))
    }

    fun glGetString(name: Int): String? =
        platform.gles3.glGetString(name.toUInt())?.reinterpret<ByteVar>()?.toKString()

    fun glGetUniformLocation(program: Int, name: String): Int =
        platform.gles3.glGetUniformLocation(program.toUInt(), name)

    fun glLinkProgram(program: Int) = platform.gles3.glLinkProgram(program.toUInt())

    fun glMapBufferRange(target: Int, offset: Int, length: Int, access: Int): Buffer? =
        platform.gles3.glMapBufferRange(target.toUInt(), offset.convert(), length.convert(), access.toUInt())
            ?.let { ByteBuffer.mapped(it.reinterpret(), length) }

    fun glPixelStorei(pname: Int, param: Int) = platform.gles3.glPixelStorei(pname.toUInt(), param)

    /** Client-memory form; writes from the buffer's position on. */
    fun glReadPixels(x: Int, y: Int, width: Int, height: Int, format: Int, type: Int, pixels: Buffer) =
        pixels.withPointer {
            platform.gles3.glReadPixels(x, y, width, height, format.toUInt(), type.toUInt(), it)
        }

    /** Bound-PBO form: [offset] addresses the pixel-pack buffer. */
    fun glReadPixels(x: Int, y: Int, width: Int, height: Int, format: Int, type: Int, offset: Int) =
        platform.gles3.glReadPixels(
            x, y, width, height, format.toUInt(), type.toUInt(), offset.toLong().toCPointer<ByteVar>(),
        )

    fun glScissor(x: Int, y: Int, width: Int, height: Int) =
        platform.gles3.glScissor(x, y, width, height)

    fun glShaderSource(shader: Int, source: String) = memScoped {
        val text = allocPointerTo<ByteVar>()
        text.value = source.cstr.ptr
        platform.gles3.glShaderSource(shader.toUInt(), 1, text.ptr, null)
    }

    fun glTexImage2D(
        target: Int,
        level: Int,
        internalformat: Int,
        width: Int,
        height: Int,
        border: Int,
        format: Int,
        type: Int,
        pixels: Buffer?,
    ) = pixels.withPointer {
        platform.gles3.glTexImage2D(
            target.toUInt(), level, internalformat, width, height, border, format.toUInt(), type.toUInt(), it,
        )
    }

    fun glTexParameteri(target: Int, pname: Int, param: Int) =
        platform.gles3.glTexParameteri(target.toUInt(), pname.toUInt(), param)

    fun glTexStorage2D(target: Int, levels: Int, internalformat: Int, width: Int, height: Int) =
        platform.gles3.glTexStorage2D(target.toUInt(), levels, internalformat.toUInt(), width, height)

    fun glTexStorage3D(target: Int, levels: Int, internalformat: Int, width: Int, height: Int, depth: Int) =
        platform.gles3.glTexStorage3D(target.toUInt(), levels, internalformat.toUInt(), width, height, depth)

    fun glTexSubImage3D(
        target: Int,
        level: Int,
        xoffset: Int,
        yoffset: Int,
        zoffset: Int,
        width: Int,
        height: Int,
        depth: Int,
        format: Int,
        type: Int,
        pixels: Buffer,
    ) = pixels.withPointer {
        platform.gles3.glTexSubImage3D(
            target.toUInt(), level, xoffset, yoffset, zoffset, width, height, depth,
            format.toUInt(), type.toUInt(), it,
        )
    }

    fun glUniform1f(location: Int, v0: Float) = platform.gles3.glUniform1f(location, v0)

    fun glUniform1i(location: Int, v0: Int) = platform.gles3.glUniform1i(location, v0)

    fun glUniform2f(location: Int, v0: Float, v1: Float) = platform.gles3.glUniform2f(location, v0, v1)

    fun glUniform3f(location: Int, v0: Float, v1: Float, v2: Float) =
        platform.gles3.glUniform3f(location, v0, v1, v2)

    fun glUniform4f(location: Int, v0: Float, v1: Float, v2: Float, v3: Float) =
        platform.gles3.glUniform4f(location, v0, v1, v2, v3)

    fun glUniformMatrix4fv(location: Int, count: Int, transpose: Boolean, value: FloatArray, offset: Int) =
        value.usePinned {
            platform.gles3.glUniformMatrix4fv(location, count, transpose.gl, it.addressOf(offset))
        }

    fun glUnmapBuffer(target: Int): Boolean =
        platform.gles3.glUnmapBuffer(target.toUInt()).toInt() != GL_FALSE

    fun glUseProgram(program: Int) = platform.gles3.glUseProgram(program.toUInt())

    fun glVertexAttribDivisor(index: Int, divisor: Int) =
        platform.gles3.glVertexAttribDivisor(index.toUInt(), divisor.toUInt())

    fun glVertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) =
        platform.gles3.glVertexAttribPointer(
            index.toUInt(), size, type.toUInt(), normalized.gl, stride, offset.toLong().toCPointer<ByteVar>(),
        )

    fun glViewport(x: Int, y: Int, width: Int, height: Int) =
        platform.gles3.glViewport(x, y, width, height)

    // -------------------------------------------------------------- helpers

    private val Boolean.gl: UByte get() = if (this) 1u else 0u

    private inline fun Buffer?.withPointer(crossinline block: (CPointer<ByteVar>?) -> Unit) {
        if (this == null) block(null) else usePointer { block(it) }
    }

    /** GL object names travel as `GLuint*`; a Kotlin IntArray has the same layout. */
    private inline fun IntArray.names(n: Int, offset: Int, block: (CPointer<UIntVar>) -> Unit) {
        require(offset >= 0 && n > 0 && n <= size - offset) { "$n names at $offset do not fit $size" }
        usePinned { block(it.addressOf(offset).reinterpret()) }
    }

    private inline fun infoLog(
        length: (CPointer<IntVar>) -> Unit,
        read: (Int, CPointer<ByteVar>) -> Unit,
    ): String? = memScoped {
        val size = alloc<IntVar>()
        length(size.ptr)
        if (size.value <= 0) return null
        val text = allocArray<ByteVar>(size.value)
        read(size.value, text)
        text.toKString()
    }
}
