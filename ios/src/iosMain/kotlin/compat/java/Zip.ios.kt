package java.util.zip

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.experimental.ExperimentalNativeApi
import kotlin.experimental.and
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.zlib.MAX_WBITS
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NEED_DICT
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.ZLIB_VERSION
import platform.zlib.crc32
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream

class DataFormatException(message: String? = null) : Exception(message)

class ZipException(message: String? = null) : IOException(message, null)

class CRC32 {
    private var crc = 0uL

    val value: Long get() = crc.toLong()

    fun reset() {
        crc = 0uL
    }

    fun update(bytes: ByteArray) = update(bytes, 0, bytes.size)

    fun update(bytes: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        crc = bytes.usePinned { crc32(crc, it.addressOf(offset).reinterpret(), length.convert()) }
    }
}

/** zlib's own memory, which the garbage collector cannot see. */
private class NativeStream(private val release: (CPointer<z_stream>) -> Unit) {
    val stream = nativeHeap.alloc<z_stream>().apply {
        zalloc = null
        zfree = null
        opaque = null
        next_in = null
        avail_in = 0u
    }
    var ended = false
        private set

    fun end() {
        if (ended) return
        ended = true
        release(stream.ptr)
        nativeHeap.free(stream)
    }
}

/** What [Deflater] and [Inflater] share: one z_stream and the input it is eating. */
abstract class ZStreamCodec internal constructor(release: (CPointer<z_stream>) -> Unit) : AutoCloseable {
    private val native = NativeStream(release)

    /** As in the JDK, for a codec nobody ends: reading a damaged file stops midway. */
    @OptIn(ExperimentalNativeApi::class)
    @Suppress("unused")
    private val cleaner = createCleaner(native) { it.end() }
    internal val stream get() = native.stream
    private var input = ByteArray(0)
    private var inputAt = 0
    private var inputEnd = 0
    internal var streamEnded = false

    fun finished(): Boolean = streamEnded
    fun needsInput(): Boolean = inputAt == inputEnd
    val remaining: Int get() = inputEnd - inputAt

    fun setInput(bytes: ByteArray) = setInput(bytes, 0, bytes.size)

    fun setInput(bytes: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > bytes.size - offset) throw IndexOutOfBoundsException()
        input = bytes
        inputAt = offset
        inputEnd = offset + length
    }

    /** One zlib call; returns its status and how many bytes it produced. */
    internal fun step(out: ByteArray, offset: Int, length: Int, call: () -> Int): Pair<Int, Int> {
        check(!native.ended) { "the codec has been closed" }
        if (offset < 0 || length < 0 || length > out.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return Z_OK to 0

        return out.usePinned { target ->
            // An empty array has no address to pin; zlib only reads avail_in bytes.
            val source = if (inputAt < inputEnd) input else PLACEHOLDER
            source.usePinned { from ->
                val at = if (source === input) inputAt else 0
                stream.next_in = from.addressOf(at).reinterpret()
                stream.avail_in = (inputEnd - inputAt).convert()
                stream.next_out = target.addressOf(offset).reinterpret()
                stream.avail_out = length.convert()
                val status = call()
                inputAt = inputEnd - stream.avail_in.toInt()
                stream.next_in = null
                stream.next_out = null
                status to length - stream.avail_out.toInt()
            }
        }
    }

    internal fun message(): String? = stream.msg?.toKString()

    fun end() = native.end()

    override fun close() = end()

    private companion object {
        val PLACEHOLDER = ByteArray(1)
    }
}

class Deflater(level: Int = DEFAULT_COMPRESSION, nowrap: Boolean = false) :
    ZStreamCodec(release = { deflateEnd(it) }) {
    private var finishing = false

    init {
        val status = deflateInit2_(
            stream.ptr, level, Z_DEFLATED, if (nowrap) -MAX_WBITS else MAX_WBITS,
            DEFAULT_MEM_LEVEL, Z_DEFAULT_STRATEGY, ZLIB_VERSION, sizeOf<z_stream>().toInt(),
        )
        check(status == Z_OK) { "zlib could not start a deflate stream: $status" }
    }

    fun finish() {
        finishing = true
    }

    fun deflate(out: ByteArray): Int = deflate(out, 0, out.size)

    fun deflate(out: ByteArray, offset: Int, length: Int): Int {
        val flush = if (finishing) Z_FINISH else Z_NO_FLUSH
        val (status, produced) = step(out, offset, length) { platform.zlib.deflate(stream.ptr, flush) }
        when (status) {
            Z_STREAM_END -> streamEnded = true
            Z_OK, Z_BUF_ERROR -> Unit
            else -> error("deflate failed: $status ${message()}")
        }
        return produced
    }

    companion object {
        const val DEFAULT_COMPRESSION = Z_DEFAULT_COMPRESSION
        const val BEST_SPEED = 1
        private const val DEFAULT_MEM_LEVEL = 8
    }
}

