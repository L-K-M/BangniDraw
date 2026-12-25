package ch.lkmc.bangnidraw.data

import android.net.Uri
import ch.lkmc.bangnidraw.IosFiles
import java.io.File

/** The share sheet's staging area; the system reclaims it with the caches. */
class ShareCache {
    fun stage(fileName: String, bytes: ByteArray): Uri =
        Uri.fromFile(ShareStaging(File(IosFiles.caches, "share")).stage(fileName, bytes))
}
