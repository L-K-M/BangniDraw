package ch.lkmc.bangnidraw.data

import java.io.IOException

internal const val BRUSH_PRESET_DIRECTORY = "brushes"

/** The asset boundary behind the JVM-testable [BrushPresetStore]. */
internal interface BrushPresetAssets {

    @Throws(IOException::class)
    fun names(): List<String>

    @Throws(IOException::class)
    fun read(name: String): String
}
