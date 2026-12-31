package app.fonte

import app.fonte.data.Asset
import app.fonte.data.Release
import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.TrackedApp
import org.json.JSONException
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LibraryTest {
    private fun app(kind: SourceKind, checkedAt: Long) = Source(kind, "host", "o/r").let { TrackedApp(it.id, it, "x", checkedAt = checkedAt) }

    @Test fun foregroundSkipsOnlyFreshAppsOfHostsWithALowLimit() {
        val now = 10 * 3600_000L
        val fresh = now - 40 * 60_000L
        val stale = now - 61 * 60_000L
        assertTrue(Library.skipOnForeground(app(SourceKind.GitHub, fresh), hasToken = false, now))
        assertFalse(Library.skipOnForeground(app(SourceKind.GitHub, stale), hasToken = false, now))
        assertFalse(Library.skipOnForeground(app(SourceKind.GitHub, fresh), hasToken = true, now))
        assertFalse(Library.skipOnForeground(app(SourceKind.GitLab, fresh), hasToken = false, now))
        assertFalse(Library.skipOnForeground(app(SourceKind.FDroid, fresh), hasToken = false, now))
        // gitlab.com also allows 60 requests an hour. The GitHub token does not change that; another GitLab host has no such rule.
        val gitlab = Source(SourceKind.GitLab, "gitlab.com", "o/r").let { TrackedApp(it.id, it, "x", checkedAt = fresh) }
        assertTrue(Library.skipOnForeground(gitlab, hasToken = true, now))
        assertFalse(Library.skipOnForeground(gitlab.copy(checkedAt = stale), hasToken = true, now))
        // A failed check is not fresh. "No APK" is the result of a good check.
        assertFalse(Library.skipOnForeground(app(SourceKind.GitHub, fresh).copy(error = "GitHub limit reached"), hasToken = false, now))
        assertTrue(Library.skipOnForeground(app(SourceKind.GitHub, fresh).copy(error = Library.noApk(app(SourceKind.GitHub, fresh))), hasToken = false, now))
    }

    @Test fun noApkNamesTheOptionsThatDecide() {
        val app = app(SourceKind.GitHub, 0)
        assertEquals("No APK for this device in the recent stable releases", Library.noApk(app))
        assertEquals("No APK for this device in the recent releases", Library.noApk(app.copy(prerelease = true)))
        assertEquals("No APK for this device that matches the name filter in the recent stable releases", Library.noApk(app.copy(apkFilter = "fdroid")))
        // A filter that only an import file can bring: Fonte uses it as plain text, so it matches no file.
        assertEquals("No APK for this device: the name filter is not a regular expression that Fonte can use", Library.noApk(app.copy(apkFilter = "(a+)+")))
    }

    @Test fun checkKeepsTheReasonOfARefusedInstall() {
        fun release(tag: String) = Release(tag, tag, assets = listOf(Asset("a.apk", "https://host/a.apk")))
        val failed = app(SourceKind.GitHub, 0).copy(installError = "Connection lost")
        val refused = failed.copy(installError = "Refused", refusedTag = "v2")
        // An error that a new download can pass goes with the next check.
        assertNull(Library.installErrorAfter(failed, release("v2")))
        // A refusal stays while its release is the latest one, and goes with a new release or with no release.
        assertEquals("Refused", Library.installErrorAfter(refused, release("v2")))
        assertNull(Library.installErrorAfter(refused, release("v3")))
        assertNull(Library.installErrorAfter(refused, null))
    }

    @Test fun aRefusalHoldsOnlyForTheSameFiles() {
        fun release(sha: String) = Release("v2", "v2", assets = listOf(Asset("a.apk", "https://host/a.apk", 5, sha)))
        val refused = app(SourceKind.GitHub, 0).copy(latest = release("a".repeat(64)), refusedTag = "v2")
        // The same files, built again by a new check: the refusal stays, so that background runs do not download them again.
        assertEquals("v2", Library.refusedAfter(refused, release("a".repeat(64))))
        // Another file under the same tag, or no stored release (after an option change): a new try.
        assertNull(Library.refusedAfter(refused, release("b".repeat(64))))
        assertNull(Library.refusedAfter(refused.copy(latest = null), release("a".repeat(64))))
    }

    @Test fun userTextHidesParserInputAndCapsLength() {
        assertEquals("The source sent an answer that Fonte cannot read", Library.userText(JSONException("x".repeat(10_000)), "Check failed"))
        assertEquals(200, Library.userText(IOException("a".repeat(500)), "f").length)
        assertEquals("f", Library.userText(IOException(null as String?), "f"))
        assertEquals("f", Library.userText(IOException(" "), "f"))
        assertEquals("Not found on GitHub", Library.userText(IOException("Not found on GitHub"), "f"))
    }
}
