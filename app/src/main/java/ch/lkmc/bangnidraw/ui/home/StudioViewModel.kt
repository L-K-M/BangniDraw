package ch.lkmc.bangnidraw.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.lkmc.bangnidraw.R
import ch.lkmc.bangnidraw.data.BangniProjectIo
import ch.lkmc.bangnidraw.data.CpuFlatten
import ch.lkmc.bangnidraw.data.GalleryExporter
import ch.lkmc.bangnidraw.data.GalleryExportOutcome
import ch.lkmc.bangnidraw.data.GalleryNames
import ch.lkmc.bangnidraw.data.ImageEncode
import ch.lkmc.bangnidraw.data.Prefs
import ch.lkmc.bangnidraw.data.ProjectStore
import ch.lkmc.bangnidraw.data.ReferenceImageCodec
import ch.lkmc.bangnidraw.data.ShareCache
import ch.lkmc.bangnidraw.engine.core.AppTheme
import ch.lkmc.bangnidraw.engine.core.BrushPresets
import ch.lkmc.bangnidraw.engine.core.CanvasSize
import ch.lkmc.bangnidraw.engine.core.Document
import ch.lkmc.bangnidraw.engine.core.Hand
import ch.lkmc.bangnidraw.engine.core.HapticsMode
import ch.lkmc.bangnidraw.engine.core.LayerId
import ch.lkmc.bangnidraw.engine.core.LayerStack
import ch.lkmc.bangnidraw.engine.core.LatestPublicationGate
import ch.lkmc.bangnidraw.engine.core.MemoryBudget
import ch.lkmc.bangnidraw.engine.core.MixerChoice
import ch.lkmc.bangnidraw.engine.core.Monitor
import ch.lkmc.bangnidraw.engine.core.PenButtonAction
import ch.lkmc.bangnidraw.engine.core.PressurePreference
import ch.lkmc.bangnidraw.engine.core.ReferenceGalleryPolicy
import ch.lkmc.bangnidraw.engine.core.TouchDrawingMode
import ch.lkmc.bangnidraw.engine.core.synchronized
import ch.lkmc.bangnidraw.ui.canvas.readDeviceMemory
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.lang.SecurityException
import java.lang.System
import java.util.UUID
import javax.inject.Inject
// Star import: Dispatchers.IO is a member on the JVM and an extension on iOS.
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * The Studio's half of persistence (roadmap 3c,
 * `docs/plan/06-document-and-persistence.md` §7, §8;
 * `docs/plan/08-ui-and-layout.md` §2): the shelf, newest first, with its
 * storage readout; creating a painting from the New Canvas dialog's spec;
 * the hold menu's verbs; and — since step 4 — the gallery mirror's
 * Studio-open sweep and the share path.
 */
