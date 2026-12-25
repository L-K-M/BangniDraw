package ch.lkmc.bangnidraw.data

import ch.lkmc.bangnidraw.IosFiles
import java.io.File
import java.io.IOException

/** The built-in brushes, copied into the app bundle from the Android assets. */
internal class BundleBrushPresetAssets : BrushPresetAssets {
    private val directory = File(IosFiles.bundle, BRUSH_PRESET_DIRECTORY)

    override fun names(): List<String> =
        directory.list()?.filter { it.endsWith(".json") }?.sorted()
            ?: throw IOException("the bundle has no $BRUSH_PRESET_DIRECTORY directory")

    override fun read(name: String): String = File(directory, name).readText()
}
