package app.fonte.source

import app.fonte.data.Asset
import app.fonte.data.Store.Companion.str
import app.fonte.data.TrackedApp
import org.json.JSONArray

/**
 * Forgejo and Gitea releases API (Codeberg and self-hosted). The server sends the download URL of each asset; it can
 * be on another https host, and the download goes to that host (README Privacy).
 * With pre-releases off, the request asks for no pre-releases, so that many of them cannot push the stable release
 * out of the list. A release whose title names a pre-release channel next to the version is a pre-release also
 * without the flag, as on GitHub. Some projects publish only such releases: when nothing else is left, the flag alone decides.
 */
object Forgejo : SourceApi {
    override suspend fun check(app: TrackedApp, ctx: Ctx): Check {
        val s = app.source
        val headers = buildMap {
            put("Accept", "application/json")
            Sources.etagFor(app)?.let { put("If-None-Match", it) }
        }
        val r = ctx.http.get("https://${s.host}/api/v1/repos/${s.path}/releases?limit=${Sources.PAGE}" + if (app.prerelease) "" else "&pre-release=false", headers)
        when (r.code) {
            304 -> return Check.Same
            200 -> Unit
            else -> Sources.fail(r, s.label)
        }
        val release = Sources.pick(parse(r.text), app, ctx.abis) ?: Sources.pick(parse(r.text, titles = false), app, ctx.abis)
        return Check.Found(release, r.header("ETag"))
    }

    /** [titles]: a title that names a pre-release channel makes a pre-release. */
    fun parse(json: String, titles: Boolean = true): List<Raw> {
        val arr = JSONArray(json)
        return (0 until arr.length()).map { arr.getJSONObject(it) }.filter { !it.optBoolean("draft") }.map { o ->
            val assets = o.optJSONArray("assets") ?: JSONArray()
            Raw(
                tag = o.getString("tag_name"),
                prerelease = o.optBoolean("prerelease") || titles && Versions.isPre(o.getString("tag_name"), o.optString("name")),
                date = Sources.date(o.optString("published_at")),
                notes = o.str("body").orEmpty(),
                page = o.optString("html_url").ifEmpty { null },
                assets = (0 until assets.length()).map { assets.getJSONObject(it) }.map { a ->
                    Asset(a.getString("name"), a.getString("browser_download_url"), a.optLong("size"))
                },
            )
        }
    }
}
