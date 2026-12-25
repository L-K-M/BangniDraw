package ch.lkmc.bangnidraw.ui.canvas

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class TracingReferenceContractTest {

    @Test
    fun `tracing import uses Photo Picker without a manifest permission`() {
        val root = repositoryRoot()
        val screen = File(root, CANVAS_SCREEN_PATH).readText()
        val platform = File(root, PLATFORM_UI_PATH).readText()
        val manifest = File(root, MANIFEST_PATH).readText()

        assertTrue("rememberImagePicker" in screen)
        assertTrue("ActivityResultContracts.PickVisualMedia()" in platform)
        for (source in listOf(screen, platform)) {
            assertFalse(
                "RequestPermission" in source || "RequestMultiplePermissions" in source,
            )
        }
        assertFalse(
            "<uses-permission" in manifest,
            "media access must stay permission-free",
        )
    }

    @Test
    fun `tracing import and panel guard transient state`() {
        val root = repositoryRoot()
        val viewModel = File(root, VIEW_MODEL_PATH).readText()
        val panel = File(root, REFERENCE_PANEL_PATH).readText()
        val removeReference = viewModel
            .substringAfter("internal fun removeTracingReference()")
            .substringBefore("private fun applyTracingReference")

        assertTrue(
            Regex("ready\\s+!is\\s+UiState\\.Ready").containsMatchIn(viewModel),
        )
        assertTrue(
            Regex("modifier\\s*=\\s*Modifier\\s*\\.\\s*weight\\(\\s*1f\\s*\\)")
                .findAll(panel).count() ==
                REFERENCE_ACTION_COUNT,
        )
        assertTrue("dismissPanel()" in removeReference)
    }

    @Test
    fun `tracing controls scroll below a stable header`() {
        val panel = File(repositoryRoot(), REFERENCE_PANEL_PATH).readText()
        val headerIndex = requiredIndex(panel, HEADER_PATTERN)
        val scrollIndex = requiredIndex(panel, SCROLL_PATTERN)
        val doneIndex = requiredIndex(panel, DONE_PATTERN)

        assertTrue(headerIndex < scrollIndex, "header must stay outside the scroll container")
        assertTrue(scrollIndex < doneIndex, "Done must follow the scroll container")
        assertTrue(PINNED_DONE_ROW_PATTERN.containsMatchIn(panel))
        assertTrue(SCROLL_WEIGHT_PATTERN.containsMatchIn(panel))
        assertTrue(FILL_HEIGHT_PATTERN.containsMatchIn(panel))
    }

    private fun requiredIndex(source: String, pattern: Regex): Int {
        val match = pattern.find(source) ?: fail("missing source pattern: $pattern")
        return match.range.first
    }

    @Test
    fun `failed reference decode preserves the committed asset`() {
        val viewModel = File(repositoryRoot(), VIEW_MODEL_PATH).readText()
        val streamReference = viewModel
            .substringAfter("private suspend fun streamTracingReference(")
            .substringBefore("private companion object")

        assertFalse("applyTracingReference(null)" in streamReference)
        assertFalse("dismissPanel()" in streamReference)
        assertTrue("showReferenceNotice(R.string.err_reference_unreadable)" in streamReference)
    }

    private fun repositoryRoot(): File {
        val workingDirectory = File(
            requireNotNull(System.getProperty(USER_DIRECTORY_PROPERTY)),
        ).canonicalFile

        return generateSequence(workingDirectory) { it.parentFile }
            .firstOrNull { File(it, ROOT_MARKER).isFile && File(it, APP_DIRECTORY).isDirectory }
            ?: fail("cannot locate repository root from $workingDirectory")
    }

    private companion object {
        const val USER_DIRECTORY_PROPERTY = "user.dir"
        const val ROOT_MARKER = "settings.gradle.kts"
        const val APP_DIRECTORY = "app/src/main"
        const val PLATFORM_UI_PATH =
            "app/src/main/java/ch/lkmc/bangnidraw/ui/platform/PlatformUi.kt"
        const val CANVAS_SCREEN_PATH =
            "app/src/main/java/ch/lkmc/bangnidraw/ui/canvas/CanvasScreen.kt"
        const val VIEW_MODEL_PATH =
            "app/src/main/java/ch/lkmc/bangnidraw/ui/canvas/CanvasViewModel.kt"
        const val REFERENCE_PANEL_PATH =
            "app/src/main/java/ch/lkmc/bangnidraw/ui/canvas/TracingReferencePanel.kt"
        const val MANIFEST_PATH = "app/src/main/AndroidManifest.xml"
        // Three action buttons, plus the title Text's weight that appeared
        // when the (i) button joined its row.
        const val REFERENCE_ACTION_COUNT = 4
        val HEADER_PATTERN = Regex("""R\.string\.reference_image""")
        val SCROLL_PATTERN = Regex(
            """\.verticalScroll\s*\(\s*rememberScrollState\s*\(\s*\)\s*\)""",
        )
        val DONE_PATTERN = Regex("""R\.string\.reference_done""")
        val PINNED_DONE_ROW_PATTERN = Regex(
            """(?m)^ {8}Row\(\s*\n {12}horizontalArrangement\s*=\s*Arrangement\.End""",
        )
        val SCROLL_WEIGHT_PATTERN = Regex(
            """\.weight\s*\(\s*1f\s*\)\s*\.verticalScroll""",
        )
        val FILL_HEIGHT_PATTERN = Regex("""\.fillMaxHeight\s*\(\s*\)\s*\.padding""")
    }
}
