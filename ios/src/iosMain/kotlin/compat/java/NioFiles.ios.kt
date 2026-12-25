package java.nio.file

import java.io.File
import java.io.IOException

object Files {
    /** True when a file was deleted, false when there was none. */
    fun deleteIfExists(path: File): Boolean {
        if (path.delete()) return true
        if (path.exists()) throw IOException("could not delete $path", null)
        return false
    }
}
