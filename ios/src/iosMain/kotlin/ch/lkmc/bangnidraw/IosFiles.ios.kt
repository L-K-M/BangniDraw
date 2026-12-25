package ch.lkmc.bangnidraw

import java.io.File
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.numberWithBool

/** The app container's directories, each created on first use. */
internal object IosFiles {
    /** Paintings, presets, palettes and settings: Android's `filesDir`. */
    val applicationSupport: File by lazy { directory(NSApplicationSupportDirectory) }

    val caches: File by lazy { directory(NSCachesDirectory) }

    /** What the Files app shows as this app's folder. */
    val documents: File by lazy { directory(NSDocumentDirectory) }

    /** Files copied in from a picker, deleted once imported. */
    val imports: File by lazy { File(caches, "imports").apply { mkdirs() } }

    /** Read-only resources Xcode copied into the bundle. */
    val bundle: File by lazy { File(checkNotNull(NSBundle.mainBundle.resourcePath)) }

    /**
     * Paintings stay on this device unless the user shares them or keeps
     * copies: Android's backup rules leave them out of cloud backups too.
     */
    fun excludeFromBackup(file: File) {
        NSURL.fileURLWithPath(file.absolutePath, isDirectory = file.isDirectory).setResourceValue(
            NSNumber.numberWithBool(true),
            forKey = NSURLIsExcludedFromBackupKey,
            error = null,
        )
    }

    private fun directory(which: NSSearchPathDirectory): File {
        val path = NSSearchPathForDirectoriesInDomains(which, NSUserDomainMask, true).first() as String
        return File(path).apply { mkdirs() }
    }
}
