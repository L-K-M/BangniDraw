package ch.lkmc.bangnidraw

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import ch.lkmc.bangnidraw.data.BRUSH_PRESET_DIRECTORY
import ch.lkmc.bangnidraw.data.BrushPresetStore
import ch.lkmc.bangnidraw.data.BundleBrushPresetAssets
import ch.lkmc.bangnidraw.data.GalleryExporter
import ch.lkmc.bangnidraw.data.PaletteStore
import ch.lkmc.bangnidraw.data.Prefs
import ch.lkmc.bangnidraw.data.ProjectStore
import ch.lkmc.bangnidraw.data.ReferenceImageCodec
import ch.lkmc.bangnidraw.data.ShareCache
import ch.lkmc.bangnidraw.engine.core.ColorMixer
import ch.lkmc.bangnidraw.engine.core.RgbMixer
import ch.lkmc.bangnidraw.engine.mixbox.MixboxBinding
import ch.lkmc.bangnidraw.ui.canvas.CanvasViewModel
import ch.lkmc.bangnidraw.ui.home.StudioViewModel
import ch.lkmc.bangnidraw.ui.theme.AppThemeViewModel
import java.io.File
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob

/**
 * What Hilt's `DataModule` and generated factories build on Android: the
 * process-wide stores, and one factory for the three ViewModels.
 */
internal object IosAppGraph {
    private val context = Context.application
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val projects by lazy {
        val root = File(context.filesDir, "projects").apply { mkdirs() }
        IosFiles.excludeFromBackup(root)
        ProjectStore(root)
    }
    private val brushes by lazy {
        BrushPresetStore(File(context.filesDir, BRUSH_PRESET_DIRECTORY), BundleBrushPresetAssets())
    }
    private val palettes by lazy { PaletteStore(File(context.filesDir, "palettes")) }
    private val prefs by lazy { Prefs(context, applicationScope) }
    private val exporter by lazy { GalleryExporter() }
    private val shareCache by lazy { ShareCache() }
    private val referenceImages by lazy { ReferenceImageCodec(projects) }
    private val colorMixer: ColorMixer by lazy { MixboxBinding.create() ?: RgbMixer }

    val viewModelFactory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
            when (modelClass) {
                AppThemeViewModel::class -> AppThemeViewModel(prefs)
                StudioViewModel::class ->
                    StudioViewModel(context, projects, prefs, exporter, referenceImages, shareCache)
                CanvasViewModel::class -> CanvasViewModel(
                    context = context,
                    store = projects,
                    referenceImageCodec = referenceImages,
                    presetStore = brushes,
                    paletteStore = palettes,
                    exporter = exporter,
                    shareCache = shareCache,
                    prefs = prefs,
                    availableColorMixer = colorMixer,
                    appScope = applicationScope,
                    savedStateHandle = extras.createSavedStateHandle(),
                )
                else -> error("no such ViewModel: $modelClass")
            } as T
    }
}
