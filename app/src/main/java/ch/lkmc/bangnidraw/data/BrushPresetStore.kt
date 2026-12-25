package ch.lkmc.bangnidraw.data

import android.util.Log
import ch.lkmc.bangnidraw.engine.core.BrushModel
import ch.lkmc.bangnidraw.engine.core.BrushPreset
import ch.lkmc.bangnidraw.engine.core.BrushPresets
import ch.lkmc.bangnidraw.engine.core.BufferMode
import ch.lkmc.bangnidraw.engine.core.Curve
import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.isSafePathSegment
import ch.lkmc.bangnidraw.engine.core.synchronized
import java.io.File
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Loads immutable built-ins from assets and user overrides from
 * `filesDir/brushes/` (`docs/plan/04-tools.md` §5.1).
 *
 * The store takes a plain [File] and an asset abstraction. Its decisions and
 * disk behavior therefore run in the JVM suite without a Context.
 *
 * The public entry points hold one lock, mirroring `PaletteStore`: the
 * `@Singleton` instance is shared, and `CanvasViewModel` persists a preset
 * from a fresh, untracked `appScope.launch(Dispatchers.IO)` per slider
 * release, so two saves of the same preset genuinely overlap. `AtomicFiles`
 * guarantees each write lands whole; only serializing the callers stops one
 * of them being lost while its caller is told it succeeded.
 */
