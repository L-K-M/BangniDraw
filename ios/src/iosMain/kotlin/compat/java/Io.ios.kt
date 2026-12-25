package java.io

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.posix.EINTR
import platform.posix.F_BARRIERFSYNC
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.close as posixClose
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.fsync
import platform.posix.mkdir as posixMkdir
import platform.posix.open as posixOpen
import platform.posix.opendir
import platform.posix.read as posixRead
import platform.posix.readdir
import platform.posix.remove as posixRemove
import platform.posix.rename
import platform.posix.stat
import platform.posix.strerror
import platform.posix.write as posixWrite

/** The type DataStore throws on this platform, so one catch covers both. */
typealias IOException = androidx.datastore.core.IOException

class EOFException(message: String? = null) : IOException(message, null)

private const val DIRECTORY_MODE = 0b111_111_111
private const val FILE_MODE = 0b110_110_110
private const val COPY_CHUNK = 64 * 1024
private const val MILLIS_PER_SECOND = 1_000L
private const val NANOS_PER_MILLI = 1_000_000L

private fun failure(what: String): IOException =
    IOException("$what: ${strerror(errno)?.toKString() ?: "errno $errno"}", null)

/** A path, with the file operations the shared stores use. Same results as the JDK's. */
class File(path: String) {

    constructor(parent: String, child: String) : this(join(parent, child))
    constructor(parent: File?, child: String) : this(if (parent == null) child else join(parent.path, child))

    val path: String = normalize(path)
    val name: String get() = path.substringAfterLast(separatorChar)
    val parentFile: File?
        get() = when (val cut = path.lastIndexOf(separatorChar)) {
            -1 -> null
            0 -> if (path.length == 1) null else File("/")
            else -> File(path.substring(0, cut))
        }
    val absolutePath: String
        get() = if (path.startsWith(separatorChar)) {
            path
        } else {
            join(NSFileManager.defaultManager.currentDirectoryPath, path)
        }
    val nameWithoutExtension: String get() = name.substringBeforeLast('.')
    val extension: String get() = name.substringAfterLast('.', "")

    val isFile: Boolean get() = mode() == S_IFREG
    val isDirectory: Boolean get() = mode() == S_IFDIR
    fun exists(): Boolean = mode() != null

    private fun mode(): Int? = memScoped {
        val info = alloc<stat>()
        if (stat(path, info.ptr) == 0) info.st_mode.toInt() and S_IFMT else null
    }

    fun length(): Long = memScoped {
        val info = alloc<stat>()
        if (stat(path, info.ptr) == 0) info.st_size else 0L
    }

    fun lastModified(): Long = memScoped {
        val info = alloc<stat>()
        if (stat(path, info.ptr) != 0) return@memScoped 0L
        info.st_mtimespec.tv_sec * MILLIS_PER_SECOND + info.st_mtimespec.tv_nsec / NANOS_PER_MILLI
    }

    val usableSpace: Long
        get() {
            val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(path, null)
            return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L
        }

    fun mkdir(): Boolean = posixMkdir(path, DIRECTORY_MODE.convert()) == 0

    fun mkdirs(): Boolean {
        if (exists()) return false
        if (mkdir()) return true
        val parent = parentFile ?: return false
        return (parent.mkdirs() || parent.isDirectory) && mkdir()
    }

    /** Removes a file or an empty directory. */
    fun delete(): Boolean = posixRemove(path) == 0

    fun deleteRecursively(): Boolean {
        var deleted = true
        // Never through a symbolic link: only a real directory is descended into.
        if (isDirectory && !isSymbolicLink()) {
            listFiles()?.forEach { deleted = it.deleteRecursively() && deleted }
        }
        return (delete() || !exists()) && deleted
    }

    private fun isSymbolicLink(): Boolean = memScoped {
        val info = alloc<stat>()
        platform.posix.lstat(path, info.ptr) == 0 &&
            info.st_mode.toInt() and S_IFMT == platform.posix.S_IFLNK
    }

    fun renameTo(target: File): Boolean = rename(path, target.path) == 0

    fun list(): Array<String>? {
        val directory = opendir(path) ?: return null
        val names = ArrayList<String>()
        try {
            while (true) {
                val entry = readdir(directory)?.pointed ?: break
                val name = entry.d_name.toKString()
                if (name != "." && name != "..") names += name
            }
        } finally {
            closedir(directory)
        }
        return names.toTypedArray()
    }

