package ch.lkmc.bangnidraw.ui.platform

// Every system service the shared screens reach that is not a Compose call:
// pickers, the share sheet, links, immersive mode, hardware shortcuts and the
// screen reader's timeouts. The screens themselves are compiled by the iOS app
// too (ios/build.gradle.kts), which replaces this one package with its own
// `ui/platform`. A new Android service call in a shared screen belongs here,
// with its twin there — the signatures must stay identical.

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import ch.lkmc.bangnidraw.CanvasShortcutSink
import ch.lkmc.bangnidraw.LicensesActivity
import ch.lkmc.bangnidraw.MainActivity
import ch.lkmc.bangnidraw.data.BangniProjectFiles

/** Runs [onBack] for the system back gesture while this is composed. */
@Composable
internal fun SystemBackHandler(onBack: () -> Unit) = BackHandler(onBack = onBack)

/** The permission-free photo picker; the result launches it. */
@Composable
internal fun rememberImagePicker(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let(onPicked) }

    return {
        launcher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }
}

/** The system's open-document picker for `.bangni` files. */
@Composable
internal fun rememberBangniOpener(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(onPicked) }

    return { launcher.launch(BangniProjectFiles.OPEN_MIME_TYPES) }
}

/**
 * Saves one painting where the user chooses. [write] fills the destination
 * and reports whether it did; [onFinished] is not called for a cancelled pick.
 *
 * The result is called with the painting's id and the suggested file name.
 */
@Composable
internal fun rememberBangniExporter(
    write: (id: String, destination: Uri, onDone: (Boolean) -> Unit) -> Unit,
    onFinished: (Boolean) -> Unit,
): (id: String, fileName: String) -> Unit {
    // Saveable, not remembered: the create-document picker is another
    // activity, and a rotation or a process death behind it would otherwise
    // lose which painting it was opened for — the result then arrives with
    // nothing to export and the export silently does nothing.
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(
        // The system's own create-document picker: no permission, and the
        // user picks where the file lands (the app has none by ADR 0004).
        contract = ActivityResultContracts.CreateDocument(BangniProjectFiles.MIME_TYPE),
    ) { uri ->
        val id = pendingExport
        pendingExport = null
        if (uri == null || id == null) return@rememberLauncherForActivityResult

        write(id, uri, onFinished)
    }

    return { id, fileName ->
        pendingExport = id
        launcher.launch(fileName)
    }
}

/** Offers a staged file to other apps; [title] heads the chooser. */
internal fun shareFile(context: Context, uri: Uri, mimeType: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, title))
}

internal fun openLink(context: Context, url: String) {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}

internal fun openLicenses(context: Context) {
    context.startActivity(Intent(context, LicensesActivity::class.java))
}

/** Hides the system bars while the canvas is on screen. */
@Composable
internal fun ImmersiveEffect() {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        val window = activity?.window
        if (window == null) return@DisposableEffect onDispose {}

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previousBehavior = controller.systemBarsBehavior
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.systemBarsBehavior = previousBehavior
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Routes hardware-keyboard shortcuts to [sink]; [onRemoved] runs after it leaves. */
@Composable
internal fun ShortcutSinkEffect(sink: CanvasShortcutSink, onRemoved: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() as? MainActivity }
    DisposableEffect(activity, sink) {
        activity?.installShortcutSink(sink)
        onDispose {
            activity?.uninstallShortcutSink(sink)
            onRemoved()
        }
    }
}

/** The keyboard shortcut as this platform writes it. */
internal fun shortcutChord(chord: String): String = chord

/** What a self-dismissing popover must ask before it takes itself away. */
internal class PopoverTimeouts(private val manager: AccessibilityManager?) {

    /** Read fresh on every call, so a mid-session change is honored. */
    fun hasActiveScreenReader(): Boolean = manager?.hasActiveScreenReader() == true

    /**
     * Switch Access (FEEDBACK_GENERIC) is missed by [hasActiveScreenReader]
     * but is far slower than a fixed window; the platform's per-user "time to
     * take action" scales the wait for exactly that audience.
     */
    fun recommendedMillis(defaultMillis: Long): Long =
        manager?.getRecommendedTimeoutMillis(
            defaultMillis.toInt(),
            AccessibilityManager.FLAG_CONTENT_CONTROLS,
        )?.toLong() ?: defaultMillis

    /**
     * Whether a screen reader is driving this session: touch exploration
     * (TalkBack's classic mode) or any enabled service that speaks. Deliberately
     * NOT every accessibility service — a password manager or screen dimmer
     * (FEEDBACK_GENERIC) must not freeze the popover's auto-dismiss. Slower
     * non-spoken navigation (Switch Access) is not exempted.
     */
    private fun AccessibilityManager.hasActiveScreenReader(): Boolean =
        isTouchExplorationEnabled ||
            getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_SPOKEN,
            ).isNotEmpty()
}

@Composable
internal fun rememberPopoverTimeouts(): PopoverTimeouts {
    val context = LocalContext.current
    return remember(context) {
        PopoverTimeouts(context.getSystemService(AccessibilityManager::class.java))
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
