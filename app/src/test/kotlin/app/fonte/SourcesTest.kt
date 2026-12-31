package app.fonte

import app.fonte.data.Asset
import app.fonte.data.Release
import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.TrackedApp
import app.fonte.install.RepoIndex
import app.fonte.net.Http
import app.fonte.net.HttpGet
import app.fonte.source.Check
import app.fonte.source.Ctx
import app.fonte.source.FDroid
import app.fonte.source.Forgejo
import app.fonte.source.GitHub
import app.fonte.source.GitLab
import app.fonte.source.Notes
import app.fonte.source.Raw
import app.fonte.source.Repo
import app.fonte.source.Sources
import kotlinx.coroutines.test.runTest
import org.json.JSONException
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcesTest {
    private val abis = listOf("arm64-v8a", "armeabi-v7a")

    /** These tests read no F-Droid repo. */
    private val noIndex = RepoIndex(lazy { error("no index") }, File("unused"))
    private fun app(kind: SourceKind, path: String, prerelease: Boolean = false) =
        Source(kind, "host", path).let { TrackedApp(it.id, it, "x", prerelease = prerelease) }

    @Test fun githubSkipsDraftsPrereleasesAndReleasesWithoutApk() {
        val json = """[
          {"tag_name":"v3","draft":true,"prerelease":false,"assets":[{"name":"a.apk","size":1,"browser_download_url":"https://g/3.apk"}]},
          {"tag_name":"v2-beta","draft":false,"prerelease":true,"assets":[{"name":"a.apk","size":1,"browser_download_url":"https://g/2.apk"}]},
          {"tag_name":"cli-1","draft":false,"prerelease":false,"assets":[{"name":"cli.zip","size":1,"browser_download_url":"https://g/c.zip"}]},
          {"tag_name":"v1.0.1","draft":false,"prerelease":false,"published_at":"2026-10-01T10:00:00Z","body":"**Fixed** [bug](https://x)","html_url":"https://github.com/o/r/releases/v1.0.1",
           "assets":[{"name":"app-arm64-v8a.apk","size":10,"browser_download_url":"https://g/1.apk","digest":"sha256:ABCDEF","url":"https://api.github.com/repos/o/r/releases/assets/7"}]}
        ]"""
        val stable = Sources.pick(GitHub.parse(json), app(SourceKind.GitHub, "o/r"), abis)!!
        assertEquals("v1.0.1", stable.tag)
        assertEquals("1.0.1", stable.version)
        assertEquals("abcdef", stable.assets.single().sha256)
        assertEquals("https://api.github.com/repos/o/r/releases/assets/7", stable.assets.single().api)
        assertEquals("Fixed bug", stable.notes)
        assertEquals(1790848800000, stable.date)
        assertEquals("v2-beta", Sources.pick(GitHub.parse(json), app(SourceKind.GitHub, "o/r", prerelease = true), abis)!!.tag)
    }

    /** Review T-H2: a fix of an older branch that comes later does not hide the newer release. */
    @Test fun pickTakesTheHighestStableVersion() {
        fun raw(tag: String, pre: Boolean = false) = Raw(tag, pre, null, null, null, listOf(Asset("a.apk", "https://g/$tag.apk")))
        val stable = app(SourceKind.GitHub, "o/r")
        val beta = app(SourceKind.GitHub, "o/r", prerelease = true)
        assertEquals("v2.0.1", Sources.pick(listOf(raw("v1.9.5"), raw("v2.0.1"), raw("v2.0.0")), stable, abis)?.tag)
        // A pre-release never wins by its version: a date is higher than any semantic version.
        assertEquals("v2.5.0", Sources.pick(listOf(raw("v2.5.0"), raw("nightly-2026-01-01", pre = true)), beta, abis)?.tag)
        assertEquals("v2.6.0-beta1", Sources.pick(listOf(raw("v2.6.0-beta1", pre = true), raw("v2.5.0")), beta, abis)?.tag)
        // Tags with no version number keep the order of the source.
        assertEquals("stable", Sources.pick(listOf(raw("stable"), raw("v2.0.1")), stable, abis)?.tag)
    }

    /** Real lists: an old tag with a typing error or from an older numbering scheme does not win over the newest release. */
    @Test fun pickLeavesOutAnOlderTagOfAnotherShape() {
        val stable = app(SourceKind.GitHub, "o/r")
        fun pick(vararg tags: String) = Sources.pick(tags.map { Raw(it, false, null, null, null, listOf(Asset("a.apk", "https://g/$it.apk"))) }, stable, abis)?.tag
        assertEquals("2.4.3", pick("2.4.3", "2.4.0", "2.3.7", "2.2.11", "2.2.9", "2.28"))
        assertEquals("v0.46.0", pick("v0.46.0", "v0.45.0", "0.82.0", "0.43.0", "81", "80"))
        assertEquals("v1.1.2", pick("v1.1.2", "v1.1.1", "v1.10", "v1.0.7"))
        // Single build numbers: NagramXF (1450 is a typing error for 1250) and SRB2.
        assertEquals("1259", pick("1259", "1257", "1256", "1251", "1450", "1249"))
        assertEquals("v2213-patch1", pick("v2213-patch1", "v2213", "v2292"))
    }

    /** Answers with the scripted status codes in turn, and keeps the headers of each request. */
    private class Scripted(private vararg val codes: Int) : HttpGet {
        val sent = ArrayList<Map<String, String>>()

        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response {
            sent += headers
            val code = codes[sent.size - 1]
            val body = if (code == 200) """[{"tag_name":"v1","assets":[{"name":"a.apk","browser_download_url":"https://g/1.apk"}]}]""" else ""
            return Http.Response(code, url, emptyMap(), body.toByteArray())
        }
    }

    @Test fun githubGoesOnWithoutARefusedToken() = runTest {
        val http = Scripted(401, 200, 200)
        var refused = false
        val ctx = Ctx(lazyOf(http), { "t".takeIf { !refused } }, abis, noIndex, tokenRefused = { refused = it == "t" })
        val app = app(SourceKind.GitHub, "o/r")
        assertEquals("v1", (GitHub.check(app, ctx) as Check.Found).release?.tag)
        assertTrue(refused)
        assertEquals("Bearer t", http.sent[0][Http.AUTHORIZATION])
        assertNull(http.sent[1][Http.AUTHORIZATION])
        // A later check makes one request, with no token.
        GitHub.check(app, ctx)
        assertEquals(3, http.sent.size)
        assertNull(http.sent[2][Http.AUTHORIZATION])
    }

    /** The limit answers of GitHub. Each reset time is past, so that the other tests in this JVM are not blocked. */
    @Test fun githubRateLimit() = runTest {
        suspend fun error(code: Int, vararg answer: Pair<String, String>): String? {
            val http = object : HttpGet {
                override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                    Http.Response(code, url, answer.associate { (k, v) -> k to listOf(v) }, ByteArray(0))
            }
            return runCatching { GitHub.check(app(SourceKind.GitHub, "o/r"), Ctx(lazyOf(http), { null }, abis, noIndex)) }.exceptionOrNull()?.message
        }
        assertTrue(error(403, "X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1")!!.startsWith("GitHub limit reached until"))
        assertTrue(error(429, "Retry-After" to "0")!!.startsWith("GitHub limit reached until"))
        // A 403 with no limit headers is a refusal, not the limit.
        assertEquals("GitHub refused the request (HTTP 403)", error(403))
        assertEquals("GitHub limits the requests from your network. Try again later.", error(429))
    }

    /**
     * A full page of nightly pre-releases, as Brave publishes them, and a stable release at /releases/latest. Brave does
     * not flag all nightlies: the title tells.
     */
    @Test fun githubReadsTheLatestStableReleaseWhenThePageHasOnlyPreReleases() = runTest {
        val apk = """"assets":[{"name":"app-arm64-v8a.apk","size":1,"browser_download_url":"https://g/a.apk"}]"""
        val nightlies = (1..Sources.PAGE).joinToString(",", "[", "]") { """{"tag_name":"v1.$it.0","name":"Nightly v1.$it.0","prerelease":${it % 2 == 0},$apk}""" }
        val urls = ArrayList<String>()
        var latestCode = 200
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response {
                urls += url
                if (!url.endsWith("/releases/latest")) return Http.Response(200, url, emptyMap(), nightlies.toByteArray())
                return Http.Response(latestCode, url, emptyMap(), """{"tag_name":"v1.0.0","prerelease":false,$apk}""".toByteArray())
            }
        }
        val ctx = Ctx(lazyOf(http), { null }, abis, noIndex)
        assertEquals("v1.0.0", (GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) as Check.Found).release?.tag)
        assertEquals(listOf("https://api.github.com/repos/o/r/releases?per_page=10", "https://api.github.com/repos/o/r/releases/latest"), urls)
        // With pre-releases: the newest nightly, from one request.
        urls.clear()
        assertEquals("v1.1.0", (GitHub.check(app(SourceKind.GitHub, "o/r", prerelease = true), ctx) as Check.Found).release?.tag)
        assertEquals(1, urls.size)
        // No stable release at all: no release, and no error.
        latestCode = 404
        assertNull((GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) as Check.Found).release)
    }

    /** SD Maid SE: the stable releases have "rc" in the title. GitHub marks one as latest, and that mark wins. */
    @Test fun githubTakesTheReleaseMarkedLatestAlsoWithAPreReleaseTitle() = runTest {
        val apk = """"assets":[{"name":"app.apk","size":1,"browser_download_url":"https://g/a.apk"}]"""
        val page = (1..Sources.PAGE).joinToString(",", "[", "]") { """{"tag_name":"v1.$it.0-rc0","name":"v1.$it.0-rc0","prerelease":false,$apk}""" }
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) = Http.Response(
                200, url, emptyMap(),
                (if (url.endsWith("/releases/latest")) """{"tag_name":"v1.10.0-rc0","name":"v1.10.0-rc0","prerelease":false,$apk}""" else page).toByteArray(),
            )
        }
        assertEquals("v1.10.0-rc0", (GitHub.check(app(SourceKind.GitHub, "o/r"), Ctx(lazyOf(http), { null }, abis, noIndex)) as Check.Found).release?.tag)
    }

    /** Navic: its only release has "beta" in the title and no flag. GitHub marks it as latest. */
    @Test fun githubTakesTheLatestMarkAlsoInAShortList() = runTest {
        val beta = """{"tag_name":"v1.0.0-beta01","name":"v1.0.0-beta01","prerelease":false,"assets":[{"name":"app.apk","size":1,"browser_download_url":"https://g/a.apk"}]}"""
        var latestCode = 200
        var requests = 0
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response {
                requests++
                return if (url.endsWith("/releases/latest")) Http.Response(latestCode, url, emptyMap(), beta.toByteArray()) else Http.Response(200, url, emptyMap(), "[$beta]".toByteArray())
            }
        }
        val ctx = Ctx(lazyOf(http), { null }, abis, noIndex)
        assertEquals("v1.0.0-beta01", (GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) as Check.Found).release?.tag)
        assertEquals(2, requests)
        // Only flagged pre-releases: GitHub marks none as latest. No release, and no error.
        latestCode = 404
        assertNull((GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) as Check.Found).release)
    }

    /** A repository with many products: the app's APK is in no release of the first page. */
    @Test fun githubReadsMoreReleasesWhenAFullPageHasNoApk() = runTest {
        fun release(tag: String, file: String) = """{"tag_name":"$tag","assets":[{"name":"$file","size":1,"browser_download_url":"https://g/$tag"}]}"""
        val others = (1..Sources.PAGE).map { release("cli-v$it", "cli.zip") }
        val urls = ArrayList<String>()
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response {
                urls += url.substringAfterLast('/')
                val list = if (url.endsWith("per_page=30")) others + release("app-v2", "app.apk") else others
                return Http.Response(200, url, emptyMap(), list.joinToString(",", "[", "]").toByteArray())
            }
        }
        assertEquals("app-v2", (GitHub.check(app(SourceKind.GitHub, "o/r"), Ctx(lazyOf(http), { null }, abis, noIndex)) as Check.Found).release?.tag)
        assertEquals(listOf("releases?per_page=10", "releases?per_page=30"), urls)
    }

    /** An organization can refuse a good token by policy: 403, also for a public repository that needs no token. */
    @Test fun githubReadsAPublicRepositoryWithoutATokenThatItsOrganizationRefuses() = runTest {
        val body = """[{"tag_name":"v1","assets":[{"name":"a.apk","browser_download_url":"https://g/a.apk","url":"https://api.github.com/repos/o/r/releases/assets/7"}]}]"""
        var private = false
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response = when {
                Http.AUTHORIZATION in headers -> Http.Response(403, url, mapOf("x-ratelimit-remaining" to listOf("4999")), ByteArray(0))
                private -> Http.Response(404, url, emptyMap(), ByteArray(0))
                else -> Http.Response(200, url, emptyMap(), body.toByteArray())
            }
        }
        var refused = false
        val ctx = Ctx(lazyOf(http), { "t" }, abis, noIndex, tokenRefused = { refused = true })
        val release = (GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) as Check.Found).release
        assertEquals("v1", release?.tag)
        // The token stays in use for other repositories, and the download sends no token either.
        assertTrue(!refused)
        assertNull(release?.assets?.single()?.api)
        // A private repository of that organization shows the refusal, not "not found".
        private = true
        assertEquals("GitHub refused the request (HTTP 403)", runCatching { GitHub.check(app(SourceKind.GitHub, "o/r"), ctx) }.exceptionOrNull()?.message)
    }

    /** The JVM org.json has a depth limit and the platform one does not, so the fake throws the errors itself. */
    @Test fun aStackOverflowOrAFullHeapIsAParserError() = runTest {
        for (error in listOf(StackOverflowError(), OutOfMemoryError())) {
            val http = object : HttpGet {
                override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response = throw error
            }
            assertIs<JSONException>(runCatching { Sources.check(app(SourceKind.Forgejo, "o/r"), Ctx(lazyOf(http), { null }, abis, noIndex)) }.exceptionOrNull())
        }
    }

    /** Fonte stores the tag and shows it: with 500,000 characters the app hung at each start. */
    @Test fun aVeryLongTagIsRefused() = runTest {
        suspend fun check(tag: String): Any? {
            val http = object : HttpGet {
                override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int) =
                    Http.Response(200, url, emptyMap(), """[{"tag_name":"$tag","assets":[{"name":"a.apk","browser_download_url":"https://g/a.apk"}]}]""".toByteArray())
            }
            return runCatching { (Sources.check(app(SourceKind.Forgejo, "o/r"), Ctx(lazyOf(http), { null }, abis, noIndex)) as Check.Found).release?.tag }.getOrElse { it.message }
        }
        assertEquals("v1.2.3", check("v1.2.3"))
        assertEquals("The version name of the release is too long", check("v" + "1".repeat(200)))
    }

    @Test fun fdroidRepoPicksTheHighestCodeForThisDevice() {
        val sha = "e".repeat(64)
        fun v(code: Long, abis: List<String>, beta: Boolean = false) = RepoIndex.Version("1.$code", code, "/app_$code.apk", sha, 5, 7L, abis, beta, 0)
        val versions = listOf(v(14, listOf("x86_64")), v(10, listOf("arm64-v8a")), v(8, listOf("armeabi-v7a")), v(20, emptyList(), beta = true))
        val r = Repo.pick(versions, prerelease = false, abis, "https://repo.example.org/fdroid/repo", sdk = 35)!!
        assertEquals(Release("1.10", "1.10", 10, 7L, assets = listOf(Asset("app_10.apk", "https://repo.example.org/fdroid/repo/app_10.apk", 5, sha))), r)
        // A release channel only with pre-releases; no build for this device: no release.
        assertEquals(20, Repo.pick(versions, prerelease = true, abis, "https://r", sdk = 35)?.code)
        assertNull(Repo.pick(listOf(v(14, listOf("x86_64"))), prerelease = false, abis, "https://r", sdk = 35))
    }

    /** Codeberg: a beta with no pre-release flag, and a list that has only pre-releases. */
    @Test fun forgejoReadsThePreReleaseFromTheTitleAndAsksForStableReleases() = runTest {
        fun release(tag: String, title: String) = """{"tag_name":"$tag","name":"$title","prerelease":false,"assets":[{"name":"a.apk","size":1,"browser_download_url":"https://c/$tag.apk"}]}"""
        var body = "[${release("v2.0", "2.0 beta 1")},${release("v1.9", "1.9")}]"
        val urls = ArrayList<String>()
        val http = object : HttpGet {
            override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): Http.Response {
                urls += url.substringAfter("releases")
                return Http.Response(200, url, emptyMap(), body.toByteArray())
            }
        }
        val ctx = Ctx(lazyOf(http), { null }, abis, noIndex)
        assertEquals("v1.9", (Forgejo.check(app(SourceKind.Forgejo, "o/r"), ctx) as Check.Found).release?.tag)
        assertEquals("v2.0", (Forgejo.check(app(SourceKind.Forgejo, "o/r", prerelease = true), ctx) as Check.Found).release?.tag)
        assertEquals(listOf("?limit=10&pre-release=false", "?limit=10"), urls)
        // A project that publishes only betas with no flag still gives its newest release.
        body = "[${release("v2.0", "2.0 beta 2")},${release("v1.9", "2.0 beta 1")}]"
        assertEquals("v2.0", (Forgejo.check(app(SourceKind.Forgejo, "o/r"), ctx) as Check.Found).release?.tag)
    }

    /** The parsers of both hosts use the title rule of Versions.isPre. */
    @Test fun aChannelWordInASentenceIsNoPreRelease() {
        fun json(title: String) = """[{"tag_name":"v2.1.5","name":"$title","prerelease":false,"assets":[]}]"""
        for ((title, pre) in listOf("v2.1.5 - Swipe media preview" to false, "v2.1.5 - Out of beta" to false, "2.1.5 beta 1" to true, "Nightly v2.1.5" to true)) {
            assertEquals(pre, GitHub.parse(json(title)).single().prerelease, title)
            assertEquals(pre, Forgejo.parse(json(title)).single().prerelease, title)
        }
    }

    @Test fun forgejo() {
        val json = """[{"tag_name":"0.95.1","draft":false,"prerelease":false,"published_at":"2026-10-09T11:04:35+02:00","body":"",
          "assets":[{"name":"banglejs-0.95.1.apk","size":5,"browser_download_url":"https://codeberg.org/b.apk"},{"name":"gadgetbridge-0.95.1.apk","size":6,"browser_download_url":"https://codeberg.org/g.apk"}]}]"""
        val r = Sources.pick(Forgejo.parse(json), app(SourceKind.Forgejo, "o/r").copy(apkFilter = "^gadgetbridge"), abis)!!
        assertEquals(listOf("gadgetbridge-0.95.1.apk"), r.assets.map { it.name })
    }

    @Test fun pickKeepsOnlyAPageOnTheHostOfTheSource() {
        fun page(url: String) = Sources.pick(listOf(Raw("v1", false, null, null, url, listOf(Asset("a.apk", "https://g/1.apk")))), app(SourceKind.GitHub, "o/r"), abis)!!.page
        assertEquals("https://HOST/o/r/releases/v1", page("https://HOST/o/r/releases/v1"))
        assertNull(page("https://other.example.org/o/r/releases/v1"))
        assertNull(page("not a link"))
    }

    @Test fun gitlabLinksAndUploads() = runTest {
        val json = """[{"tag_name":"4.8.4","upcoming_release":false,"released_at":"2026-10-01T00:00:00Z",
          "description":"Changelog\n[AuroraStore-4.8.4.apk](/uploads/245eec88/AuroraStore-4.8.4.apk) [hw](/uploads/ceb55e58/AuroraStore-hw-4.8.4.apk)",
          "assets":{"links":[{"name":"extra.apk","url":"https://gitlab.com/x/extra.apk","direct_asset_url":"https://gitlab.com/x/-/releases/4.8.4/downloads/extra.apk"}]},
          "_links":{"self":"https://gitlab.com/AuroraOSS/AuroraStore/-/releases/4.8.4"}}]"""
        var asked = 0
        val raws = GitLab.parse(json, "gitlab.com") { asked++; 6922885L }
        assertEquals(1, asked)
        assertEquals(
            listOf(
                "https://gitlab.com/x/-/releases/4.8.4/downloads/extra.apk",
                "https://gitlab.com/-/project/6922885/uploads/245eec88/AuroraStore-4.8.4.apk",
                "https://gitlab.com/-/project/6922885/uploads/ceb55e58/AuroraStore-hw-4.8.4.apk",
            ),
            raws.single().assets.map { it.url },
        )
        // A link title that is no file name, and a URL with a bad "%" escape: the name stays as it is.
        val odd = """[{"tag_name":"1","assets":{"links":[{"name":"Android","url":"https://h.example/dl/app-100%.apk"}]}}]"""
        assertEquals("app-100%.apk", GitLab.parse(odd, "h.example") { 1L }.single().assets.single().name)
        // Forkyz: a permanent link with no file name; only the plain URL names the APK. The download uses the permanent link.
        val permanent = """[{"tag_name":"v1","assets":{"links":[{"name":"Android APK Install File","direct_asset_url":"https://gitlab.com/o/r/-/releases/v1/downloads/apk","url":"https://gitlab.com/o/r/-/jobs/1/artifacts/raw/app-release.apk"}]}}]"""
        assertEquals(Asset("app-release.apk", "https://gitlab.com/o/r/-/releases/v1/downloads/apk"), GitLab.parse(permanent, "gitlab.com") { 1L }.single().assets.single())
    }

    @Test fun fdroidSuggestedAndAbiGroups() {
        val json = """{"packageName":"p.q","suggestedVersionCode":"102","packages":[
          {"versionName":"2.0","versionCode":"200"},{"versionName":"1.0","versionCode":"103"},{"versionName":"1.0","versionCode":102},{"versionName":"1.0","versionCode":101},{"versionName":"0.9","versionCode":90}]}"""
        val r = FDroid.parse(json, "p.q", "https://f-droid.org", prerelease = false, page = null)!!
        assertEquals("1.0", r.version)
        assertEquals(101, r.code)
        assertEquals(listOf(103L, 102L, 101L), r.codes)
        assertEquals(listOf("p.q_102.apk", "p.q_103.apk", "p.q_101.apk"), r.assets.map { it.name })
        assertEquals("https://f-droid.org/repo/p.q_102.apk", r.assets.first().url)
        val beta = FDroid.parse(json, "p.q", "https://f-droid.org", prerelease = true, page = null)!!
        assertEquals("2.0", beta.version)
        assertEquals(emptyList(), beta.codes)
        assertNull(FDroid.parse("""{"packages":[]}""", "p.q", "https://f-droid.org", false, null))
    }

    @Test fun notesArePlain() {
        val n = Notes.plain("## New\n<!-- hidden -->\n- **Bold** item ![img](https://x/i.png)\n* <b>tag</b> &amp; more\n\n\n\nEnd")
        assertEquals("New\n\n• Bold item \n• tag & more\n\nEnd", n)
        assertTrue(Notes.plain("x".repeat(7000)).length <= 6001)
        assertEquals("a\n-b\n  • c", Notes.plain("a\n-b\n  - c"))
        // A badge is an image in a link: nothing of it stays.
        assertEquals("Get it", Notes.plain("[![badge](https://x/b.svg)](https://x/get) Get it"))
    }

    /** Before the fix, 125,000 "<" (GitHub's limit for a release text) took 12 s on a laptop. */
    @Test(timeout = 5_000) fun hostileNotesStayFast() = runTest {
        for (s in listOf("<", "<!--", "![", "[", "[a](", "\n", " \n")) Notes.plain(s.repeat(2_000_000 / s.length))
        GitLab.parse("""[{"tag_name":"1","description":"${"(https://".repeat(200_000)}${"](/uploads/a/".repeat(100_000)}"}]""", "h") { 1L }
    }
}