class BrushPresetStore internal constructor(
    private val root: File,
    private val assets: BrushPresetAssets,
) {

    private val lock = Monitor()

    /** Built-ins in asset order, replaced or extended by valid user files. */
    fun load(): List<BrushPreset> {
        synchronized(lock) {
            AtomicFiles.sweepTmp(root)

            val presets = LinkedHashMap<String, BrushPreset>()
            loadBuiltIns(presets)
            loadUsers(presets)
            return presets.values.toList()
        }
    }

    /** Writes a user preset or built-in override; asset bytes are never touched. */
    @Throws(IOException::class)
    fun save(preset: BrushPreset) {
        synchronized(lock) {
            require(isSafePathSegment(preset.id)) {
                "preset id must be a single safe path segment"
            }
            if (!root.isDirectory && !root.mkdirs()) throw IOException("could not create $root")

            AtomicFiles.write(userFile(preset.id), encode(preset).encodeToByteArray())
        }
    }

    /** Deletes only the user file, revealing the immutable built-in again. */
    fun reset(id: String): Boolean {
        synchronized(lock) {
            if (!isSafePathSegment(id)) return false

            val file = userFile(id)
            return !file.exists() || file.delete()
        }
    }

    private fun loadBuiltIns(out: LinkedHashMap<String, BrushPreset>) {
        val names = try {
            assets.names()
        } catch (e: IOException) {
            Log.w(TAG, "brush assets could not be listed", e)
            return
        }

        for (name in names) {
            val preset = try {
                decode(name, assets.read(name), PresetOrigin.Asset)
            } catch (e: IOException) {
                Log.w(TAG, "brush asset $name could not be read", e)
                null
            }
            if (preset == null) continue
            if (preset.id !in out) {
                out[preset.id] = preset
                continue
            }

            Log.w(TAG, "brush asset $name duplicates preset ${preset.id}; dropped")
        }
    }

    private fun loadUsers(out: LinkedHashMap<String, BrushPreset>) {
        val files = root.listFiles { file -> file.isFile && file.name.endsWith(JSON_SUFFIX) }
            ?.sortedBy { it.name }
            .orEmpty()

        for (file in files) {
            val preset = try {
                decode(file.name, file.readText(), PresetOrigin.User)
            } catch (e: IOException) {
                Log.w(TAG, "user brush ${file.name} could not be read", e)
                null
            }
            if (preset == null) continue
            if (file.nameWithoutExtension == preset.id) {
                val migrated = migrateLegacyOverride(preset, out[preset.id])
                out[preset.id] = migrated
                if (migrated != preset) persistMigration(file, migrated)

                continue
            }

            Log.w(TAG, "user brush ${file.name} has id ${preset.id}; dropped")
        }
    }

    /**
     * Old paintbrush overrides predate watercolor and must not mask its
     * replacement. Like the calligraphy upgrade, the user's file keeps every
     * tuned field; the graft only adds the wet behaviour and forces the fields
     * its invariants require.
     */
    private fun migrateLegacyOverride(
        preset: BrushPreset,
        current: BrushPreset?,
    ): BrushPreset {
        if (preset.id != BrushPresets.PAINTBRUSH_ID) return preset
        if (preset.watercolor != null) return preset
        val replacement = current ?: return preset
        val behavior = replacement.watercolor ?: return preset

        return try {
            preset.copy(
                watercolor = behavior,
                icon = replacement.icon,
                eraseMode = false,
                model = BrushModel.Standard,
                mixing = true,
                opacity = 1f,
                pressureOpacity = Curve.One,
                bufferMode = BufferMode.Accumulate,
            )
        } catch (e: IllegalArgumentException) {
            // Any invariant the user's file cannot satisfy — today the size
            // window the wet pass cannot serve (1960 < sizeMax <= 2048) —
            // adopts the replacement with size and flow instead, and says so.
            Log.w(TAG, "paintbrush override rejected the watercolor graft; adopting replacement", e)
            replacement.withSize(preset.size).copy(flow = preset.flow)
        }
    }

    private fun persistMigration(file: File, preset: BrushPreset) {
        try {
            AtomicFiles.write(
                file,
                encode(preset).encodeToByteArray(),
            )
        } catch (e: IOException) {
            Log.w(TAG, "migrated brush ${preset.id} could not be saved", e)
        }
    }

    private fun decode(source: String, text: String, origin: PresetOrigin): BrushPreset? = try {
        val element = json.parseToJsonElement(text)
        val version = element.jsonObject[VERSION_KEY]?.jsonPrimitive?.intOrNull ?: FORMAT_VERSION
        if (version > FORMAT_VERSION) {
            Log.w(TAG, "brush $source uses newer format $version; dropped")
            return null
        }

        val decoded = json.decodeFromJsonElement<BrushPreset>(element)
        // Old calligraphy overrides predate the model field. Preserve every
        // user edit while adopting the built-in's new rendering semantics.
        val preset = if (
            origin == PresetOrigin.User &&
            decoded.id == BrushPresets.CALLIGRAPHY_ID &&
            MODEL_KEY !in element.jsonObject
        ) {
            Log.i(TAG, "upgrading legacy user brush $source to ChineseInk")
            decoded.copy(model = BrushModel.ChineseInk)
        } else {
            decoded
        }
        if (!isSafePathSegment(preset.id)) {
            Log.w(TAG, "brush $source has an unsafe id; dropped")
            return null
        }
        preset
    } catch (e: SerializationException) {
        Log.w(TAG, "brush $source is unreadable; dropped", e)
        null
    } catch (e: IllegalArgumentException) {
        // BrushPreset and its nested value types validate on construction.
        Log.w(TAG, "brush $source is invalid; dropped", e)
        null
    }

    private fun encode(preset: BrushPreset): String {
        val fields = json.encodeToJsonElement(preset).jsonObject
        val versioned = buildJsonObject {
            put(VERSION_KEY, FORMAT_VERSION)
            for ((key, value) in fields) put(key, value)
        }
        return json.encodeToString(versioned)
    }

    private fun userFile(id: String): File = File(root, "$id$JSON_SUFFIX")

    private enum class PresetOrigin {
        Asset,
        User,
    }

    private companion object {
        const val TAG = "BrushPresetStore"
        const val FORMAT_VERSION = 1
        const val VERSION_KEY = "v"
        const val MODEL_KEY = "model"
        const val JSON_SUFFIX = ".json"

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }
    }
}
