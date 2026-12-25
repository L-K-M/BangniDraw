package ch.lkmc.bangnidraw

import java.io.File
import java.util.UUID
import platform.Foundation.NSTemporaryDirectory

/** `kotlin.io.path.createTempDirectory`, as the shared suites call it. */
internal class TempDirectory(private val file: File) {
    fun toFile(): File = file
}

internal fun createTempDirectory(prefix: String? = null) = TempDirectory(
    File(NSTemporaryDirectory(), "${prefix.orEmpty()}${UUID.randomUUID()}").apply { check(mkdirs()) },
)
