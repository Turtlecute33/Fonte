package app.fonte.transfer

import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.Store.Companion.list
import app.fonte.data.Store.Companion.str
import app.fonte.data.TrackedApp
import app.fonte.source.Links
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Reads app lists exported by Obtainium (any version) or by Fonte, and writes Fonte's own export. */
object Transfer {
    data class Entry(
        val url: String,
        /** Set for Fonte exports; Obtainium entries are resolved from [url] and [hint]. */
        val source: Source? = null,
        val hint: SourceKind? = null,
        val packageName: String? = null,
        val name: String? = null,
        val prerelease: Boolean = false,
        val filter: String = "",
        val autoUpdate: Boolean = true,
        val cert: String? = null,
        /** An Obtainium source that Fonte does not read (APKMirror, HTML pages, …). */
        val unsupported: Boolean = false,
    )

    private const val FORMAT = "fonte"
    private val CERT = Regex("^[0-9a-f]{64}(,[0-9a-f]{64})*$")

    /** A pin in the stored form (SHA-256 digests, comma-separated), or null. */
    fun cert(text: String?): String? = text?.trim()?.lowercase()?.takeIf(CERT::matches)

    /** Throws [org.json.JSONException] when [text] is no app list, also when it overflows the stack or fills the heap. */
    fun parse(text: String): List<Entry> = try {
        when (val root = JSONTokener(text).nextValue()) {
            is JSONArray -> obtainium(root)
            is JSONObject -> when {
                root.has(FORMAT) -> fonte(root)
                root.has("apps") -> obtainium(root.getJSONArray("apps"))
                else -> throw org.json.JSONException("No apps in this file")
            }
            else -> throw org.json.JSONException("No apps in this file")
        }
    } catch (_: VirtualMachineError) {
        // Platform org.json has no depth limit, and it needs many times the size of the text in memory.
        throw org.json.JSONException("Nested too deep or too large")
    }

    private fun obtainium(apps: JSONArray): List<Entry> = (0 until apps.length()).mapNotNull { apps.optJSONObject(it) }.mapNotNull { o ->
        val url = o.optString("url").ifEmpty { return@mapNotNull null }
        // Older exports keep the settings as a JSON string, newer ones as an object.
        val raw = o.opt("additionalSettings")
        val settings = raw as? JSONObject ?: (raw as? String)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val regex = settings.str("apkFilterRegEx").orEmpty().trim()
        val override = o.optString("overrideSource").takeIf { it.isNotEmpty() && it != "null" }
        val hint = when (override) {
            "GitHub" -> SourceKind.GitHub
            "GitLab" -> SourceKind.GitLab
            "Codeberg" -> SourceKind.Forgejo
            "FDroid" -> SourceKind.FDroid
            "IzzyOnDroid" -> SourceKind.Izzy
            else -> null
        }
        // The signing certificates that the user allows in Obtainium. One becomes the pin. Several mean "one of
        // these" there, but all certificates of a pin must sign here: they give no pin.
        val allowed = settings.str("allowedSigningCertHashes").orEmpty().split(' ', ',', ';', '\n').map { it.replace(":", "").trim() }.filter { it.isNotEmpty() }
        // Obtainium gives an app that it never installed a temporary ID, which is no package name. Fonte keeps a
        // pin only with a package name ([app.fonte.Library]), so such an entry has no pin.
        val pkg = o.optString("id").takeIf(Links::isPackageName)
        val pin = allowed.singleOrNull()?.let(::cert)?.takeIf { ',' !in it && pkg != null }
        Entry(
            url = url,
            hint = hint,
            unsupported = override != null && hint == null,
            packageName = pkg,
            name = o.str("name")?.ifBlank { null },
            prerelease = settings.optBoolean("includePrereleases"),
            filter = if (regex.isNotEmpty() && settings.optBoolean("invertAPKFilter")) "!$regex" else regex,
            // An app that Obtainium only tracks, has disabled, or leaves out of background updates does not update
            // itself here either (review T-M3). The same holds when Fonte cannot keep a rule of the user: a filter on
            // release titles or notes (it selects one product or channel of a repository; Fonte has no such filter),
            // or allowed certificates that give no pin.
            autoUpdate = !settings.optBoolean("trackOnly") && !settings.optBoolean("exemptFromBackgroundUpdates") && !o.optBoolean("disabled") &&
                settings.str("filterReleaseTitlesByRegEx").isNullOrBlank() && settings.str("filterReleaseNotesByRegEx").isNullOrBlank() &&
                (allowed.isEmpty() || pin != null),
            cert = pin,
        )
    }

    private fun fonte(root: JSONObject): List<Entry> = root.list("apps") {
        val stated = runCatching { Source(SourceKind.valueOf(getString("kind")), getString("host"), getString("path"), str("key")) }.getOrNull()
        // The checks of a pasted link: a file cannot name a host or path that a link could not.
        val source = stated?.let { s -> (Links.parse(s.webUrl, s.kind) as? Links.Parsed.Known)?.source?.takeIf { it == s } }
        Entry(
            url = source?.webUrl ?: optString("url"),
            source = source,
            packageName = str("package")?.takeIf(Links::isPackageName),
            name = str("name"),
            prerelease = optBoolean("prerelease"),
            filter = optString("filter"),
            autoUpdate = optBoolean("autoUpdate", true),
            cert = cert(str("cert")),
        )
    }

    /** The list, settings, pinned certificates and repo keys; no token, no release data. */
    fun export(apps: List<TrackedApp>): String = JSONObject()
        .put(FORMAT, 1)
        .put(
            "apps",
            JSONArray(
                apps.map {
                    JSONObject().put("kind", it.source.kind.name).put("host", it.source.host).put("path", it.source.path)
                        .put("key", it.source.key).put("url", it.source.webUrl).put("package", it.packageName).put("name", it.name)
                        .put("prerelease", it.prerelease).put("filter", it.apkFilter).put("autoUpdate", it.autoUpdate).put("cert", it.cert)
                },
            ),
        )
        .toString(2)
}