@HiltViewModel
class StudioViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ProjectStore,
    private val prefs: Prefs,
    private val exporter: GalleryExporter,
    private val referenceImageCodec: ReferenceImageCodec,
    private val shareCache: ShareCache,
) : ViewModel() {

    /**
     * The shelf's decoded thumbnails, keyed like the cells' state — path plus
     * revision, so a checkpoint's rewrite can never serve stale pixels.
     *
     * A cache between the file and the grid because LazyGrid disposes cells
     * off-screen: without it, every scroll re-decodes a ~0.8 MB PNG, and a
     * long shelf stutters. Bounded well under a painting's own footprint;
     * evicted bitmaps are simply GC'd (never recycled while displayed).
     */
    private val thumbnailCache = object : LruCache<StudioThumbnailKey, Bitmap>(THUMBNAIL_CACHE_KIB) {
        // Rounded up: a sub-KiB bitmap must still count against the budget.
        override fun sizeOf(key: StudioThumbnailKey, value: Bitmap): Int =
            (value.byteCount + KIB - 1) / KIB
    }

    /** Cache-then-decode, on IO; the shelf cell suspends on this. */
    internal suspend fun thumbnailFor(key: StudioThumbnailKey): Bitmap? =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            thumbnailCache.get(key) ?: key.path?.let { path ->
                BitmapFactory.decodeFile(path)?.also { bitmap ->
                    // A decode racing a delete must not leave the entry
                    // behind. The pre-check skips the churn entirely for a
                    // file that is already gone; the re-check after the put
                    // catches a delete that lands between the two. Deleting
                    // runs evictThumbnails after the folder is gone, so every
                    // interleaving ends with the entry removed.
                    if (File(path).exists()) {
                        thumbnailCache.put(key, bitmap)
                        if (!File(path).exists()) thumbnailCache.remove(key)
                    }
                }
            }
        }

    /** Drops a deleted painting's pixels so the cache cannot outlive the shelf entry. */
    private fun evictThumbnails(id: String) {
        val dir = store.projectDir(id).path
        for (key in thumbnailCache.snapshot().keys) {
            val path = key.path ?: continue
            // Segment boundary: an id that prefixes another painting's id
            // must not take its neighbour's thumbnails with it.
            if (path == dir || path.startsWith(dir + File.separator)) {
                thumbnailCache.remove(key)
            }
        }
    }

    private var staleSyncJob: Job? = null
    private val refreshLock = Monitor()
    private val refreshPublications = LatestPublicationGate()
    private var refreshJob: Job? = null

    internal enum class PaintingAvailability {
        AVAILABLE,
        NEWER_VERSION,
        UNREADABLE,
    }

    internal data class Painting(
        val id: String,
        val title: String?,
        val updatedAtMillis: Long?,
        val thumbnail: File?,
        val bytes: Long,
        val galleryUri: String?,
        val referenceGalleryUri: String?,
        val availability: PaintingAvailability,
    )

    internal data class UiState(
        /** Newest first. */
        val paintings: List<Painting> = emptyList(),
        /** Sum of the project folders — 08 §2's "the only question that justifies deleting". */
        val totalBytes: Long = 0L,
        val freeBytes: Long = 0L,
        /** False until the first listing lands, so "empty" is never a flash of a lie. */
        val loaded: Boolean = false,
        val lastCustomSize: CanvasSize? = null,
        val handedness: Hand = Hand.RIGHT,
        val touchDrawingMode: TouchDrawingMode = TouchDrawingMode.ENABLED,
        val penButtonAction: PenButtonAction = PenButtonAction.Eraser,
        val eraserEndPreset: String = BrushPresets.HARD_ERASER_ID,
        val pressurePreference: PressurePreference = PressurePreference.LINEAR,
        val snapRightAngles: Boolean = false,
        val hapticsMode: HapticsMode = HapticsMode.ENABLED,
        val gallerySync: Boolean = true,
        val mixerChoice: MixerChoice = MixerChoice.PIGMENT,
        val debugLatency: Boolean = false,
    )

    private val _uiState = MutableStateFlow(UiState())
    internal val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    /**
     * The device budget the New Canvas dialog annotates its rows with. The
     * reference canvas only seeds the computation; the per-row layer counts
     * come from `MemoryBudget.maxLayersFor` per size (08 §2.1).
     */
    internal val budget: MemoryBudget.Result by lazy {
        MemoryBudget.compute(readDeviceMemory(context), CanvasSize(2048, 2048))
    }

    init {
        collectPreferences()
    }

    /** Records a Custom-row creation so the next dialog pre-fills it. */
    internal fun rememberCustomSize(size: CanvasSize) {
        viewModelScope.launch { prefs.setLastCustomSize(size) }
    }

    private fun collectPreferences() {
        viewModelScope.launch {
            prefs.lastCustomSize.collect { value ->
                _uiState.update { it.copy(lastCustomSize = value) }
            }
        }
        viewModelScope.launch {
            prefs.handedness.collect { value -> _uiState.update { it.copy(handedness = value) } }
        }
        viewModelScope.launch {
            prefs.touchDrawingMode.collect { value ->
                _uiState.update { it.copy(touchDrawingMode = value) }
            }
        }
        viewModelScope.launch {
            prefs.penButtonAction.collect { value ->
                _uiState.update { it.copy(penButtonAction = value) }
            }
        }
        viewModelScope.launch {
            prefs.eraserEndPreset.collect { value ->
                _uiState.update { it.copy(eraserEndPreset = value) }
            }
        }
        viewModelScope.launch {
            prefs.pressurePreference.collect { value ->
                _uiState.update { it.copy(pressurePreference = value) }
            }
        }
        viewModelScope.launch {
            prefs.snapRightAngles.collect { value ->
                _uiState.update { it.copy(snapRightAngles = value) }
            }
        }
        viewModelScope.launch {
            prefs.hapticsMode.collect { value -> _uiState.update { it.copy(hapticsMode = value) } }
        }
        viewModelScope.launch {
            prefs.gallerySync.collect { value -> _uiState.update { it.copy(gallerySync = value) } }
        }
        viewModelScope.launch {
            prefs.mixerChoice.collect { value -> _uiState.update { it.copy(mixerChoice = value) } }
        }
        viewModelScope.launch {
            prefs.debugLatency.collect { value -> _uiState.update { it.copy(debugLatency = value) } }
        }
    }

    /** Re-lists the shelf — on first show and every return from the Canvas. */
    fun refresh() {
        // Mutation callbacks invoke refresh from IO too; keep generation
        // issuance and job replacement in one order.
        synchronized(refreshLock) {
            val generation = refreshPublications.nextGeneration()
            refreshJob?.cancel()
            refreshJob = viewModelScope.launch(Dispatchers.IO) {
                val listed = store.list()
                coroutineContext.ensureActive()
                val paintings = listed.map {
                    Painting(
                        id = it.id,
                        title = it.title,
                        updatedAtMillis = it.updatedAt,
                        thumbnail = it.thumbnail,
                        bytes = it.bytes,
                        galleryUri = it.galleryUri,
                        referenceGalleryUri = it.referenceGalleryUri,
                        availability = when (it.availability) {
                            ProjectStore.ShelfAvailability.AVAILABLE ->
                                PaintingAvailability.AVAILABLE
                            ProjectStore.ShelfAvailability.NEWER_VERSION ->
                                PaintingAvailability.NEWER_VERSION
                            ProjectStore.ShelfAvailability.UNREADABLE ->
                                PaintingAvailability.UNREADABLE
                        },
                    )
                }
                val totalBytes = listed.sumOf { it.bytes }
                val freeBytes = store.freeBytes()
                coroutineContext.ensureActive()

                refreshPublications.publishIfCurrent(generation) {
                    _uiState.update { current ->
                        current.copy(
                            paintings = paintings,
                            totalBytes = totalBytes,
                            freeBytes = freeBytes,
                            loaded = true,
                        )
                    }

                    // This only filters metadata and schedules a coroutine;
                    // storage work never runs under the publication gate.
                    syncStale(listed)
                }
            }
        }
    }

    internal fun setAppTheme(value: AppTheme) {
        viewModelScope.launch { prefs.setAppTheme(value) }
    }

    internal fun setHandedness(value: Hand) {
        viewModelScope.launch { prefs.setHandedness(value) }
    }

    internal fun setTouchDrawingMode(value: TouchDrawingMode) {
        viewModelScope.launch { prefs.setTouchDrawingMode(value) }
    }

    internal fun setPenButtonAction(value: PenButtonAction) {
        viewModelScope.launch { prefs.setPenButtonAction(value) }
    }

    internal fun setEraserEndPreset(value: String) {
        viewModelScope.launch { prefs.setEraserEndPreset(value) }
    }

    internal fun setPressurePreference(value: PressurePreference) {
        viewModelScope.launch { prefs.setPressurePreference(value) }
    }

    internal fun setSnapRightAngles(value: Boolean) {
        viewModelScope.launch { prefs.setSnapRightAngles(value) }
    }

    internal fun setHapticsMode(value: HapticsMode) {
        viewModelScope.launch { prefs.setHapticsMode(value) }
    }

    internal fun setGallerySync(value: Boolean) {
        if (!value) staleSyncJob?.cancel()

        viewModelScope.launch {
            prefs.setGallerySync(value)
            if (value) refresh()
        }
    }

    internal fun setMixerChoice(value: MixerChoice) {
        viewModelScope.launch { prefs.setMixerChoice(value) }
    }

    internal fun setDebugLatency(value: Boolean) {
        viewModelScope.launch { prefs.setDebugLatency(value) }
    }

    /**
     * 06 §9.3's Studio-open row: any painting edited since its last gallery
     * sync catches up in the background, one at a time, on the CPU path. A
     * running sweep is left to finish rather than restarted per refresh.
     * The reference variant rides the same sweep — synced beside the
     * painting, withdrawn when the image no longer qualifies.
     */
    private fun syncStale(listed: List<ProjectStore.Summary>) {
        if (staleSyncJob?.isActive == true) return
        val stale = StudioGallerySyncPolicy.staleCandidates(listed)
        if (stale.isEmpty()) return
        staleSyncJob = viewModelScope.launch(Dispatchers.IO) {
            if (!prefs.gallerySync.first()) return@launch
            for (summary in stale) {
                val doc = (store.load(summary.id) as? ProjectStore.LoadResult.Loaded)
                    ?.document ?: continue
                val cleanPng = try {
                    val rgba = CpuFlatten.flatten(doc) { store.layerDir(doc.id, it) }
                    ImageEncode.encode(rgba, doc.width, doc.height, ImageEncode.Format.PNG)
                } catch (e: Exception) {
                    reportRenderFailure("sync render failed", e)
                    continue
                }
                val outcome = exporter.sync(
                    recordedUri = doc.galleryUri,
                    recordedModifiedAt = doc.galleryModifiedAt,
                    recordedBytes = doc.galleryBytes,
                    displayName = GalleryNames.sanitizeDisplayName(
                        doc.title,
                        context.getString(R.string.studio_untitled),
                    ),
                    png = cleanPng,
                ) ?: continue
                // The row was rewritten, so its state is recorded either way;
                // the painting only counts as caught up once the variant
                // settled too — a failed variant keeps the painting stale so
                // the next sweep retries both (the rewrite is idempotent).
                val variantSettled = syncReferenceVariant(doc)
                store.updateGalleryFields(
                    doc.id,
                    galleryUri = outcome.galleryUri,
                    lastGallerySyncAt = if (variantSettled) outcome.syncedAt else doc.lastGallerySyncAt,
                    galleryModifiedAt = outcome.modifiedAt,
                    galleryBytes = outcome.bytes,
                )
            }
        }
    }

    /**
     * The sweep's second half: the variant row, or its withdrawal. False
     * means a *retryable* failure — the row write or the withdrawal did not
     * land, so the painting must stay stale. An undecodable asset settles
     * instead: it never self-heals, and re-encoding the clean copy on every
     * sweep for it would churn forever.
     */
    private suspend fun syncReferenceVariant(doc: Document): Boolean {
        val reference = doc.tracingReference
        if (ReferenceGalleryPolicy.includes(reference) && reference != null) {
            val flat = referenceImageCodec.decodeFlatReference(doc.id, reference)
            if (flat == null) {
                // A gone or corrupt asset never self-heals — the loader
                // drops a missing one at open, so this is corruption or the
                // load→decode race, and the codec logged which. Settle
                // rather than keep the painting stale and re-encode the
                // clean copy on every sweep; the variant's row catches up
                // with the next organic edit (or the reference's removal).
                return true
            }
            val png = try {
                val rgba = CpuFlatten.flatten(doc, flat) { store.layerDir(doc.id, it) }
                ImageEncode.encode(rgba, doc.width, doc.height, ImageEncode.Format.PNG)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                reportRenderFailure("reference variant render failed", e)
                return false
            }
            val outcome = exporter.sync(
                recordedUri = doc.referenceGalleryUri,
                recordedModifiedAt = doc.referenceGalleryModifiedAt,
                recordedBytes = doc.referenceGalleryBytes,
                displayName = GalleryNames.withReferenceSuffix(
                    GalleryNames.sanitizeDisplayName(
                        doc.title,
                        context.getString(R.string.studio_untitled),
                    ),
                    context.getString(R.string.gallery_reference_suffix),
                ),
                png = png,
            ) ?: return false
            store.updateReferenceGalleryFields(
                doc.id,
                referenceGalleryUri = outcome.galleryUri,
                referenceGalleryModifiedAt = outcome.modifiedAt,
                referenceGalleryBytes = outcome.bytes,
            )
            // A failed project.json write is the sibling path's exposure too
            // (`updateGalleryFields`'s result is likewise not a gate here);
            // it never strands the row, only its recorded baseline.
            return true
        }
        if (doc.referenceGalleryUri == null) return true

        val settled = exporter.withdraw(
            recordedUri = doc.referenceGalleryUri,
            recordedModifiedAt = doc.referenceGalleryModifiedAt,
            recordedBytes = doc.referenceGalleryBytes,
        )
        if (!settled) return false

        store.updateReferenceGalleryFields(
            doc.id,
            referenceGalleryUri = null,
            referenceGalleryModifiedAt = 0L,
            referenceGalleryBytes = 0L,
        )
        return true
    }

    /**
     * §9.5's share: the same flatten, staged in `cacheDir/share` and served
     * through the FileProvider; [onReady] gets the grantable URI and mime on
     * the main thread and fires the chooser.
     */
    fun share(
        id: String,
        format: ImageEncode.Format,
        onReady: (android.net.Uri, String) -> Unit,
        onFailed: () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val doc = (store.load(id) as? ProjectStore.LoadResult.Loaded)?.document
            if (doc == null) {
                withContext(Dispatchers.Main) { onFailed() }
                return@launch
            }
            val bytes = try {
                val rgba = CpuFlatten.flatten(doc) { store.layerDir(doc.id, it) }
                ImageEncode.encode(rgba, doc.width, doc.height, format, quality = SHARE_QUALITY)
            } catch (e: Exception) {
                reportRenderFailure("share render failed", e)
                withContext(Dispatchers.Main) { onFailed() }
                return@launch
            }
            val name = GalleryNames.sanitizeDisplayName(
                doc.title,
                context.getString(R.string.studio_untitled),
            )
            val ext = if (format == ImageEncode.Format.PNG) "png" else "jpg"
            val mime = if (format == ImageEncode.Format.PNG) "image/png" else "image/jpeg"
            val uri = try {
                shareCache.stage("$name.$ext", bytes)
            } catch (e: IOException) {
                android.util.Log.w(LOG_TAG, "share staging failed", e)
                withContext(Dispatchers.Main) { onFailed() }
                return@launch
            }
            withContext(Dispatchers.Main) { onReady(uri, mime) }
        }
    }

    /**
     * Writes one painting to [uri] as a `.bangni` document — every layer, so
     * it opens on another machine with its stack intact. The caller obtained
     * [uri] from the system's create-document picker, which needs no
     * permission (the app has none, and keeping it that way is an ADR).
     */
    internal fun exportBangni(id: String, uri: android.net.Uri, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val doc = (store.load(id) as? ProjectStore.LoadResult.Loaded)?.document
            if (doc == null) {
                withContext(Dispatchers.Main) { onDone(false) }
                return@launch
            }
            val written = try {
                context.contentResolver.openOutputStream(uri)?.buffered()?.use { out ->
                    BangniProjectIo.export(
                        document = doc,
                        out = out,
                        layerDirFor = { layer -> store.layerDir(doc.id, layer) },
                        // The tracing image travels inside the file; a missing
                        // or unreadable asset exports as no reference at all.
                        referenceAsset = { reference ->
                            runCatching {
                                store.referenceFile(doc.id, reference.assetName)
                                    .takeIf { it.isFile }
                                    ?.readBytes()
                            }.getOrNull()
                        },
                    )
                } != null
            } catch (e: IOException) {
                android.util.Log.w(LOG_TAG, "bangni export failed", e)
                false
            } catch (e: SecurityException) {
                // A picker grant can be revoked between the pick and the write.
                android.util.Log.w(LOG_TAG, "bangni export refused", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(written) }
        }
    }

    /**
     * Reads a `.bangni` at [uri] into a new painting and reports its id.
     *
     * Layer ids are re-minted by [BangniProjectIo.import], so importing the
     * same file twice yields two independent paintings rather than two
     * folders sharing layer directory names.
     */
    internal fun importBangni(
        uri: android.net.Uri,
        onImported: (String) -> Unit,
        onFailed: (String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val result = try {
                context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
                    BangniProjectIo.import(
                        input = input,
                        id = id,
                        newLayerId = { LayerId(UUID.randomUUID().toString()) },
                        layerDirFor = { layer -> store.layerDir(id, layer) },
                        writeReferenceAsset = { name, bytes ->
                            store.writeReferenceAsset(id, name, bytes)
                        },
                    )
                }
            } catch (e: IOException) {
                android.util.Log.w(LOG_TAG, "bangni import failed", e)
                BangniProjectIo.ImportResult.Failed(e.message ?: "")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Nothing in the block above suspends today, so this cannot
                // fire — it is here so that adding a suspending call later
                // does not silently turn cancellation into a failed import.
                throw e
            } catch (e: Exception) {
                // Everything in the block reads a file the user picked.
                // Parse failures arrive as RuntimeExceptions — kotlinx's
                // SerializationException is an IllegalArgumentException, a
                // provider can throw IllegalState — and one escaping this
                // coroutine ends the process while they are only browsing.
                android.util.Log.w(LOG_TAG, "bangni import refused", e)
                BangniProjectIo.ImportResult.Failed(e.message ?: "")
            }
            if (result !is BangniProjectIo.ImportResult.Imported) {
                // The tiles this attempt already wrote would otherwise be an
                // orphan directory nothing ever lists.
                runCatching { store.delete(id) }
                val message = (result as? BangniProjectIo.ImportResult.Failed)?.message
                withContext(Dispatchers.Main) { onFailed(message) }
                return@launch
            }

            val titled = if (result.document.title.isBlank()) {
                result.document.copy(
                    title = context.getString(R.string.studio_untitled) + " " +
                        prefs.nextSketchNumber(),
                )
            } else {
                result.document
            }
            try {
                store.create(titled)
            } catch (e: IOException) {
                android.util.Log.w(LOG_TAG, "import create failed", e)
                runCatching { store.delete(id) }
                withContext(Dispatchers.Main) { onFailed(null) }
                return@launch
            }
            withContext(Dispatchers.Main) { onImported(id) }
        }
    }

    /**
     * Creates the painting the dialog specified and navigates once its folder
     * exists (08 §2.1: create, then open — the Canvas always finds a folder).
     * The title is minted here — "Sketch N", localized, numbers never reused
     * (06 §10). A failed write reports through [onFailed] instead of leaving
     * the dialog open and silent.
     */
    fun createPainting(
        size: CanvasSize,
        paperColor: Int,
        onCreated: (String) -> Unit,
        onFailed: () -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val id = UUID.randomUUID().toString()
            val number = prefs.nextSketchNumber()
            val title = context.getString(R.string.studio_untitled) + " " + number
            val now = System.currentTimeMillis()
            val document = Document(
                id = id,
                title = title,
                width = size.width,
                height = size.height,
                paperColor = paperColor,
                stack = LayerStack.initial { LayerId(UUID.randomUUID().toString()) },
                createdAt = now,
                updatedAt = now,
            )
            try {
                store.create(document)
            } catch (e: IOException) {
                android.util.Log.w(LOG_TAG, "create failed", e)
                withContext(Dispatchers.Main) { onFailed() }
                return@launch
            }
            withContext(Dispatchers.Main) { onCreated(id) }
        }
    }

    /**
     * §9.5's export "Save as…": a fresh gallery item, not the mirror.
     * [onDone] reports success on the main thread for the toast.
     */
    internal fun saveAsNewGalleryItem(id: String, onDone: (GalleryExportOutcome) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val doc = (store.load(id) as? ProjectStore.LoadResult.Loaded)?.document
            val ok = if (doc == null) {
                false
            } else {
                try {
                    val rgba = CpuFlatten.flatten(doc) { store.layerDir(doc.id, it) }
                    exporter.saveAs(
                        GalleryNames.sanitizeDisplayName(
                            doc.title,
                            context.getString(R.string.studio_untitled),
                        ),
                        ImageEncode.encode(rgba, doc.width, doc.height, ImageEncode.Format.PNG),
                        ImageEncode.Format.PNG,
                    )
                } catch (e: Exception) {
                    reportRenderFailure("save-as render failed", e)
                    false
                }
            }
            val outcome = if (ok) GalleryExportOutcome.SUCCESS else GalleryExportOutcome.FAILURE
            withContext(Dispatchers.Main) { onDone(outcome) }
        }
    }

    /**
     * The hold menu's delete, after its confirm dialog (06 §8). The gallery
     * copy goes only when the checkbox said so — it is the user's, and best
     * effort either way. [onDone] reports on the main thread whether the
     * project folder was actually removed, for the toast: a silent failure
     * here reads as a working delete.
     */
    fun delete(
        id: String,
        alsoGallery: Boolean,
        galleryUri: String?,
        referenceGalleryUri: String?,
        onDone: (Boolean) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (alsoGallery) {
                if (galleryUri != null) exporter.delete(galleryUri)
                if (referenceGalleryUri != null) exporter.delete(referenceGalleryUri)
            }
            val deleted = store.delete(id)
            evictThumbnails(id)
            refresh()
            withContext(Dispatchers.Main) { onDone(deleted) }
        }
    }

    /**
     * The hold menu's duplicate (06 §8): tiles yes, history no, fresh ids.
     * The localized " copy" suffix is built here — the store never holds
     * display text — and an empty source title gets the localized fallback
     * first, so the copy is never titled just "copy".
     */
    fun duplicate(id: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val newId = store.duplicate(id, titleTransform = { old ->
                old.ifEmpty { context.getString(R.string.studio_untitled) } +
                    context.getString(R.string.studio_copy_suffix)
            })
            refresh()
            withContext(Dispatchers.Main) { onDone(newId != null) }
        }
    }

    /** The hold menu's rename (06 §8); a blank title keeps the old name. */
    fun rename(id: String, title: String, onDone: (Boolean) -> Unit) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            onDone(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val renamed = store.rename(id, trimmed)
            refresh()
            withContext(Dispatchers.Main) { onDone(renamed) }
        }
    }

    private fun reportRenderFailure(message: String, error: Exception) {
        if (error is CancellationException) throw error

        android.util.Log.w(LOG_TAG, message, error)
    }

    private companion object {
        const val LOG_TAG = "StudioViewModel"
        const val SHARE_QUALITY = 90

        /** ~20 shelf thumbnails (a 4:3 512-longest PNG decodes to ≈0.8 MB). */
        const val KIB = 1024
        const val THUMBNAIL_CACHE_KIB = 16 * KIB
    }
}