class Inflater(nowrap: Boolean = false) : ZStreamCodec(release = { inflateEnd(it) }) {

    init {
        val status = inflateInit2_(
            stream.ptr, if (nowrap) -MAX_WBITS else MAX_WBITS, ZLIB_VERSION, sizeOf<z_stream>().toInt(),
        )
        check(status == Z_OK) { "zlib could not start an inflate stream: $status" }
    }

    fun inflate(out: ByteArray): Int = inflate(out, 0, out.size)

    /** Bytes produced; 0 means finished, more input needed, or a truncated stream. */
    fun inflate(out: ByteArray, offset: Int, length: Int): Int {
        if (streamEnded) return 0
        val (status, produced) = step(out, offset, length) { platform.zlib.inflate(stream.ptr, Z_NO_FLUSH) }
        when (status) {
            Z_STREAM_END -> streamEnded = true
            Z_OK, Z_BUF_ERROR -> Unit
            Z_NEED_DICT -> throw DataFormatException("the stream needs a dictionary")
            else -> throw DataFormatException(message() ?: "zlib status $status")
        }
        return produced
    }
}

class ZipEntry(val name: String) {
    var method: Int = DEFLATED
    var size: Long = -1
    var compressedSize: Long = -1
    var crc: Long = -1
    val isDirectory: Boolean get() = name.endsWith("/")

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
    }
}

// The container's constants (APPNOTE.TXT 4.3 and 4.4).
private const val LOCAL_HEADER = 0x04034b50
private const val DATA_DESCRIPTOR = 0x08074b50
private const val CENTRAL_HEADER = 0x02014b50
private const val END_OF_CENTRAL = 0x06054b50
private const val FLAG_ENCRYPTED = 1
private const val FLAG_DESCRIPTOR = 1 shl 3
private const val FLAG_UTF8 = 1 shl 11
private const val VERSION_STORED = 10
private const val VERSION_DEFLATED = 20
private const val ZIP64_MARK = 0xFFFFFFFFL
private const val MAX_ENTRIES = 0xFFFF
private const val CHUNK = 32 * 1024

/** 1980-01-01, the format's zero: a document does not record when it was packed. */
private const val DOS_EPOCH_DATE = (1 shl 5) or 1

/** Writes a plain (never Zip64) archive the JDK, macOS and `unzip` all read. */
class ZipOutputStream(private val out: OutputStream) : OutputStream() {
    private class Written(val entry: ZipEntry, val flags: Int, val offset: Long)

    private val central = ArrayList<Written>()
    private val names = HashSet<String>()
    private var position = 0L
    private var open: Written? = null
    private var crc = CRC32()
    private var deflater: Deflater? = null
    private var rawSize = 0L
    private var packedSize = 0L
    private var finished = false
    private val chunk = ByteArray(CHUNK)

    fun putNextEntry(entry: ZipEntry) {
        closeEntry()
        if (!names.add(entry.name)) throw ZipException("duplicate entry: ${entry.name}")
        if (central.size == MAX_ENTRIES) throw ZipException("too many entries")
        val stored = entry.method == ZipEntry.STORED
        if (stored && (entry.size < 0 || entry.crc < 0)) {
            throw ZipException("a stored entry needs its size and crc up front")
        }

        val flags = FLAG_UTF8 or if (stored) 0 else FLAG_DESCRIPTOR
        val record = Written(entry, flags, position)
        val name = entry.name.encodeToByteArray()
        val header = LittleEndian()
            .int(LOCAL_HEADER)
            .short(if (stored) VERSION_STORED else VERSION_DEFLATED)
            .short(flags).short(entry.method)
            .short(0).short(DOS_EPOCH_DATE)
            .int(if (stored) entry.crc.toInt() else 0)
            .int(if (stored) entry.size.toInt() else 0)
            .int(if (stored) entry.size.toInt() else 0)
            .short(name.size).short(0)
            .bytes(name)
        emit(header.toByteArray())
        open = record
        crc = CRC32()
        rawSize = 0
        packedSize = 0
        deflater = if (stored) null else Deflater(nowrap = true)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (open == null) throw ZipException("no open entry")
        crc.update(bytes, offset, length)
        rawSize += length
        val packer = deflater
        if (packer == null) {
            packedSize += length
            emit(bytes, offset, length)
            return
        }
        packer.setInput(bytes, offset, length)
        while (!packer.needsInput()) emitDeflated(packer)
    }

    private fun emitDeflated(packer: Deflater): Int {
        val count = packer.deflate(chunk)
        packedSize += count
        emit(chunk, 0, count)
        return count
    }

