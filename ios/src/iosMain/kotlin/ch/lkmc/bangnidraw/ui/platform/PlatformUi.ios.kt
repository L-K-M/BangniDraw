package ch.lkmc.bangnidraw.ui.platform

// The iOS half of Android's ui/platform; the signatures must stay identical.

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import ch.lkmc.bangnidraw.AppHost
import ch.lkmc.bangnidraw.CanvasShortcutSink
import ch.lkmc.bangnidraw.IosFiles
import ch.lkmc.bangnidraw.data.shared.BangniCodec
import ch.lkmc.bangnidraw.postToMain
import java.io.File
import java.util.UUID
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSItemProvider
import platform.Foundation.NSURL
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIAccessibilityIsSwitchControlRunning
import platform.UIKit.UIAccessibilityIsVoiceOverRunning
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UINavigationController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeImage
import platform.UniformTypeIdentifiers.loadFileRepresentationForContentType
import platform.darwin.NSObject

/**
 * Nothing to handle: iOS has no system back button, and the edge swipe is off
 * so it cannot leave a painting mid-stroke. The top strip's Back button runs
 * the same action.
 */
@Composable
internal fun SystemBackHandler(@Suppress("UNUSED_PARAMETER") onBack: () -> Unit) = Unit

/** The system photo picker, which runs outside the app and needs no permission. */
@Composable
internal fun rememberImagePicker(onPicked: (Uri) -> Unit): () -> Unit {
    val current = rememberUpdatedState(onPicked)
    val delegate = remember { PhotoPickerDelegate { current.value(it) } }
    return {
        val configuration = PHPickerConfiguration().apply {
            filter = PHPickerFilter.imagesFilter
            selectionLimit = 1
        }
        present(PHPickerViewController(configuration).apply { this.delegate = delegate })
    }
}

private class PhotoPickerDelegate(private val onPicked: (Uri) -> Unit) :
    NSObject(), PHPickerViewControllerDelegateProtocol {

    override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
        picker.dismissViewControllerAnimated(true, null)
        val provider = (didFinishPicking.firstOrNull() as? PHPickerResult)?.itemProvider ?: return
        load(provider)
    }

    private fun load(provider: NSItemProvider) {
        provider.loadFileRepresentationForContentType(UTTypeImage, openInPlace = false) { url, _, error ->
            // The file is gone once this returns, and it runs off the main thread.
            val copy = url?.let(::importCopy)
            if (copy == null) Log.w(TAG, "the photo could not be loaded: ${error?.localizedDescription}")
            // A missing file still goes through: importing it fails, and that
            // is what tells the user.
            val uri = Uri.fromFile(copy ?: File(IosFiles.imports, "missing"))
            postToMain { onPicked(uri) }
        }
    }
}

@Composable
internal fun rememberBangniOpener(onPicked: (Uri) -> Unit): () -> Unit {
    val current = rememberUpdatedState(onPicked)
    val delegate = remember {
        DocumentPickerDelegate { url -> url?.let { current.value(Uri.fromFile(importCopy(it) ?: File(it.path!!))) } }
    }
    return {
        val types = listOfNotNull(UTType.typeWithFilenameExtension(BangniCodec.EXTENSION), UTTypeData)
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
        present(picker.apply { this.delegate = delegate })
    }
}

/**
 * Writes the file first, then asks where it goes: iOS moves a finished file,
 * where Android hands over an empty one. A cancelled pick stays silent.
 */
@Composable
internal fun rememberBangniExporter(
    write: (id: String, destination: Uri, onDone: (Boolean) -> Unit) -> Unit,
    onFinished: (Boolean) -> Unit,
): (id: String, fileName: String) -> Unit {
    val currentWrite = rememberUpdatedState(write)
    val currentFinished = rememberUpdatedState(onFinished)
    val delegate = remember {
        DocumentPickerDelegate { url ->
            exportFolder().deleteRecursively()
            if (url != null) currentFinished.value(true)
        }
    }
    return { id, fileName ->
        val folder = exportFolder().apply { deleteRecursively(); mkdirs() }
        val file = File(folder, fileName)
        currentWrite.value(id, Uri.fromFile(file)) { written ->
            if (written) {
                val urls = listOf(NSURL.fileURLWithPath(file.absolutePath))
                val picker = UIDocumentPickerViewController(forExportingURLs = urls, asCopy = true)
                present(picker.apply { this.delegate = delegate })
            } else {
                currentFinished.value(false)
            }
        }
    }
}

