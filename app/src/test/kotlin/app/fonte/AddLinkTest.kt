package app.fonte

import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.source.Links
import app.fonte.transfer.AddLink
import app.fonte.transfer.AddLink.Request
import org.junit.Test
import java.net.URLEncoder
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AddLinkTest {
    private val repo = "https://github.com/owner/app"
    private val key = "b7c2eefd8dac7806af67dfcd92eb18126bc08312a7f2d6f3862e46013c7a6135"

    /** As encodeURIComponent of a browser: a space is %20, and a "+" is encoded. */
    private fun enc(text: String) = URLEncoder.encode(text, Charsets.UTF_8).replace("+", "%20")

    @Test fun fonteLink() {
        assertEquals(Request(repo), AddLink.read("fonte://add/$repo"))
        assertEquals(Request(repo), AddLink.read("FONTE://ADD/${enc(repo)}"))
        assertEquals(Request("github.com/owner/app"), AddLink.read("fonte://add/github.com/owner/app"))
        // Each source that the add sheet reads.
        assertEquals(Request("https://f-droid.org/packages/org.example.app/"), AddLink.read("fonte://add/https://f-droid.org/packages/org.example.app/"))
        assertEquals(Request("https://git.example.org/team/app"), AddLink.read("fonte://add/https://git.example.org/team/app"))
    }

    @Test fun fonteLinkWithOptions() {
        val both = Request(repo, prerelease = true, filter = "arm64.+\\.apk$")
        assertEquals(both, AddLink.read("fonte://add/${enc(repo)}?prerelease=1&filter=${enc(both.filter)}"))
        assertEquals(both, AddLink.read("fonte://add/$repo?filter=${enc(both.filter)}&prerelease=true"))
        assertEquals(both, AddLink.read("fonte://add?url=${enc(repo)}&prerelease=1&filter=${enc(both.filter)}"))
        assertEquals(Request(repo, filter = "!debug"), AddLink.read("fonte://add/$repo?filter=!debug"))
        // A "+" is no space, also when it is not encoded.
        assertEquals(Request(repo, filter = ".+-fdroid"), AddLink.read("fonte://add/$repo?filter=.+-fdroid"))
        assertEquals(Request(repo), AddLink.read("fonte://add/$repo?prerelease=0"))
        // A parameter that is not an option of Fonte stays with the link.
        assertEquals(Request("$repo?tab=readme", prerelease = true), AddLink.read("fonte://add/$repo?tab=readme&prerelease=1"))
    }

    /** The fingerprint and the package of an F-Droid repo link stay, as they are or encoded. */
    @Test fun fonteLinkToAnFdroidRepo() {
        val link = "https://guardianproject.info/fdroid/repo?fingerprint=${key.uppercase()}#org.torproject.torbrowser"
        val tor = Source(SourceKind.Repo, "guardianproject.info", "fdroid/repo/org.torproject.torbrowser", key)
        for (form in listOf("fonte://add/$link", "fonte://add/${enc(link)}", "fonte://add/${enc(link)}?prerelease=0", AddLink.PAGE + "#" + link)) {
            assertEquals(Request(link), AddLink.read(form), form)
            assertEquals(Links.Parsed.Known(tor), Links.parse(AddLink.read(form).link), form)
        }
        assertEquals(Request(link, prerelease = true), AddLink.read("fonte://add/https://guardianproject.info/fdroid/repo?fingerprint=${key.uppercase()}&prerelease=1#org.torproject.torbrowser"))
        // The scheme of the F-Droid client reads as https, as in the add sheet.
        assertEquals(Request("https://guardianproject.info/fdroid/repo?fingerprint=$key"), AddLink.read("fonte://add/fdroidrepos://guardianproject.info/fdroid/repo?fingerprint=$key"))
    }

    @Test fun webPage() {
        val page = AddLink.PAGE
        assertEquals(Request(repo), AddLink.read("$page#$repo"))
        assertEquals(Request(repo), AddLink.read(page.trimEnd('/') + "#$repo"))
        assertEquals(Request(repo, prerelease = true, filter = "arm64"), AddLink.read("Get it: $page#${enc(repo)}?prerelease=1&filter=arm64 (Fonte)"))
        // The page with no link is the guide for developers, and no source.
        assertEquals(Request(page), AddLink.read(page))
        assertNotNull(AddLink.read("$page#").problem)
        // Only this page: the same path on another host is a normal link.
        assertEquals(Request("https://example.org/add/#$repo"), AddLink.read("https://example.org/add/#$repo"))
    }

    /** The examples of docs/add-link.md. */
    @Test fun examplesOfTheGuide() {
        val sample = "https://github.com/owner/repo"
        assertEquals(Request(sample, prerelease = true), AddLink.read("fonte://add/https://github.com/owner/repo?prerelease=1"))
        assertEquals(Request(sample, prerelease = true, filter = "-fdroid\\.apk$"), AddLink.read("fonte://add/https%3A%2F%2Fgithub.com%2Fowner%2Frepo?prerelease=1&filter=-fdroid%5C.apk%24"))
        assertEquals(Request(sample, filter = "!debug"), AddLink.read("https://fonte.turtlecute.org/add/#https%3A%2F%2Fgithub.com%2Fowner%2Frepo?filter=!debug"))
        assertEquals(Request("https://github.com/Turtlecute33/Fonte"), AddLink.read("https://fonte.turtlecute.org/add/#https://github.com/Turtlecute33/Fonte"))
        assertEquals(Request("github.com/owner/repo"), AddLink.read("https://fonte.turtlecute.org/add/#github.com/owner/repo"))
        assertEquals(Links.Parsed.Known(Source(SourceKind.GitHub, "github.com", "owner/repo")), Links.parse("github.com/owner/repo"))
    }

    /** What the link maker of the web page writes (docs/add/add.js). */
    @Test fun linksOfTheLinkMaker() {
        val sample = "https://github.com/owner/repo"
        val repoLink = "https://guardianproject.info/fdroid/repo?fingerprint=${key.uppercase()}#org.torproject.torbrowser"
        assertEquals(Request(sample, prerelease = true, filter = "arm64.+\\.apk$"), AddLink.read(AddLink.PAGE + "#https%3A%2F%2Fgithub.com%2Fowner%2Frepo?prerelease=1&filter=arm64.%2B%5C.apk%24"))
        assertEquals(Request(sample, filter = "!(debug|beta) x"), AddLink.read("fonte://add/https%3A%2F%2Fgithub.com%2Fowner%2Frepo?filter=%21%28debug%7Cbeta%29%20x"))
        assertEquals(Request(repoLink, prerelease = true, filter = "x"), AddLink.read("fonte://add/${enc(repoLink)}?prerelease=1&filter=x"))
    }

    @Test fun obtainiumAdd() {
        assertEquals(Request(repo), AddLink.read("obtainium://add/$repo"))
        assertEquals(Request(repo), AddLink.read("obtainium://add/${enc(repo)}"))
        assertEquals(Request(repo), AddLink.read("obtainium://add?url=${enc(repo)}"))
        assertEquals(Request(repo), AddLink.read("https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/$repo"))
        assertEquals(Request(repo), AddLink.read("https://apps.obtainium.imranr.dev/redirect.html?r=${enc("obtainium://add/$repo")}"))
        assertEquals(Request(repo), AddLink.read("https://apps.obtainium.imranr.dev/redirect?r=${enc("obtainium://add/${enc(repo)}")}"))
    }

    @Test fun obtainiumApp() {
        val json = """{"id":"org.example.app","url":"$repo","author":"owner","name":"Some App","additionalSettings":"{\"includePrereleases\":true,\"apkFilterRegEx\":\"arm64 v8\",\"invertAPKFilter\":true,\"allowedSigningCertHashes\":\"$key\"}","overrideSource":null}"""
        // Only the link and the two options of the add sheet: no name and no certificate from a web page.
        val want = Request(repo, prerelease = true, filter = "!arm64 v8")
        assertEquals(want, AddLink.read("obtainium://app/${enc(json)}"))
        assertEquals(want, AddLink.read("obtainium://app/$json"))
        assertEquals(want, AddLink.read("obtainium://app?url=${enc(json)}"))
        assertEquals(want, AddLink.read("obtainium://apps/${enc("[$json]")}"))
        // The redirect page: the link in it is encoded once or twice.
        assertEquals(want, AddLink.read("https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/${enc(json)}"))
        assertEquals(want, AddLink.read("https://apps.obtainium.imranr.dev/redirect?r=${enc("obtainium://app/$json")}"))
        assertEquals(want, AddLink.read("https://apps.obtainium.imranr.dev/redirect?r=${enc("obtainium://app/${enc(json)}")}"))
        // Settings as an object, and no settings.
        assertEquals(Request(repo, filter = "fdroid"), AddLink.read("obtainium://app/${enc("""{"url":"$repo","additionalSettings":{"apkFilterRegEx":"fdroid"}}""")}"))
        assertEquals(Request(repo), AddLink.read("obtainium://app/${enc("""{"url":"$repo"}""")}"))
    }

    @Test fun obtainiumLinksThatFonteCannotKeep() {
        val mirror = AddLink.read("obtainium://app/${enc("""{"url":"https://www.apkmirror.com/apk/x/y/","overrideSource":"APKMirror"}""")}")
        assertEquals("https://www.apkmirror.com/apk/x/y/", mirror.link)
        assertNotNull(mirror.problem)
        val two = AddLink.read("obtainium://apps/${enc("""[{"url":"$repo"},{"url":"https://github.com/owner/other"}]""")}")
        assertEquals(repo, two.link)
        assertNotNull(two.problem)
    }

    @Test fun linksThatAreNoLinks() {
        for (bad in listOf("fonte://add/", "fonte://add/?prerelease=1", "fonte://add/%zz", "obtainium://app/%7Bnot-json", "obtainium://app/${enc("[]")}", "obtainium://apps/${enc("{}")}", "fonte://app/${enc("""{"url":"$repo"}""")}")) {
            val r = AddLink.read(bad)
            assertEquals("", r.link, bad)
            assertNotNull(r.problem, bad)
        }
        // A long text does not go into the field.
        assertEquals(2048, AddLink.read("x".repeat(100_000)).link.length)
        assertEquals(2048, AddLink.read("fonte://add/https://github.com/o/" + "r".repeat(100_000)).link.length)
    }

    /** A character that does not show can make a link look like another one: no request. */
    @Test fun hiddenCharacters() {
        val marks = listOf("\u202E", "\u200B", "\u00AD", "\u2066", "\uFEFF", "\u00A0", "\u2028", "\u0007", "\uE000")
        for (mark in marks) {
            for (text in listOf("fonte://add/$repo${mark}x", "$repo/${mark}x", "fonte://add/${enc("$repo$mark")}", "fonte://add/$repo?filter=${enc("a${mark}b")}", "obtainium://app/${enc("{\"url\":\"$repo$mark\"}")}")) {
                val r = AddLink.read(text)
                assertEquals("", r.link, text)
                assertNotNull(r.problem, text)
            }
        }
        // Half of a character pair (an encoder cannot write it, so only as it is).
        assertNotNull(AddLink.read("fonte://add/$repo\uD800x").problem)
        // A shared text with a title in more than one line, and letters that are not ASCII, is not hidden text.
        assertEquals(Request(repo), AddLink.read("Añadir «App» 🙂\n\t$repo\r\n"))
        assertNull(AddLink.read("fonte://add/$repo?filter=${enc("größe 🙂")}").problem)
    }

    /** A shared or pasted text that is no "add" link reads as before. */
    @Test fun otherText() {
        assertEquals(Request(repo), AddLink.read("Some App - GitHub $repo."))
        assertEquals(Request("github.com/owner/app"), AddLink.read("  github.com/owner/app\n"))
        assertEquals(Request("no link here"), AddLink.read("no link here"))
        assertEquals(Request(repo), AddLink.read("Add it: obtainium://add/$repo and then install"))
        assertNull(AddLink.read(repo).problem)
    }
}