    fun closeEntry() {
        val record = open ?: return
        open = null
        val entry = record.entry
        deflater?.let { packer ->
            packer.finish()
            while (!packer.finished()) emitDeflated(packer)
            packer.end()
            emit(
                LittleEndian().int(DATA_DESCRIPTOR).int(crc.value.toInt())
                    .int(packedSize.toInt()).int(rawSize.toInt()).toByteArray(),
            )
        }
        deflater = null
        if (entry.method == ZipEntry.STORED && (entry.size != rawSize || entry.crc != crc.value)) {
            throw ZipException("stored entry ${entry.name} is not what its header says")
        }
        if (rawSize >= ZIP64_MARK || packedSize >= ZIP64_MARK) {
            throw ZipException("entry ${entry.name} is too large")
        }
        entry.size = rawSize
        entry.compressedSize = packedSize
        entry.crc = crc.value
        central += record
    }

    fun finish() {
        if (finished) return
        closeEntry()
        finished = true
        val start = position
        for (record in central) {
            val entry = record.entry
            val name = entry.name.encodeToByteArray()
            val version = if (entry.method == ZipEntry.STORED) VERSION_STORED else VERSION_DEFLATED
            emit(
                LittleEndian()
                    .int(CENTRAL_HEADER)
                    .short(version).short(version)
                    .short(record.flags).short(entry.method)
                    .short(0).short(DOS_EPOCH_DATE)
                    .int(entry.crc.toInt()).int(entry.compressedSize.toInt()).int(entry.size.toInt())
                    .short(name.size).short(0).short(0).short(0).short(0).int(0)
                    .int(record.offset.toInt())
                    .bytes(name)
                    .toByteArray(),
            )
        }
        if (position >= ZIP64_MARK) throw ZipException("the archive is too large")
        emit(
            LittleEndian()
                .int(END_OF_CENTRAL).short(0).short(0)
                .short(central.size).short(central.size)
                .int((position - start).toInt()).int(start.toInt()).short(0)
                .toByteArray(),
        )
    }

    private fun emit(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        out.write(bytes, offset, length)
        position += length
    }

    override fun flush() = out.flush()

    override fun close() = out.use {
        try {
            finish()
        } finally {
            deflater?.end()
            deflater = null
        }
    }
}

private class LittleEndian {
    private val out = ByteArrayOutputStream(64)

    fun short(value: Int) = apply {
        out.write(value)
        out.write(value ushr 8)
    }

    fun int(value: Int) = apply {
        short(value)
        short(value ushr 16)
    }

    fun bytes(value: ByteArray) = apply { out.write(value) }

    fun toByteArray(): ByteArray = out.toByteArray()
}

/**
 * Reads entries front to back, like the JDK's: local headers only, a CRC
 * check at the end of every entry, [ZipException] for anything malformed.
 */
class ZipInputStream(private val source: InputStream) : InputStream() {
    // Bytes read ahead of what an inflater consumed go back in front.
    private var ahead = ByteArray(0)
    private var aheadAt = 0

    private var entry: ZipEntry? = null
    private var descriptor = false
    private var inflater: Inflater? = null
    private var storedLeft = 0L
    private var crc = CRC32()
    private var rawSize = 0L
    private var packedSize = 0L
    private var entryDone = true

    val nextEntry: ZipEntry?
        get() {
            closeEntry()
            return readHeader()
        }

