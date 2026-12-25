package android.net

import java.io.File
import platform.Foundation.NSURL

/** A file URL: every picker here hands over a copy inside the app's container. */
class Uri private constructor(private val text: String) {
    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is Uri && other.text == text
    override fun hashCode(): Int = text.hashCode()

    fun toFile(): File? = NSURL.URLWithString(text)?.takeIf { it.fileURL }?.path?.let(::File)

    companion object {
        fun parse(text: String): Uri = Uri(text)
        fun fromFile(file: File): Uri =
            Uri(NSURL.fileURLWithPath(file.absolutePath).absoluteString ?: "file://${file.absolutePath}")
    }
}