    fun listFiles(): Array<File>? = list()?.map { File(this, it) }?.toTypedArray()

    fun listFiles(filter: (File) -> Boolean): Array<File>? =
        listFiles()?.filter(filter)?.toTypedArray()

    fun walkTopDown(): Sequence<File> = sequence {
        yield(this@File)
        if (isDirectory) listFiles()?.forEach { yieldAll(it.walkTopDown()) }
    }

    fun resolve(relative: String): File = File(this, relative)

    fun inputStream(): FileInputStream = FileInputStream(this)
    fun outputStream(): FileOutputStream = FileOutputStream(this)

    fun readBytes(): ByteArray = inputStream().use { it.readBytes() }
    fun readText(): String = readBytes().decodeToString()
    fun writeBytes(bytes: ByteArray) = outputStream().use { it.write(bytes) }
    fun writeText(text: String) = writeBytes(text.encodeToByteArray())
    fun appendText(text: String) =
        FileOutputStream(this, append = true).use { it.write(text.encodeToByteArray()) }

    fun createNewFile(): Boolean {
        if (exists()) return false
        writeBytes(ByteArray(0))
        return true
    }

    fun copyTo(target: File, overwrite: Boolean = false): File {
        if (!isFile) throw IOException("$path is not a file", null)
        if (target.exists() && !overwrite) throw IOException("$target already exists", null)
        target.parentFile?.mkdirs()
        inputStream().use { input ->
            target.outputStream().use { output ->
                val chunk = ByteArray(COPY_CHUNK)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    output.write(chunk, 0, read)
                }
            }
        }
        return target
    }

    fun toPath(): File = this

    override fun toString(): String = path
    override fun equals(other: Any?): Boolean = other is File && other.path == path
    override fun hashCode(): Int = path.hashCode()

    companion object {
        const val separatorChar = '/'
        const val separator = "/"

        private fun join(parent: String, child: String): String =
            if (parent.endsWith(separatorChar)) parent + child else parent + separatorChar + child

        private fun normalize(path: String): String {
            val single = path.replace(Regex("/{2,}"), "/")
            return if (single.length > 1) single.removeSuffix(separator) else single
        }
    }
}

abstract class InputStream : AutoCloseable {
    /** The next byte as 0..255, or -1 at the end. */
    open fun read(): Int {
        val one = ByteArray(1)
        while (true) {
            val count = read(one, 0, 1)
            if (count < 0) return -1
            if (count == 1) return one[0].toInt() and 0xFF
        }
    }

    fun read(into: ByteArray): Int = read(into, 0, into.size)

    /** How many bytes were read, or -1 at the end. */
    abstract fun read(into: ByteArray, offset: Int, length: Int): Int

    fun readBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(COPY_CHUNK)
        while (true) {
            val count = read(chunk)
            if (count < 0) return out.toByteArray()
            out.write(chunk, 0, count)
        }
    }

    fun buffered(): InputStream = this as? BufferedInputStream ?: BufferedInputStream(this)

    override fun close() = Unit
}

private class BufferedInputStream(private val source: InputStream) : InputStream() {
    private val buffer = ByteArray(COPY_CHUNK)
    private var at = 0
    private var filled = 0

    override fun read(): Int = if (fill()) buffer[at++].toInt() and 0xFF else -1

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fill()) return -1
        val count = minOf(length, filled - at)
        buffer.copyInto(into, offset, at, at + count)
        at += count
        return count
    }

    private fun fill(): Boolean {
        while (at == filled) {
            filled = source.read(buffer)
            at = 0
            if (filled < 0) {
                filled = 0
                return false
            }
        }
        return true
    }

    override fun close() = source.close()
}

class ByteArrayInputStream(private val bytes: ByteArray) : InputStream() {
    private var at = 0

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (at == bytes.size) return -1
        val count = minOf(length, bytes.size - at)
        bytes.copyInto(into, offset, at, at + count)
        at += count
        return count
    }
}

