package ch.lkmc.bangnidraw.data

import java.nio.ByteBuffer

// The absolute puts, which only the codec's tests use: they leave the
// position alone, as the JDK's do.

internal fun ByteBuffer.putShort(index: Int, value: Short) = at(index) { putShort(value) }

internal fun ByteBuffer.putInt(index: Int, value: Int) = at(index) { putInt(value) }

private inline fun ByteBuffer.at(index: Int, put: ByteBuffer.() -> Unit): ByteBuffer {
    val mark = position()
    position(index)
    put()
    position(mark)
    return this
}
