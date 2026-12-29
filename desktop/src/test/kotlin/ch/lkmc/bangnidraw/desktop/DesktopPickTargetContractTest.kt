package ch.lkmc.bangnidraw.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * An armed panel pick must not outlive the user's mind.
 *
 * `beginPickInto` points the *next* eyedropper read at a dish well or a
 * palette swatch instead of the paint colour, and borrows the tool to do it.
 * Nothing ends that arming except using it — so a user who arms a pick, thinks
 * better of it and goes back to a brush leaves it set, and their next
 * eyedropper read, minutes later and deliberate, silently lands in the well.
 * Every explicit tool choice therefore cancels it.
 *
 * Pinned against the source because `DesktopShellState` needs a GL engine and
 * a DataStore to construct, which a JVM unit test has neither of; this is the
 * same shape the other desktop contract tests use for the same reason.
 */
class DesktopPickTargetContractTest {

    @Test
    fun `every explicit tool choice cancels an armed pick`() {
        for (entry in listOf("fun selectPreset(", "fun eraserTap(", "fun selectSecondary(")) {
            assertTrue(
                "cancelPendingPick()" in body(entry),
                "$entry can leave a panel pick armed",
            )
        }
    }

    @Test
    fun `arming a pick is not cancelled by the tool it selects`() {
        // beginPickInto borrows the eyedropper, which routes through
        // selectSecondary — so an unguarded cancel there would clear the
        // arming it was just given.
        val body = body("fun selectSecondary(")

        assertTrue(
            "!= DesktopSecondaryTool.EYEDROPPER" in body.replace(Regex("\\s+"), " "),
            "selectSecondary cancels the arming that selected it",
        )
    }

    @Test
    fun `cancelling drops the borrow instead of returning it`() {
        // Returning it would move the tool, and the user just chose one.
        val body = body("private fun cancelPendingPick(")

        assertTrue("borrowing = false" in body, "the borrow survives a cancelled pick")
        assertTrue(
            "returnEyedropper()" !in body,
            "cancelling a pick moves the tool the user just chose",
        )
    }

    @Test
    fun `releasing the eyedropper key does not disarm a pick that borrowed it`() {
        // The borrow belongs to `beginPickInto`, not to the key. Alt pressed
        // and released while a pick is armed would otherwise hand the tool
        // back and leave `pendingPick` set on a brush — so the next
        // deliberate sample lands in the well, the exact failure the cancel
        // above exists to prevent. `finishPick` clears the arming first, so
        // the ordinary path still returns the tool.
        val body = body("private fun returnEyedropper(")

        assertTrue(
            "if (pendingPick != null) return" in body,
            "Alt released during an armed pick strands it on the previous tool",
        )
    }

    @Test
    fun `an arriving sample never looks up the current pick target`() {
        // A quick click releases the borrowed tool before the UI queue may
        // deliver the GL read. At that point pendingPick is already null.
        val apply = body("fun applyPick(")
        assertTrue("pendingPick" !in apply, "a late slot pick can change the paint colour")
    }

    @Test
    fun `stroke cancellation discards outstanding reads before disarming the slot`() {
        val main = File(repositoryRoot(), STATE_PATH).resolveSibling("Main.kt").readText()
        val cancel = main.substringAfter("override fun onStrokeCancel()").substringBefore("\n    }")
        assertTrue("finishPick(cancelled = true)" in cancel, "cancel follows the pen-up path")
        val finish = body("fun finishPick(")
        val invalidate = finish.indexOf("pickReads.cancel()")
        assertTrue(invalidate >= 0 && invalidate < finish.indexOf("pendingPick == null"))
    }

    private fun body(marker: String): String {
        val source = File(repositoryRoot(), STATE_PATH).readText()
        val from = source.indexOf(marker)
        if (from < 0) fail("missing source marker: $marker")

        // To the next declaration at the same indentation, which is where a
        // function body ends in this file's style.
        val end = source.indexOf("\n    fun ", from + marker.length)
            .let { if (it < 0) source.length else it }
        val privateEnd = source.indexOf("\n    private fun ", from + marker.length)
            .let { if (it < 0) source.length else it }
        return source.substring(from, minOf(end, privateEnd))
    }

    private fun repositoryRoot(): File {
        val start = File(requireNotNull(System.getProperty("user.dir"))).canonicalFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: fail("repository root not found above $start")
    }

    private companion object {
        const val STATE_PATH =
            "desktop/src/main/kotlin/ch/lkmc/bangnidraw/desktop/DesktopShellState.kt"
    }
}
