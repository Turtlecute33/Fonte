package app.fonte

import app.fonte.data.Asset
import app.fonte.data.Release
import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.TrackedApp
import app.fonte.source.Versions
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionsTest {
    @Test fun compare() {
        assertTrue(Versions.compare("v1.10.0", "1.9.9") > 0)
        assertEquals(0, Versions.compare("v1.7.3", "1.7.3"))
        assertEquals(0, Versions.compare("v2", "2.0"))
        assertEquals(0, Versions.compare("1.7.3", "1.7.3-fdroid"))
        assertTrue(Versions.compare("2.0.0", "2.0.0-beta1") > 0)
        assertTrue(Versions.compare("2.0.0-rc1", "2.0.0") < 0)
        assertTrue(Versions.compare("1.2.3", "1.2.4") < 0)
        assertTrue(Versions.compare("nightly", "stable") > 0)
    }

    @Test fun buildNumbers() {
        // Peach Bitcoin: every build has the version name 0.69.0, only the tag tells the build.
        assertTrue(Versions.compare("0.69.0(402)", "0.69.0") > 0)
        assertTrue(Versions.compare("0.69.0(402)", "0.69.0(401)") > 0)
        assertEquals(0, Versions.compare("0.69.0(402)", "0.69.0 (402)"))
        assertTrue(Versions.compare("1.2.3", "1.2.3 (45)") < 0)
        assertTrue(Versions.compare("0.70.0", "0.69.0(402)") > 0)
        assertTrue(Versions.compare("2.0.0-rc1", "2.0.0(5)") < 0)
        // Cromite: the digits of the commit hash are no build number.
        assertEquals(0, Versions.compare("153.0.8010.37-11507ac1061b5ea227806f5e84db5a57df6ccf6a", "153.0.8010.37"))
        assertEquals(0, Versions.compare("1.2.3", "1.2.3-42g1a2b"))
        assertTrue(Versions.higher("0.69.0(402)", "0.69.0(401)"))
    }

    /** K-9 Mail and Thunderbird: the tag has a digit in the product name and "_" between the numbers. */
    @Test fun underscoreTags() {
        assertTrue(Versions.compare("K9MAIL_26_1", "26.0") > 0)
        assertEquals(0, Versions.compare("K9MAIL_26_1", "26.1"))
        assertTrue(Versions.compare("K9MAIL_27_0", "26.1") > 0)
        assertEquals(0, Versions.compare("THUNDERBIRD_26_1", "26.1"))
        assertTrue(Versions.compare("K9MAIL_26_2", "K9MAIL_26_1") > 0)
        assertEquals(0, Versions.compare("77", "build-77"))
        // The "b3" of a beta is no build number: the final release is not older than its beta.
        assertEquals(0, Versions.compare("THUNDERBIRD_27_0b3", "27.0"))
    }

    @Test fun preReleaseChannelsAndNumbers() {
        assertTrue(Versions.compare("4.0.0-beta-1", "4.0.0-alpha-3") > 0)
        assertTrue(Versions.compare("3.3.0-preview-1", "3.3.0-beta-2") > 0)
        assertTrue(Versions.compare("1.2.0-rc.1", "1.2.0-beta.3") > 0)
        assertTrue(Versions.compare("1.2.0-beta.3", "1.2.0-rc.1") < 0)
        assertTrue(Versions.compare("0.5.0-rc01", "0.5.0-beta04") > 0)
        assertTrue(Versions.compare("1.2.0", "1.2.0-rc.3") > 0)
        // A channel with no fixed place: the numbers decide, as before.
        assertTrue(Versions.compare("1.2.0-beta.2", "1.2.0-dev.1") > 0)
        // The number that touches the channel word counts.
        assertTrue(Versions.compare("4.3-beta2", "4.3-beta1") > 0)
        assertTrue(Versions.compare("2.0-rc1", "2.0-rc2") < 0)
        assertTrue(Versions.compare("2.26.0alpha10", "2.26.0alpha9") > 0)
        assertTrue(Versions.compare("3.6.4-p1", "3.6.4") > 0)
        assertTrue(Versions.compare("1.0-r4", "1.0-r3") > 0)
        assertEquals(0, Versions.compare("1.0-b4", "1.0"))
    }

    @Test fun higherOnlyWithNumbers() {
        assertTrue(Versions.higher("2.0.1", "1.9.5"))
        assertFalse(Versions.higher("1.9.5", "2.0.1"))
        assertFalse(Versions.higher("2.0", "2.0.0"))
        assertFalse(Versions.higher("nightly", "1.0"))
        assertFalse(Versions.higher("1.0", "stable"))
    }

    @Test fun isPre() {
        assertTrue(Versions.isPre("Nightly v1.100.36 (Chromium 156.0.8078.48)"))
        assertTrue(Versions.isPre("v2.0.0-rc.1"))
        assertTrue(Versions.isPre("1.0-beta2"))
        assertTrue(Versions.isPre("1.0-prerelease"))
        assertFalse(Versions.isPre("Release v1.98.60 (Chromium 156.0.8078.48)"))
        assertFalse(Versions.isPre("v3.1: Preferences for Devices"))
    }

    /** A title is free text: only a channel word next to the version, or one in the tag too, makes a pre-release. */
    @Test(timeout = 5_000) fun isPreFromATitle() {
        assertFalse(Versions.isPre("1.0.0", "RimDroid v1.0.0 - Out of beta, RimWorld 1.7.5041"))
        assertFalse(Versions.isPre("v2.1.5", "v2.1.5 - Swipe media preview"))
        for (title in listOf("Nightly v1.100.36 (Chromium 156.0.8078.48)", "Beta v1.103.58", "2.0 beta 1", "v1.4.3-rc0", "1.0_beta", "1.2 (beta)", "Nightly") +
            listOf("v1.2.3 [Beta]", "v1.2.3 – Beta", "v1.2.3（Beta）", "v1.2.3: Beta", "v1.2.3+beta", "2024-11-01 Nightly") +
            listOf("Meshtastic Android 2.6.35 (35131) alpha", "K-9 Mail 6.0 beta", "2FAS 5.0 beta", "v2.0 pre-release")) {
            assertTrue(Versions.isPre("v1", title), title)
        }
        assertTrue(Versions.isPre("v3.0-beta1", "Version 3.0: the first public beta"))
        // The flag of the source decides when only the tag names a channel.
        assertFalse(Versions.isPre("v3.0-beta1", "Version 3.0"))
        // A hostile title stays fast.
        for (c in listOf("_", " ", "(", "1.", "beta", "a")) Versions.isPre("v1", c.repeat(500_000) + "x beta")
        assertFalse(Versions.isPre("v1", "1" + "_".repeat(500_000) + "x beta"))
    }

    @Test fun dateTags() {
        assertTrue(Versions.compare("2024-11-01", "2024-10-01") > 0)
        assertTrue(Versions.compare("r2024-11-01", "2024.10.01") > 0)
        assertEquals(0, Versions.compare("2024-11-01", "2024.11.01"))
        assertTrue(Versions.compare("2024-11-01", "2024-11-01-rc1") > 0)
        // No separators: one number, as before.
        assertTrue(Versions.compare("20241101", "20241001") > 0)
    }

    @Test fun fromTag() {
        assertEquals("1.2.3", Versions.fromTag("v1.2.3"))
        assertEquals("release-1", Versions.fromTag("release-1"))
        assertEquals("v", Versions.fromTag("v"))
    }

    private val source = Source(SourceKind.GitHub, "github.com", "o/r")
    private fun app(latestTag: String, code: Long? = null, installedTag: String? = null, installedCode: Long? = null) = TrackedApp(
        id = source.id, source = source, name = "r",
        latest = Release(latestTag, Versions.fromTag(latestTag), code, assets = listOf(Asset("a.apk", "https://x/a.apk"))),
        installedTag = installedTag, installedCode = installedCode,
    )

    @Test fun hasUpdate() {
        assertTrue(Versions.hasUpdate(app("v1.1"), 5, "1.0"))
        assertFalse(Versions.hasUpdate(app("v1.1"), 5, "1.1"))
        // Adopted app with the same version name: the build in the tag decides.
        assertTrue(Versions.hasUpdate(app("v0.69.0(402)"), 401, "0.69.0"))
        // F-Droid: version codes decide.
        assertTrue(Versions.hasUpdate(app("1.1", code = 11), 10, "1.1"))
        assertFalse(Versions.hasUpdate(app("1.1", code = 11), 12, "1.0"))
        // One build per ABI. AnkiDroid: the arm64 build of 2.25.3 has a higher code than the lowest code of 2.25.4.
        val anki = app("2.25.4", code = 22504300).let { it.copy(latest = it.latest?.copy(codes = listOf(225043004, 225043002, 22504300))) }
        assertTrue(Versions.hasUpdate(anki, 225033002, "2.25.3"))
        assertFalse(Versions.hasUpdate(anki, 225043002, "2.25.4"))
        assertTrue(Versions.hasUpdate(anki, 22503300, "2.25.3"))
        assertFalse(Versions.hasUpdate(anki, 225053002, "2.25.5"))
        // The ABI as the first digit (Flutter): a newer build from another source is between the codes.
        val flutter = app("2.0", code = 1102).let { it.copy(latest = it.latest?.copy(codes = listOf(4102, 2102, 1102))) }
        assertTrue(Versions.hasUpdate(flutter, 2099, "1.9"))
        assertFalse(Versions.hasUpdate(flutter, 2103, "3.0"))
        // Installed through Fonte: the tag decides while the version code is the one Fonte installed.
        assertFalse(Versions.hasUpdate(app("build-77", installedTag = "build-77", installedCode = 5), 5, "77"))
        assertTrue(Versions.hasUpdate(app("build-78", installedTag = "build-77", installedCode = 5), 5, "77"))
        // Review SOURCES-2: a newer release of an older branch is no update.
        assertFalse(Versions.hasUpdate(app("v1.9.5", installedTag = "v2.0.0", installedCode = 5), 5, "2.0.0"))
        assertTrue(Versions.hasUpdate(app("v2.0.1", installedTag = "v2.0.0", installedCode = 5), 5, "2.0.0"))
    }

    /** A recorded tag that is too high must not hide the later releases: the installed version name decides too. */
    @Test fun aTooHighRecordedTagDoesNotHideLaterReleases() {
        // A bogus release v99999 carried the installed APK (2.0), so its tag was recorded with nothing installed.
        assertFalse(Versions.hasUpdate(app("v99999", installedTag = "v99999", installedCode = 20), 20, "2.0"))
        assertFalse(Versions.hasUpdate(app("v1.9.5", installedTag = "v99999", installedCode = 20), 20, "2.0"))
        assertTrue(Versions.hasUpdate(app("v2.1", installedTag = "v99999", installedCode = 20), 20, "2.0"))
        // A typing error in the tag: v20.1 for v2.0.1.
        assertTrue(Versions.hasUpdate(app("v2.0.2", installedTag = "v20.1", installedCode = 20), 20, "2.0.1"))
        // The date in a nightly tag is higher than each version number.
        assertTrue(Versions.hasUpdate(app("v0.9.3", installedTag = "nightly-2026-12-17", installedCode = 37), 37, "0.9.2-nightly-2026-12-17"))
        assertFalse(Versions.hasUpdate(app("v0.9.1", installedTag = "nightly-2026-12-17", installedCode = 37), 37, "0.9.2-nightly-2026-12-17"))
        // Review SOURCES-2 holds for a pre-release too.
        assertFalse(Versions.hasUpdate(app("v1.9.5", installedTag = "v2.0.0-rc1", installedCode = 5), 5, "2.0.0-rc1"))
    }
}
