package ch.lkmc.bangnidraw.data

import android.util.Log
import ch.lkmc.bangnidraw.IosFiles
import ch.lkmc.bangnidraw.engine.core.GallerySyncDecision
import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.synchronized
import java.io.File
import java.io.IOException
import java.lang.System

internal enum class GalleryExportOutcome { SUCCESS, FAILURE }

/**
 * The gallery mirror, as PNG files in the app's Files folder.
 *
 * Not the Photos library: that asks for a permission, and add-only access
 * cannot replace an image it added, so every sync would leave another copy.
 * [GallerySyncDecision] and the tamper rule are Android's: a copy the user
 * edited, replaced or renamed is theirs, and the next sync writes a new one.
 *
 * A copy is recorded by name. The container's absolute path changes with
 * every app update.
 */
class GalleryExporter internal constructor(
    private val folder: File = IosFiles.documents,
    private val staging: File = IosFiles.caches,
) {
    data class Outcome(
        val galleryUri: String,
        val syncedAt: Long,
        /** The file's modification time (ms) after our write. */
        val modifiedAt: Long,
        val bytes: Long,
    )

    /** Choosing a free name and taking it must not interleave with another sync. */
    private val lock = Monitor()

    /** Null on failure: the caller keeps its record and a later sync retries. */
    fun sync(
        recordedUri: String?,
        recordedModifiedAt: Long,
        recordedBytes: Long,
        displayName: String,
        png: ByteArray,
    ): Outcome? = try {
        synchronized(lock) {
            val current = recordedUri?.let(::fileFor)?.takeIf { it.isFile }
            val action = GallerySyncDecision.decide(
                uriPresent = current != null,
                isOwner = true,
                threw = false,
                modifiedByOther = current != null &&
                    isModified(current, recordedModifiedAt, recordedBytes),
            )
            val kept = current.takeIf { action == GallerySyncDecision.Action.REWRITE }
            val target = destination(displayName, "png", kept)
            write(target, png)
            // The painting was renamed: the new copy is in place, so the old
            // one goes. A failed delete leaves an extra file, not a lost one.
            if (kept != null && kept != target && !kept.delete()) {
                Log.w(TAG, "could not remove the copy under its old name")
            }
            Outcome(
                galleryUri = SCHEME + target.name,
                syncedAt = System.currentTimeMillis(),
                modifiedAt = target.lastModified(),
                bytes = target.length(),
            )
        }
    } catch (e: IOException) {
        Log.w(TAG, "the copy could not be written; will retry", e)
        null
    }

    /** A new file each time, never the mirror. */
    fun saveAs(displayName: String, bytes: ByteArray, format: ImageEncode.Format): Boolean = try {
        synchronized(lock) { write(destination(displayName, format.extension, null), bytes) }
        true
    } catch (e: IOException) {
        Log.w(TAG, "export failed", e)
        false
    }

    fun delete(uriString: String) {
        val file = fileFor(uriString) ?: return
        if (file.isFile && !file.delete()) Log.w(TAG, "could not delete the copy")
    }

    /**
     * Removes the copy that includes the tracing image once the image stops
     * qualifying. True when nothing is left to do, false to try again.
     */
    fun withdraw(recordedUri: String?, recordedModifiedAt: Long, recordedBytes: Long): Boolean {
        val file = recordedUri?.let(::fileFor) ?: return true
        if (!file.isFile || isModified(file, recordedModifiedAt, recordedBytes)) return true

        return file.delete()
    }

    private fun isModified(file: File, recordedModifiedAt: Long, recordedBytes: Long): Boolean =
        recordedModifiedAt != 0L && recordedBytes != 0L &&
            (file.lastModified() != recordedModifiedAt || file.length() != recordedBytes)

    /** [kept] when it already carries this name, otherwise a name nobody has. */
    private fun destination(displayName: String, extension: String, kept: File?): File {
        // A leading dot would hide the file.
        val stem = displayName.trimStart('.').ifBlank { FALLBACK_STEM }
        for (number in 0..MAX_NUMBER) {
            val suffix = if (number == 0) "" else " ($number)"
            val candidate = File(folder, "$stem$suffix.$extension")
            if (candidate == kept || !candidate.exists()) return candidate
        }
        throw IOException("no free name for this painting")
    }

    /** Whole or not at all: written beside the caches, then renamed in. */
    private fun write(target: File, bytes: ByteArray) {
        val partial = File(staging, PARTIAL_NAME)
        AtomicFiles.write(partial, bytes)
        if (!partial.renameTo(target)) {
            partial.delete()
            throw IOException("could not publish the copy")
        }
    }

    /** The record comes from project.json, so it must name one file in [folder]. */
    private fun fileFor(uri: String): File? {
        if (!uri.startsWith(SCHEME)) return null
        val name = uri.removePrefix(SCHEME)
        if (name.isBlank() || name == "." || name == ".." || '/' in name) return null

        return File(folder, name)
    }

    private companion object {
        const val TAG = "GalleryExporter"
        const val SCHEME = "files:"
        const val FALLBACK_STEM = "painting"
        const val PARTIAL_NAME = "copy.partial"
        const val MAX_NUMBER = 9_999
    }
}
