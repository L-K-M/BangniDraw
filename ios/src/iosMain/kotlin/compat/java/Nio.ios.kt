package java.nio

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.posix.memcpy

// Its names are C macros in the framework header.
@kotlin.native.HiddenFromObjC
class ByteOrder private constructor(private val name: String) {
    override fun toString(): String = name

    companion object {
        val BIG_ENDIAN = ByteOrder("BIG_ENDIAN")
        val LITTLE_ENDIAN = ByteOrder("LITTLE_ENDIAN")

        /** Every Apple target is little-endian. */
        fun nativeOrder(): ByteOrder = LITTLE_ENDIAN
    }
}

class BufferOverflowException : RuntimeException()

class BufferUnderflowException : RuntimeException()

/** Position and limit bookkeeping, counted in elements as on the JVM. */
abstract class Buffer(private val capacity: Int) {
    protected var index: Int = 0
    protected var end: Int = capacity

    fun capacity(): Int = capacity
    fun position(): Int = index
    fun limit(): Int = end
    fun remaining(): Int = end - index
    fun hasRemaining(): Boolean = index < end

    protected fun moveTo(position: Int) {
        require(position in 0..end) { "position $position is outside 0..$end" }
        index = position
    }

    protected fun limitTo(limit: Int) {
        require(limit in 0..capacity) { "limit $limit is outside 0..$capacity" }
        end = limit
        if (index > limit) index = limit
    }

    protected fun advanceForWrite(count: Int): Int {
        if (count > end - index) throw BufferOverflowException()
        return index.also { index += count }
    }

    protected fun advanceForRead(count: Int): Int {
        if (count > end - index) throw BufferUnderflowException()
        return index.also { index += count }
    }

    protected fun checkIndex(i: Int) {
        if (i !in 0 until end) throw IndexOutOfBoundsException("$i is outside 0..<$end")
    }

    /** The bytes from the current position on, valid inside [block] only. */
    abstract fun <R> usePointer(block: (CPointer<ByteVar>?) -> R): R
}

/**
 * Bytes on the Kotlin heap, or in memory the GL driver mapped.
 *
 * `allocateDirect` returns a heap array too: Kotlin/Native pins an array to
 * hand its address to C without a copy, so there is nothing a second, native
 * kind of allocation would save.
 */
class ByteBuffer private constructor(
    private val heap: ByteArray?,
    private val mapped: CPointer<ByteVar>?,
    private val base: Int,
    capacity: Int,
) : Buffer(capacity) {

    private var order: ByteOrder = ByteOrder.BIG_ENDIAN

    fun order(order: ByteOrder): ByteBuffer = apply { this.order = order }
    fun order(): ByteOrder = order

    fun position(position: Int): ByteBuffer = apply { moveTo(position) }
    fun limit(limit: Int): ByteBuffer = apply { limitTo(limit) }
    fun rewind(): ByteBuffer = apply { moveTo(0) }

    fun clear(): ByteBuffer = apply {
        limitTo(capacity())
        moveTo(0)
    }

    fun flip(): ByteBuffer = apply {
        limitTo(index)
        moveTo(0)
    }

    fun duplicate(): ByteBuffer = ByteBuffer(heap, mapped, base, capacity()).also {
        it.limitTo(end)
        it.moveTo(index)
    }

    fun slice(): ByteBuffer = ByteBuffer(heap, mapped, base + index, remaining())

    fun array(): ByteArray = heap ?: throw UnsupportedOperationException("mapped memory has no array")

    fun get(): Byte = byteAt(advanceForRead(1))

    fun get(index: Int): Byte {
        checkIndex(index)
        return byteAt(index)
    }

    fun get(out: ByteArray): ByteBuffer = get(out, 0, out.size)

    fun get(out: ByteArray, offset: Int, length: Int): ByteBuffer = apply {
        if (offset < 0 || length < 0 || length > out.size - offset) throw IndexOutOfBoundsException()
        val from = base + advanceForRead(length)
        if (length == 0) return@apply
        if (heap != null) {
            heap.copyInto(out, offset, from, from + length)
        } else {
            out.usePinned { memcpy(it.addressOf(offset), mapped!! + from, length.toULong()) }
        }
    }

    fun put(value: Byte): ByteBuffer = apply { setByte(advanceForWrite(1), value) }

    fun put(source: ByteArray): ByteBuffer = put(source, 0, source.size)

    fun put(source: ByteArray, offset: Int, length: Int): ByteBuffer = apply {
        if (offset < 0 || length < 0 || length > source.size - offset) throw IndexOutOfBoundsException()
        val to = base + advanceForWrite(length)
        if (length == 0) return@apply
        if (heap != null) {
            source.copyInto(heap, to, offset, offset + length)
        } else {
            source.usePinned { memcpy(mapped!! + to, it.addressOf(offset), length.toULong()) }
        }
    }

    fun putShort(value: Short): ByteBuffer = apply { write(value.toLong(), Short.SIZE_BYTES) }
    fun putInt(value: Int): ByteBuffer = apply { write(value.toLong(), Int.SIZE_BYTES) }

    val short: Short get() = read(advanceForRead(Short.SIZE_BYTES), Short.SIZE_BYTES).toShort()
    val int: Int get() = read(advanceForRead(Int.SIZE_BYTES), Int.SIZE_BYTES).toInt()

    fun asFloatBuffer(): FloatBuffer {
        val bytes = array()
        check(order === ByteOrder.nativeOrder()) { "a float view needs the native byte order" }
        return FloatBuffer(bytes, base + index, remaining() / Float.SIZE_BYTES)
    }

    fun asLongBuffer(): LongBuffer = LongBuffer(array(), base + index, remaining() / Long.SIZE_BYTES, order)

    override fun <R> usePointer(block: (CPointer<ByteVar>?) -> R): R {
        val at = base + index
        return when {
            mapped != null -> block(mapped + at)
            heap == null || at >= heap.size -> block(null)
            else -> heap.usePinned { block(it.addressOf(at)) }
        }
    }

    private fun byteAt(i: Int): Byte = if (heap != null) heap[base + i] else mapped!![base + i]

    private fun setByte(i: Int, value: Byte) {
        if (heap != null) heap[base + i] = value else mapped!![base + i] = value
    }

    private fun write(value: Long, bytes: Int) {
        val at = advanceForWrite(bytes)
        for (i in 0 until bytes) {
            val shift = 8 * if (order === ByteOrder.BIG_ENDIAN) bytes - 1 - i else i
            setByte(at + i, (value ushr shift).toByte())
        }
    }

    private fun read(at: Int, bytes: Int): Long {
        var value = 0L
        for (i in 0 until bytes) {
            val shift = 8 * if (order === ByteOrder.BIG_ENDIAN) bytes - 1 - i else i
            value = value or ((byteAt(at + i).toLong() and 0xFF) shl shift)
        }
        return value
    }

    companion object {
        fun allocate(capacity: Int): ByteBuffer = ByteBuffer(ByteArray(capacity), null, 0, capacity)

        fun allocateDirect(capacity: Int): ByteBuffer = allocate(capacity)

        fun wrap(bytes: ByteArray): ByteBuffer = ByteBuffer(bytes, null, 0, bytes.size)

        /** The JVM keeps the whole array reachable; no caller here moves outside the range. */
        fun wrap(bytes: ByteArray, offset: Int, length: Int): ByteBuffer =
            wrap(bytes).limit(offset + length).position(offset)

        /** Memory C owns, for as long as C keeps it mapped. */
        fun mapped(pointer: CPointer<ByteVar>, capacity: Int): ByteBuffer =
            ByteBuffer(null, pointer, 0, capacity)
    }
}

