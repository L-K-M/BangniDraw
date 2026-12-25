package ch.lkmc.bangnidraw

import android.text.format.Formatter
import platform.Foundation.NSBundle
import platform.Foundation.NSLocale

/** One locale's text, indexed by [R]. Null where only English has the entry. */
internal class StringTable(
    val strings: Array<String?>,
    val plurals: Array<Map<String, String>?>,
)

/** The language iOS chose for this app from the ones its bundle lists. */
private val language: String =
    (NSBundle.mainBundle.preferredLocalizations.firstOrNull() as? String) ?: "en"

private val chinese = language.startsWith("zh")

internal val appLocale = NSLocale(localeIdentifier = if (chinese) "zh-Hans" else "en")

/** The string catalogue Android's `Resources` reads, generated into this build. */
internal object AppStrings {
    fun get(id: Int, vararg args: Any?): String {
        val text = (if (chinese) SIMPLIFIED_CHINESE.strings[id] else null)
            ?: checkNotNull(ENGLISH.strings[id])
        return if (args.isEmpty()) text else format(text, args)
    }

    /** English has a singular; Chinese has one form. */
    fun plural(id: Int, count: Int, vararg args: Any?): String {
        val translated = if (chinese) SIMPLIFIED_CHINESE.plurals[id] else null
        val text = translated?.getValue(OTHER) ?: checkNotNull(ENGLISH.plurals[id]).let {
            (if (count == 1) it["one"] else null) ?: it.getValue(OTHER)
        }
        return if (args.isEmpty()) text else format(text, args)
    }

    /**
     * The subset of `java.util.Formatter` the catalogue uses: `%d`, `%s` and
     * `%.nf`, with optional positions, and `%%`. Anything else stays as
     * written rather than failing a screen over a label.
     */
    internal fun format(pattern: String, args: Array<out Any?>): String {
        var next = 0
        return SPECIFIER.replace(pattern) { match ->
            if (match.value == "%%") return@replace "%"
            val (position, precision, conversion) = match.destructured
            val index = if (position.isEmpty()) next++ else position.toInt() - 1
            val value = args.getOrNull(index)
            when {
                conversion == "f" && value is Number ->
                    Formatter.fixed(value.toDouble(), precision.ifEmpty { "6" }.toInt())
                index !in args.indices -> match.value
                else -> value.toString()
            }
        }
    }

    private const val OTHER = "other"
    private val SPECIFIER = Regex("""%(?:(\d+)\$)?(?:\.(\d+))?([dsf])|%%""")
}