class FileInputStream(file: File) : InputStream() {
    private var descriptor = posixOpen(file.path, O_RDONLY).also {
        if (it < 0) throw failure("could not open $file")
    }

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || length > into.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        if (descriptor < 0) throw IOException("the stream is closed", null)
        while (true) {
            val count = into.usePinned { posixRead(descriptor, it.addressOf(offset), length.convert()) }
            if (count > 0) return count.toInt()
            if (count == 0L) return -1
            if (errno != EINTR) throw failure("could not read")
        }
    }

    override fun close() {
        if (descriptor >= 0) posixClose(descriptor)
        descriptor = -1
    }
}

class DataInputStream(private val source: InputStream) : InputStream() {
    override fun read(into: ByteArray, offset: Int, length: Int): Int = source.read(into, offset, length)

    fun readFully(into: ByteArray) {
        var filled = 0
        while (filled < into.size) {
            val count = read(into, filled, into.size - filled)
            if (count < 0) throw EOFException()
            filled += count
        }
    }

    override fun close() = source.close()
}

abstract class OutputStream : AutoCloseable {
    open fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)
    fun write(bytes: ByteArray) = write(bytes, 0, bytes.size)
    abstract fun write(bytes: ByteArray, offset: Int, length: Int)
    open fun flush() = Unit
    override fun close() = Unit

    fun buffered(): OutputStream = this as? BufferedOutputStream ?: BufferedOutputStream(this)
}

private class BufferedOutputStream(private val sink: OutputStream) : OutputStream() {
    private val buffer = ByteArray(COPY_CHUNK)
    private var filled = 0

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (length > buffer.size - filled) drain()
        if (length >= buffer.size) {
            sink.write(bytes, offset, length)
            return
        }
        bytes.copyInto(buffer, filled, offset, offset + length)
        filled += length
    }

    private fun drain() {
        if (filled > 0) sink.write(buffer, 0, filled)
        filled = 0
    }

    override fun flush() {
        drain()
        sink.flush()
    }

    // The sink closes even when the last bytes cannot be written.
    override fun close() = sink.use { drain() }
}

class ByteArrayOutputStream(initialSize: Int = 32) : OutputStream() {
    private var buffer = ByteArray(initialSize.coerceAtLeast(1))
    private var count = 0

    fun size(): Int = count
    fun toByteArray(): ByteArray = buffer.copyOf(count)

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > bytes.size - offset) throw IndexOutOfBoundsException()
        val needed = count + length
        if (needed < 0) throw IOException("a byte array cannot hold this much", null)
        if (needed > buffer.size) buffer = buffer.copyOf(maxOf(needed, grown(buffer.size)))
        bytes.copyInto(buffer, count, offset, offset + length)
        count = needed
    }

    private fun grown(size: Int): Int = if (size > Int.MAX_VALUE / 2) Int.MAX_VALUE - 8 else size * 2
}

/** An open file's descriptor, for the one thing the stores do with it. */
class FileDescriptor internal constructor(private val stream: FileOutputStream) {

    /**
     * Puts the written bytes on disk before anything written later. Apple's
     * `fsync` only reaches the drive's cache, and the barrier is what orders
     * the data ahead of the rename that publishes it; volumes without barrier
     * support get the plain call.
     */
    fun sync() {
        val descriptor = stream.openDescriptor()
        if (fcntl(descriptor, F_BARRIERFSYNC) == -1 && fsync(descriptor) != 0) {
            throw failure("could not sync")
        }
    }
}

class FileOutputStream(file: File, append: Boolean = false) : OutputStream() {
    private var descriptor = posixOpen(
        file.path,
        O_WRONLY or O_CREAT or if (append) O_APPEND else O_TRUNC,
        FILE_MODE,
    ).also { if (it < 0) throw failure("could not open $file") }

    val fd: FileDescriptor = FileDescriptor(this)

    internal fun openDescriptor(): Int {
        if (descriptor < 0) throw IOException("the stream is closed", null)
        return descriptor
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > bytes.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return
        val target = openDescriptor()
        bytes.usePinned { pinned ->
            var written = 0
            while (written < length) {
                val count = posixWrite(target, pinned.addressOf(offset + written), (length - written).convert())
                if (count >= 0) {
                    written += count.toInt()
                } else if (errno != EINTR) {
                    throw failure("could not write")
                }
            }
        }
    }

    override fun close() {
        if (descriptor < 0) return
        val result = posixClose(descriptor)
        descriptor = -1
        if (result != 0 && errno != EINTR) throw failure("could not close")
    }
}