private fun exportFolder() = File(IosFiles.caches, "export")

private class DocumentPickerDelegate(private val onPicked: (NSURL?) -> Unit) :
    NSObject(), UIDocumentPickerDelegateProtocol {

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        onPicked(didPickDocumentsAtURLs.firstOrNull() as? NSURL)

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = onPicked(null)
}

/** Copies a picker's temporary file to where nothing else deletes it. */
private fun importCopy(url: NSURL): File? = runCatching {
    val copy = File(IosFiles.imports, UUID.randomUUID().toString())
    File(checkNotNull(url.path)).copyTo(copy)
}.onFailure { Log.w(TAG, "could not copy the picked file", it) }.getOrNull()

internal fun shareFile(
    @Suppress("UNUSED_PARAMETER") context: Context,
    uri: Uri,
    @Suppress("UNUSED_PARAMETER") mimeType: String,
    @Suppress("UNUSED_PARAMETER") title: String,
) {
    val file = uri.toFile() ?: return
    val sheet = UIActivityViewController(
        activityItems = listOf(NSURL.fileURLWithPath(file.absolutePath)),
        applicationActivities = null,
    )
    present(sheet)
}

internal fun openLink(@Suppress("UNUSED_PARAMETER") context: Context, url: String) {
    val target = NSURL.URLWithString(url) ?: return
    UIApplication.sharedApplication.openURL(target, options = emptyMap<Any?, Any>(), completionHandler = null)
}

internal fun openLicenses(@Suppress("UNUSED_PARAMETER") context: Context) =
    present(UINavigationController(rootViewController = LicensesViewController()))

/** Presents over whatever is on screen; an iPad's popover hangs from its middle. */
private fun present(controller: UIViewController) {
    var host: UIViewController = AppHost.current?.viewController ?: return
    while (true) host = host.presentedViewController?.takeUnless { it.isBeingDismissed() } ?: break
    controller.popoverPresentationController?.let { popover ->
        popover.sourceView = host.view
        popover.sourceRect = host.view.bounds.useContents {
            CGRectMake(size.width / 2, size.height / 2, 0.0, 0.0)
        }
        popover.permittedArrowDirections = 0u
    }
    host.presentViewController(controller, animated = true, completion = null)
}

/** Hides the status bar and home indicator while the canvas is on screen. */
@Composable
internal fun ImmersiveEffect() = DisposableEffect(Unit) {
    val app = AppHost.current
    app?.isImmersive = true
    onDispose { app?.isImmersive = false }
}

@Composable
internal fun ShortcutSinkEffect(sink: CanvasShortcutSink, onRemoved: () -> Unit) = DisposableEffect(sink) {
    val app = AppHost.current
    app?.shortcutSink = sink
    onDispose {
        if (app?.shortcutSink === sink) app.shortcutSink = null
        onRemoved()
    }
}

/** The keyboard shortcut as this platform writes it. */
internal fun shortcutChord(chord: String): String =
    chord.replace("Ctrl", "⌘").replace("Alt", "⌥").replace("Shift", "⇧")

internal class PopoverTimeouts {
    fun hasActiveScreenReader(): Boolean = UIAccessibilityIsVoiceOverRunning()

    /** iOS has no "time to take action" setting; Switch Control gets the wait it needs. */
    fun recommendedMillis(defaultMillis: Long): Long =
        if (UIAccessibilityIsSwitchControlRunning()) defaultMillis * SWITCH_CONTROL_FACTOR else defaultMillis

    private companion object {
        const val SWITCH_CONTROL_FACTOR = 10
    }
}

@Composable
internal fun rememberPopoverTimeouts(): PopoverTimeouts = remember { PopoverTimeouts() }

private const val TAG = "PlatformUi"
