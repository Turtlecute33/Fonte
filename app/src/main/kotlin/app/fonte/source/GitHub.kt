package app.fonte.source

import app.fonte.data.Asset
import app.fonte.data.Store.Companion.str
import app.fonte.data.TrackedApp
import app.fonte.net.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.DateFormat
import java.util.Date

/**
 * GitHub releases API. Each request sends the stored ETag; an unchanged list answers 304 with no body. With a token,
 * a 304 does not count against the rate limit. The token goes with each check, also of public repositories, so
 * GitHub links all checks to the account (the token sheet tells the user). GitHub refuses an expired or revoked
 * token (401) also for public repositories: then the request goes again without it, and later requests send no token
 * until the user replaces it.
 * GitHub publishes a SHA-256 digest for each asset; the download is checked against it.
 * A repository can publish more pre-releases than [Sources.PAGE] between two stable releases (Brave: nightly and beta
 * builds), and a new project can have only betas with no flag. When the list holds only pre-releases and the app
 * takes none, the release that GitHub marks as latest (never a draft or a flagged pre-release) comes from one more
 * request. When a full page has no APK for the app (a repository with many products), one more request reads the
 * newest 30 releases.
 * An organization can refuse a good token by policy (403, also for its public repositories): such a repository is
 * read with no token, and the token stays in use for the others.
 * A release whose title names a pre-release channel next to the version ([Versions.isPre]) is a pre-release also
 * without the flag: Brave does not mark all of its "Nightly" releases.
 */
object GitHub : SourceApi {
    @Volatile private var blockedUntil = 0L

    /** The token (null: none) that hit the limit. A different token is not blocked (Review NETWORK-1). */
    @Volatile private var blockedFor: String? = null

    override suspend fun check(app: TrackedApp, ctx: Ctx): Check {
        val now = System.currentTimeMillis()
        var token = ctx.githubToken()
        if (now < blockedUntil && token == blockedFor) throw limitError(blockedUntil)
        var r = releases(app, ctx, token)
        // True when this repository refuses a token that GitHub accepts: its organization has a policy against it.
        var open = false
        if (r.code == 401 && token != null) {
            ctx.tokenRefused(token)
            token = null
            r = releases(app, ctx, null)
        } else if (r.code == 403 && token != null && !limited(r)) {
            // Only a full answer counts: with no token, a private repository answers 404, which would hide the cause.
            val plain = releases(app, ctx, null, etag = false)
            if (plain.code == 200) {
                r = plain
                token = null
                open = true
            }
        }
        when (r.code) {
            304 -> return Check.Same
            200 -> Unit
            else -> fail(r, token, now)
        }
        val raws = parse(r.text)
        var release = Sources.pick(raws, app, ctx.abis)
        if (release == null && !app.prerelease && raws.isNotEmpty() && raws.all { it.prerelease }) {
            val latest = releases(app, ctx, token, LATEST)
            // 404: the repository has no stable release. GitHub never marks a release with the pre-release flag as
            // latest. For this one answer the mark of the project wins over a title that names a pre-release channel:
            // some projects put "rc" in the title of each stable release.
            if (latest.code == 200) release = Sources.pick(listOf(raw(JSONObject(latest.text)).copy(prerelease = false)), app, ctx.abis)
            else if (latest.code != 404) fail(latest, token, now)
        }
        // A repository with many products can fill the page with releases that have no APK for this app.
        if (release == null && raws.size >= Sources.PAGE) {
            val more = releases(app, ctx, token, MORE)
            if (more.code == 200) release = Sources.pick(parse(more.text), app, ctx.abis) else fail(more, token, now)
        }
        // The API URL of a file needs the token, which this repository refuses: the download uses the browser URL.
        if (open) release = release?.let { it.copy(assets = it.assets.map { a -> a.copy(api = null) }) }
        // The ETag is the one of the list: while the list does not change, the release from the other requests holds too.
        return Check.Found(release, r.header("ETag"))
    }

    private fun limited(r: Http.Response) = r.header("x-ratelimit-remaining") == "0" || r.header("retry-after") != null

    private fun fail(r: Http.Response, token: String?, now: Long): Nothing = when (r.code) {
        // GitHub answers 404, not 403, for a private repository that the request may not read.
        404 -> throw IOException(
            if (token == null) "Not found on GitHub. A private repository needs a token in Settings."
            else "Not found on GitHub. For a private repository, the token needs read access to Contents.",
        )
        403, 429 -> if (limited(r)) {
            blockedFor = token
            // retry-after first: a secondary limit is short. Max. 1 h, the device clock can be wrong (Review NETWORK-2).
            blockedUntil = (r.header("retry-after")?.toLongOrNull()?.let { now + it * 1000 }
                ?: r.header("x-ratelimit-reset")?.toLongOrNull()?.times(1000) ?: (now + 900_000)).coerceAtMost(now + 3_600_000)
            throw limitError(blockedUntil)
        } else {
            Sources.fail(r, "GitHub")
        }
        else -> Sources.fail(r, "GitHub")
    }

    private const val FIRST = "releases?per_page=${Sources.PAGE}"
    private const val LATEST = "releases/latest"
    /** 30, not more: the answer for a repository with many files in each release must stay below [Http.MAX_BODY]. */
    private const val MORE = "releases?per_page=30"

    /**
     * [FIRST]: the newest [Sources.PAGE] releases, with the stored ETag when [etag]. [LATEST]: only the release that
     * GitHub marks as latest. [MORE]: a longer list.
     */
    private suspend fun releases(app: TrackedApp, ctx: Ctx, token: String?, path: String = FIRST, etag: Boolean = true): Http.Response {
        val headers = buildMap {
            // No X-GitHub-Api-Version: GitHub answers 410 to a version that it retired, and an old Fonte could then
            // not update itself. With no header GitHub uses its oldest supported version.
            put("Accept", "application/vnd.github+json")
            token?.let { put(Http.AUTHORIZATION, "Bearer $it") }
            if (path == FIRST && etag) Sources.etagFor(app)?.let { put("If-None-Match", it) }
        }
        return ctx.http.get("https://api.github.com/repos/${app.source.path}/$path", headers)
    }

    fun parse(json: String): List<Raw> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { arr.getJSONObject(it) }.filter { !it.optBoolean("draft") }.map(::raw)
    }

    private fun raw(o: JSONObject): Raw {
        val assets = o.optJSONArray("assets") ?: JSONArray()
        return Raw(
            tag = o.getString("tag_name"),
            prerelease = o.optBoolean("prerelease") || Versions.isPre(o.getString("tag_name"), o.optString("name")),
            date = Sources.date(o.optString("published_at")),
            notes = o.str("body").orEmpty(),
            page = o.optString("html_url").ifEmpty { null },
            assets = (0 until assets.length()).map { assets.getJSONObject(it) }.map { a ->
                Asset(
                    name = a.getString("name"),
                    url = a.getString("browser_download_url"),
                    size = a.optLong("size"),
                    sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                    api = a.optString("url").ifEmpty { null },
                )
            },
        )
    }

    private fun limitError(until: Long) = IOException(
        "GitHub limit reached until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))}. A token in Settings raises it.",
    )
}