    private fun readHeader(): ZipEntry? {
        val signature = ByteArray(Int.SIZE_BYTES)
        if (!readFully(signature, orEnd = true)) return null
        // The central directory ends the entries. The JDK also reads "not a
        // zip" as an empty archive; so does this.
        if (signature.int(0) != LOCAL_HEADER) return null
        val header = ByteArray(26).also { readFully(it) }
        val flags = header.short(2)
        val method = header.short(4)
        if (flags and FLAG_ENCRYPTED != 0) throw ZipException("encrypted ZIP entry not supported")
        if (method != ZipEntry.STORED && method != ZipEntry.DEFLATED) {
            throw ZipException("unsupported compression method $method")
        }
        descriptor = flags and FLAG_DESCRIPTOR != 0
        if (descriptor && method == ZipEntry.STORED) {
            throw ZipException("only DEFLATED entries can have EXT descriptor")
        }

        val name = ByteArray(header.short(22)).also { readFully(it) }
        readFully(ByteArray(header.short(24))) // the extra field
        val next = ZipEntry(name.decodeToString())
        next.method = method
        if (!descriptor) {
            next.crc = header.unsignedInt(10)
            next.compressedSize = header.unsignedInt(14)
            next.size = header.unsignedInt(18)
            if (next.compressedSize == ZIP64_MARK || next.size == ZIP64_MARK) {
                throw ZipException("Zip64 entries are not supported")
            }
            if (method == ZipEntry.STORED && next.compressedSize != next.size) {
                throw ZipException("a stored entry whose sizes differ")
            }
        }
        storedLeft = next.size
        inflater = if (method == ZipEntry.DEFLATED) Inflater(nowrap = true) else null
        crc = CRC32()
        rawSize = 0
        packedSize = 0
        entryDone = false
        entry = next
        return next
    }

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || length > into.size - offset) throw IndexOutOfBoundsException()
        if (entry == null || entryDone) return -1
        if (length == 0) return 0
        val count = inflater?.let { readInflated(it, into, offset, length) }
            ?: readStored(into, offset, length)
        if (count < 0) {
            finishEntry()
            return -1
        }
        crc.update(into, offset, count)
        rawSize += count
        return count
    }

    private fun readStored(into: ByteArray, offset: Int, length: Int): Int {
        if (storedLeft == 0L) return -1
        val count = readSome(into, offset, minOf(length.toLong(), storedLeft).toInt())
        if (count < 0) throw EOFException("unexpected end of ZIP entry")
        storedLeft -= count
        packedSize += count
        return count
    }

    private fun readInflated(from: Inflater, into: ByteArray, offset: Int, length: Int): Int {
        while (true) {
            val count = try {
                from.inflate(into, offset, length)
            } catch (failure: DataFormatException) {
                throw ZipException(failure.message)
            }
            if (count > 0) return count
            if (from.finished()) return -1
            if (!from.needsInput()) throw ZipException("the entry's data does not inflate")

            val chunk = ByteArray(CHUNK)
            val read = readSome(chunk, 0, chunk.size)
            if (read < 0) throw EOFException("unexpected end of ZIP entry")
            pending = chunk
            pendingEnd = read
            packedSize += read
            from.setInput(chunk, 0, read)
        }
    }

    private var pending = ByteArray(0)
    private var pendingEnd = 0

    private fun finishEntry() {
        val current = entry ?: return
        entryDone = true
        inflater?.let {
            val unused = it.remaining
            packedSize -= unused
            pushBack(pending, pendingEnd - unused, unused)
            pending = ByteArray(0)
            pendingEnd = 0
            it.end()
        }
        inflater = null
        if (descriptor) readDescriptor(current)
        if (current.size != rawSize) {
            throw ZipException("invalid entry size (expected ${current.size} but got $rawSize bytes)")
        }
        if (current.compressedSize != packedSize) {
            throw ZipException(
                "invalid entry compressed size (expected ${current.compressedSize} but got $packedSize bytes)",
            )
        }
        if (current.crc != crc.value) throw ZipException("invalid entry CRC")
    }

    private fun readDescriptor(current: ZipEntry) {
        // The signature is optional; without it the first word is the crc.
        val first = ByteArray(Int.SIZE_BYTES).also { readFully(it) }
        val signed = first.int(0) == DATA_DESCRIPTOR
        val rest = ByteArray(if (signed) 12 else 8).also { readFully(it) }
        val words = if (signed) rest else first + rest
        current.crc = words.unsignedInt(0)
        current.compressedSize = words.unsignedInt(4)
        current.size = words.unsignedInt(8)
    }

    fun closeEntry() {
        if (entry == null || entryDone) return
        val sink = ByteArray(CHUNK)
        do {
            val count = read(sink)
        } while (count >= 0)
    }

    private fun pushBack(bytes: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        ahead = bytes.copyOfRange(offset, offset + length) + ahead.copyOfRange(aheadAt, ahead.size)
        aheadAt = 0
    }

    private fun readSome(into: ByteArray, offset: Int, length: Int): Int {
        if (aheadAt == ahead.size) return source.read(into, offset, length)
        val count = minOf(length, ahead.size - aheadAt)
        ahead.copyInto(into, offset, aheadAt, aheadAt + count)
        aheadAt += count
        return count
    }

    /** Fills [into]; false only when the source ended first and [orEnd] allows it. */
    private fun readFully(into: ByteArray, orEnd: Boolean = false): Boolean {
        var filled = 0
        while (filled < into.size) {
            val count = readSome(into, filled, into.size - filled)
            if (count < 0) {
                if (orEnd) return false
                throw EOFException("unexpected end of ZIP file")
            }
            filled += count
        }
        return true
    }

    override fun close() {
        inflater?.end()
        inflater = null
        entryDone = true
        source.close()
    }
}

private fun ByteArray.short(at: Int): Int =
    (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

private fun ByteArray.int(at: Int): Int = short(at) or (short(at + 2) shl 16)

private fun ByteArray.unsignedInt(at: Int): Long = int(at).toLong() and 0xFFFFFFFFL
