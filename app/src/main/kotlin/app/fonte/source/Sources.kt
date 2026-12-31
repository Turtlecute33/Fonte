package app.fonte.source

import app.fonte.data.Asset
import app.fonte.data.Release
import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.TrackedApp
import app.fonte.install.RepoIndex
import app.fonte.net.Http
import app.fonte.net.HttpGet
import org.json.JSONException
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.time.OffsetDateTime

/**
 * What a source needs: the HTTP client, the GitHub token (read off the main thread), the device's ABIs, and the
 * signed F-Droid repo indexes. [tokenRefused] gets the token that GitHub refused.
 */
class Ctx(
    http: Lazy<HttpGet>,
    val githubToken: () -> String?,
    val abis: List<String>,
    val index: RepoIndex,
    val tokenRefused: (String) -> Unit = {},
) {
    val http: HttpGet by http
}

sealed interface Check {
    /** The source answered "not modified" to the stored ETag: [TrackedApp.latest] still holds. */
    data object Same : Check

    /** [release] is null when no recent release has an APK for this device. */
    data class Found(val release: Release?, val etag: String?) : Check
}

interface SourceApi {
    suspend fun check(app: TrackedApp, ctx: Ctx): Check
}

/** A release as a code host lists it, before the APK choice. */
data class Raw(
    val tag: String,
    val prerelease: Boolean,
    val date: Long?,
    val notes: String?,
    val page: String?,
    val assets: List<Asset>,
)

object Sources {
    /** Releases per request: one request covers repositories that publish other files between APK releases. */
    const val PAGE = 10
    private const val MAX_TAG = 200

    fun api(kind: SourceKind): SourceApi = when (kind) {
        SourceKind.GitHub -> GitHub
        SourceKind.GitLab -> GitLab
        SourceKind.Forgejo -> Forgejo
        SourceKind.FDroid, SourceKind.Izzy -> FDroid
        SourceKind.Repo -> Repo
    }

    /**
     * Checks [app] at its source. Platform org.json has no depth limit and needs many times the size of the answer in
     * memory: a deeply nested answer from a self-hosted server overflows the stack, and a wide one fills the heap.
     * Both errors become a parser error, so that the callers show it on the entry and the process stays.
     * A very long tag is refused: Fonte stores it, and the layout of its text would stop the app at each start.
     */
    suspend fun check(app: TrackedApp, ctx: Ctx): Check = try {
        api(app.source.kind).check(app, ctx).also {
            if (it is Check.Found && it.release != null && it.release.tag.length > MAX_TAG) throw IOException("The version name of the release is too long")
        }
    } catch (_: VirtualMachineError) {
        throw JSONException("Nested too deep or too large")
    }

    /**
     * The release in [raws] (newest first) that the app's settings allow and that has an APK for this device: the
     * newest one, but an older stable release with a higher version wins over a stable one. A fix of an older branch
     * that comes after a newer release must not hide that release (review T-H2). Only a tag of the same shape can win
     * so: an old tag with a typing error ("2.28" for "2.2.8") or from an older numbering scheme ("81") would else hide
     * each newer release while it is in the list. A pre-release never wins by its version: a nightly tag with a date
     * is higher than any semantic version.
     */
    fun pick(raws: List<Raw>, app: TrackedApp, abis: List<String>): Release? {
        var best: Raw? = null
        var bestApks = emptyList<Asset>()
        for (r in raws) {
            if (r.prerelease && !app.prerelease) continue
            val apks = Apks.rank(r.assets, app.apkFilter, abis)
            if (apks.isEmpty()) continue
            val b = best
            if (b == null || !r.prerelease && !b.prerelease && Versions.sameShape(r.tag, b.tag) && Versions.higher(Versions.fromTag(r.tag), Versions.fromTag(b.tag))) {
                best = r
                bestApks = apks
            }
        }
        val r = best ?: return null
        return Release(tag = r.tag, version = Versions.fromTag(r.tag), date = r.date, notes = Notes.plain(r.notes), page = r.page?.takeIf { sameHost(it, app.source.host) }, assets = bestApks)
    }

    /** A server must not point the "source page" icon at another site: the page stays only on the host of the source. */
    private fun sameHost(page: String, host: String) = runCatching { URI(page).host.equals(host, ignoreCase = true) }.getOrDefault(false)

    /**
     * The source behind a link. A link to an unknown host is probed for a Forgejo/Gitea API, then a GitLab API. A
     * repo link with no app ([Links.Parsed.Choose]) is for the caller: it must choose the app first.
     */
    suspend fun resolve(text: String, ctx: Ctx, hint: SourceKind? = null): Source {
        val parsed = when (val p = Links.parse(text, hint)) {
            is Links.Parsed.Known -> return p.source
            is Links.Parsed.Probe -> p
            is Links.Parsed.Choose -> throw IOException("Choose an app of this repo")
            null -> throw IOException("Not a GitHub, GitLab, Codeberg, Forgejo, F-Droid, IzzyOnDroid or F-Droid repo link")
        }
        var failure: IOException? = null
        suspend fun probe(url: String, field: String): Boolean = try {
            val r = ctx.http.get(url, mapOf("Accept" to "application/json"), maxBytes = 1 shl 20)
            r.code == 200 && r.text.contains("\"$field\"")
        } catch (e: IOException) {
            failure = failure ?: e
            false
        }
        Links.repo(SourceKind.Forgejo, parsed.host, parsed.segments)?.source?.let {
            if (probe("https://${it.host}/api/v1/repos/${it.path}", "full_name")) return it
        }
        Links.gitlab(parsed.host, parsed.segments)?.source?.let {
            if (probe("https://${it.host}/api/v4/projects/${encode(it.path)}", "path_with_namespace")) return it
        }
        throw failure ?: IOException("${parsed.host} runs no GitLab, Forgejo or Gitea that Fonte can read. For an F-Droid repo, use its link with the fingerprint.")
    }

    /** The stored ETag, sent back as If-None-Match. A source can give each phone its own ETag and so link its checks. */
    fun etagFor(app: TrackedApp): String? = app.etag?.takeIf { app.latest != null }

    fun date(iso: String?): Long? = if (iso.isNullOrEmpty()) null else runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()

    fun encode(path: String): String = URLEncoder.encode(path, Charsets.UTF_8)

    fun fail(r: Http.Response, source: String): Nothing = throw IOException(
        when (r.code) {
            404 -> "Not found on $source"
            401 -> "$source needs a sign-in, which Fonte does not support"
            403 -> "$source refused the request (HTTP 403)"
            // No time: gitlab.com says one hour, and works again after some minutes.
            429 -> "$source limits the requests from your network. Try again later."
            in 500..599 -> "$source is unavailable (HTTP ${r.code})"
            else -> "$source answered HTTP ${r.code}"
        },
    )
}