/** A native-order view of a heap buffer, for vertex data. */
class FloatBuffer internal constructor(
    private val bytes: ByteArray,
    private val base: Int,
    capacity: Int,
) : Buffer(capacity) {

    fun position(position: Int): FloatBuffer = apply { moveTo(position) }
    fun limit(limit: Int): FloatBuffer = apply { limitTo(limit) }

    fun clear(): FloatBuffer = apply {
        limitTo(capacity())
        moveTo(0)
    }

    fun flip(): FloatBuffer = apply {
        limitTo(index)
        moveTo(0)
    }

    fun put(value: Float): FloatBuffer = apply {
        bytes.setFloatAt(base + advanceForWrite(1) * Float.SIZE_BYTES, value)
    }

    fun put(source: FloatArray): FloatBuffer = put(source, 0, source.size)

    fun put(source: FloatArray, offset: Int, length: Int): FloatBuffer = apply {
        if (offset < 0 || length < 0 || length > source.size - offset) throw IndexOutOfBoundsException()
        val to = base + advanceForWrite(length) * Float.SIZE_BYTES
        if (length == 0) return@apply
        source.usePinned { from ->
            bytes.usePinned { into ->
                memcpy(into.addressOf(to), from.addressOf(offset), (length * Float.SIZE_BYTES).toULong())
            }
        }
    }

    fun get(index: Int): Float {
        checkIndex(index)
        return bytes.getFloatAt(base + index * Float.SIZE_BYTES)
    }

    override fun <R> usePointer(block: (CPointer<ByteVar>?) -> R): R {
        val at = base + index * Float.SIZE_BYTES
        return if (at >= bytes.size) block(null) else bytes.usePinned { block(it.addressOf(at)) }
    }
}

/** Read-only: `TileCodec.isAllZero`'s wide scan is its one user. */
class LongBuffer internal constructor(
    private val bytes: ByteArray,
    private val base: Int,
    capacity: Int,
    private val order: ByteOrder,
) : Buffer(capacity) {

    fun get(index: Int): Long {
        checkIndex(index)
        val native = bytes.getLongAt(base + index * Long.SIZE_BYTES)
        return if (order === ByteOrder.nativeOrder()) native else native.reverseBytes()
    }

    private fun Long.reverseBytes(): Long {
        var result = 0L
        for (i in 0 until Long.SIZE_BYTES) result = (result shl 8) or ((this ushr (8 * i)) and 0xFF)
        return result
    }

    override fun <R> usePointer(block: (CPointer<ByteVar>?) -> R): R = bytes.usePinned {
        block(it.addressOf(base + index * Long.SIZE_BYTES))
    }
}
