package android.content

import android.net.Uri
import ch.lkmc.bangnidraw.AppStrings
import ch.lkmc.bangnidraw.IosFiles
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** The app itself: its strings, its directories, and files the user picked. */
class Context private constructor() {
    val filesDir: File get() = IosFiles.applicationSupport
    val cacheDir: File get() = IosFiles.caches
    val contentResolver = ContentResolver()

    fun getString(id: Int): String = AppStrings.get(id)

    companion object {
        val application = Context()
    }
}

class ContentResolver internal constructor() {
    fun openInputStream(uri: Uri): InputStream? = uri.toFile()?.inputStream()
    fun openOutputStream(uri: Uri): OutputStream? = uri.toFile()?.outputStream()
}
