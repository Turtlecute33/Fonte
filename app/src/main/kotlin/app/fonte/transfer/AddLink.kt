package app.fonte.transfer

import app.fonte.source.Links
import java.net.URLDecoder

/**
 * Reads an "add" link, which a developer puts behind a button on a web page (docs/add-link.md):
 * - Fonte: `fonte://add/<link>`, and the web page [PAGE] that opens it (`…/add/#<link>`).
 * - Obtainium: `obtainium://add/<link>`, `obtainium://app/<json>`, `obtainium://apps/<json>`, the `?url=` form of
 *   each, and its redirect page (`…/redirect?r=<link>`).
 *
 * A link only fills the add sheet. Any web page can send one, so nothing here is trusted: the user sees the link and
 * the options, and taps Add. The name and the certificates of an Obtainium link are not read. The sheet tells the
 * user that the link comes from outside, shows the source that Fonte reads from it, and holds Add for a moment.
 */
object AddLink {
    /** The fields of the add sheet. [problem] is a text to show with them. */
    data class Request(val link: String, val prerelease: Boolean = false, val filter: String = "", val problem: String? = null)

    /** The web page that opens `fonte://add/…`: a README on GitHub cannot link to a scheme that is not https. */
    const val PAGE = "https://fonte.turtlecute.org/add/"

    /** Fonte reads no more than this of an intent or of the clipboard. */
    const val MAX_TEXT = 16384
    private const val MAX_LINK = 2048

    private const val FORM = """(fonte|obtainium)://(add|apps?)(/|\?url=)"""
    /** In a text: to the next space. [WHOLE]: the text is the link (JSON that is not encoded can have spaces). */
    private val DEEP = Regex("\\b$FORM(\\S*)", RegexOption.IGNORE_CASE)
    private val WHOLE = Regex("^$FORM(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val WRAPPERS = listOf(
        Regex("^" + Regex.escape(PAGE.trimEnd('/')) + """/?(?:index\.html)?#(.*)$""", RegexOption.IGNORE_CASE) to "fonte://add/",
        Regex("""^https://apps\.obtainium\.imranr\.dev/redirect(?:\.html)?/?\?r=(.+)$""", RegexOption.IGNORE_CASE) to "",
    )
    private val UNREADABLE = Request("", problem = "Fonte cannot read this link.")
    private val HIDDEN = Request("", problem = "This link has hidden characters. Fonte does not read it.")

    /** No link: the add sheet that the user opens. */
    val NONE = Request("")

    /**
     * [text] is an "add" link, or a text with a link in it (a shared page title and link, the clipboard). A link or
     * a filter with characters that do not show (controls, direction marks, spaces of no width) gives no request:
     * the user must see what Fonte reads.
     */
    fun read(text: String): Request = parse(text).let { if (hidden(it.link) || hidden(it.filter)) HIDDEN else it }

    private fun hidden(text: String): Boolean = text.codePoints().anyMatch { c ->
        when (Character.getType(c).toByte()) {
            Character.CONTROL -> c != '\n'.code && c != '\r'.code && c != '\t'.code
            Character.SPACE_SEPARATOR -> c != ' '.code
            Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
            else -> false
        }
    }

    private fun parse(text: String): Request {
        val t = text.take(MAX_TEXT).trim()
        deep(t)?.let { return it }
        val url = Links.firstUrl(t)
        for ((page, scheme) in WRAPPERS) {
            // The page link holds the "add" link as it is, or percent-encoded.
            val inner = scheme + (page.find(url.orEmpty())?.groupValues?.get(1) ?: continue)
            return deep(inner) ?: runCatching { deep(decode(inner)) }.getOrNull() ?: UNREADABLE
        }
        return Request((url ?: t).take(MAX_LINK))
    }

    /** Null when [text] has no "add" link. */
    private fun deep(text: String): Request? {
        val token = DEEP.find(text) ?: return null
        return request(token) ?: WHOLE.find(text)?.let(::request) ?: UNREADABLE
    }

    private fun request(m: MatchResult): Request? = runCatching {
        val (scheme, action, form, data) = m.destructured
        val query = form != "/"
        when {
            // "?url=<link>&<options>" becomes "<link>?<options>": one reader for the two forms.
            action.equals("add", ignoreCase = true) -> add(if (query) data.replaceFirst('&', '?') else data)
            scheme.equals("obtainium", ignoreCase = true) -> obtainium(if (query) data.substringBefore('&') else data, list = action.length > 3)
            else -> null
        }
    }.getOrNull()

    /**
     * [rest] is the link, as it is or percent-encoded, and then the options of Fonte in its query: `prerelease=1` and
     * `filter=<regex>`. Other parameters stay with the link (the fingerprint of an F-Droid repo), and so does "#…".
     */
    private fun add(rest: String): Request? {
        val fragment = rest.substringAfter('#', "")
        val head = rest.substringBefore('#')
        var prerelease = false
        var filter = ""
        val kept = head.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.filter { param ->
            val value = param.substringAfter('=', "")
            when (param.substringBefore('=').lowercase()) {
                "prerelease" -> prerelease = value == "1" || value.equals("true", ignoreCase = true)
                "filter" -> filter = decode(value).trim()
                else -> return@filter true
            }
            false
        }
        val base = head.substringBefore('?').let { if ("://" in it) it else decode(it) }
        if (base.isBlank()) return null
        val link = base + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + (if (fragment.isEmpty()) "" else "#$fragment")
        // The link that Add uses, as for a shared text: the field must not show another one.
        return Request((Links.firstUrl(link) ?: link).take(MAX_LINK), prerelease, filter)
    }

    /**
     * The app configuration of Obtainium, as JSON: one app, or a list. A browser can encode it one more time than the
     * page did, so decode until it is JSON.
     */
    private fun obtainium(data: String, list: Boolean): Request? {
        var text = data
        repeat(3) {
            val apps = runCatching { Transfer.parse(if (list) text else "[$text]") }.getOrNull().orEmpty()
            apps.firstOrNull()?.let { app ->
                val problem = when {
                    app.unsupported -> "This Obtainium link is for a source that Fonte does not read."
                    apps.size > 1 -> "This link has ${apps.size} apps. Fonte adds one app for each link: this is the first one."
                    else -> null
                }
                return Request((Links.firstUrl(app.url) ?: app.url).take(MAX_LINK), app.prerelease, app.filter, problem)
            }
            text = decode(text)
        }
        return null
    }

    /** Percent-decoding only: a "+" stays (it is common in a regex, and it is no space here). */
    private fun decode(text: String): String = URLDecoder.decode(text.replace("+", "%2B"), Charsets.UTF_8)
}
