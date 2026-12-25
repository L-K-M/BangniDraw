package ch.lkmc.bangnidraw.ui.platform

import ch.lkmc.bangnidraw.ui.canvas.ContractTestSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shared screens call `ui/platform`, which the iOS app replaces. iOS only
 * builds on a Mac, so a signature changed on one side alone fails here first.
 */
class PlatformSeamContractTest {

    @Test
    fun `both platforms offer the same functions`() {
        val android = signatures(ANDROID)
        val ios = signatures(IOS)

        assertTrue(android.size > 10, "found only ${android.keys}")
        assertEquals(android, ios)
    }

    /** Name to the function's parameter names and types, without defaults or annotations. */
    private fun signatures(path: String): Map<String, String> {
        val source = ContractTestSources.readCompact(path)
            .replace(Regex("""@Suppress\([^)]*\)"""), "")
        return Regex("""(?<!private)internalfun([A-Za-z]+)\(""").findAll(source).associate { match ->
            val open = match.range.last
            var depth = 0
            val close = (open until source.length).first { index ->
                when (source[index]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                depth == 0
            }
            match.groupValues[1] to source.substring(open + 1, close).removeSuffix(",")
        }
    }

    private companion object {
        const val ANDROID = "app/src/main/java/ch/lkmc/bangnidraw/ui/platform/PlatformUi.kt"
        const val IOS = "ios/src/iosMain/kotlin/ch/lkmc/bangnidraw/ui/platform/PlatformUi.ios.kt"
    }
}
