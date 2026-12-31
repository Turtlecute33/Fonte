package app.fonte

import app.fonte.data.Asset
import app.fonte.source.Apks
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApksTest {
    private val arm64 = listOf("arm64-v8a", "armeabi-v7a", "armeabi")
    private fun names(vararg n: String) = n.map { Asset(it, "https://x/$it") }
    private fun rank(assets: List<Asset>, filter: String = "", abis: List<String> = arm64) = Apks.rank(assets, filter, abis).map { it.name }

    @Test fun prefersMainAbiThenUniversal() {
        val a = names("app-x86_64-release.apk", "app-universal-release.apk", "app-arm64-v8a-release.apk", "app-armeabi-v7a-release.apk", "notes.txt")
        assertEquals(listOf("app-arm64-v8a-release.apk", "app-universal-release.apk", "app-armeabi-v7a-release.apk"), rank(a))
    }

    @Test fun x86_64IsNotX86() {
        assertEquals(setOf("x86_64"), Apks.abisIn("app-x86_64.apk"))
        assertEquals(setOf("x86"), Apks.abisIn("app-x86.apk"))
        assertEquals(setOf("arm64-v8a"), Apks.abisIn("App_arm64.apk"))
        assertEquals(emptySet(), Apks.abisIn("charm-alarm-1.0.apk"))
    }

    @Test fun debugLast() {
        assertEquals(listOf("app-release.apk", "app-debug.apk"), rank(names("app-debug.apk", "app-release.apk")))
    }

    @Test fun testKeyAndUnsignedBuildsRankLast() {
        assertEquals("OwnDroid-v8.4.1.apk", rank(names("OwnDroid-v8.4.1-testkey.apk", "OwnDroid-v8.4.1.apk")).first())
        assertEquals("Stario-v2.16.apk", rank(names("Stario-v2.16-debug.apk", "Stario-v2.16-unsigned.apk", "Stario-v2.16.apk")).first())
        // The only build stays a candidate, and the signed copy of an unsigned build is no unsigned build.
        assertEquals(listOf("app-unsigned.apk"), rank(names("app-unsigned.apk")))
        assertEquals("app-release-unsigned-signed.apk", rank(names("app-debug.apk", "app-release-unsigned-signed.apk", "app-release-unsigned.apk")).first())
    }

    /** Builds for another device or a test channel come first by name, and most have the package and key of the normal build. */
    @Test fun normalBuildBeforeSpecialOnes() {
        fun first(vararg n: String) = rank(names(*n)).first()
        assertEquals("app-foss-normal-release.apk", first("app-foss-automotive-release.apk", "app-foss-normal-release.apk"))
        assertEquals("gamenative-v1.4.2.apk", first("gamenative-v1.4.2-legacy-xr.apk", "gamenative-v1.4.2.apk"))
        assertEquals("KernelSU_Next_v3.0.0_32967-release.apk", first("KernelSU_Next_v3.0.0-spoofed_32967-release.apk", "KernelSU_Next_v3.0.0_32967-release.apk"))
        assertEquals("florisboard-0.5.0-stable.apk", first("florisboard-0.5.0-preview.apk", "florisboard-0.5.0-stable.apk"))
        // A 64-bit legacy build still comes before a 32-bit one, and a debug build after a beta.
        assertEquals("app-legacy-arm64-v8a.apk", first("app-armeabi-v7a.apk", "app-legacy-arm64-v8a.apk"))
        assertEquals("b-beta-release.apk", first("b-beta-debug.apk", "b-beta-release.apk"))
        // Debug builds stay last, also with the main ABI in the name.
        assertEquals("app-beta.apk", first("app-arm64-v8a-debug.apk", "app-beta.apk"))
        assertEquals("app-beta-universal.apk", first("app-arm64-v8a-debug.apk", "app-beta-universal.apk"))
        assertEquals("app-armeabi-v7a.apk", first("app-arm64-v8a-debug.apk", "app-armeabi-v7a.apk"))
        // Only such builds: the order of the source stays, also for "beta32", and the only build stays a candidate.
        assertEquals(listOf("N-Zik-beta.apk", "N-Zik-beta32.apk"), rank(names("N-Zik-beta.apk", "N-Zik-beta32.apk")))
        assertEquals(listOf("app-tv.apk"), rank(names("app-tv.apk")))
        // Part of a longer word is no such build.
        assertEquals("betaflight-1.apk", first("betaflight-1.apk", "betaflight-2.apk"))
    }

    /** LocalSend names its builds arm32v7 and arm64v8, and lists the 32-bit one first. */
    @Test fun armNamesWithAVersion() {
        val a = names("LocalSend-1.19.1-android-arm32v7.apk", "LocalSend-1.19.1-android-arm64v8.apk", "LocalSend-1.19.1-android-x64.apk")
        assertEquals(setOf("armeabi-v7a"), Apks.abisIn(a[0].name))
        assertEquals(setOf("arm64-v8a"), Apks.abisIn(a[1].name))
        assertEquals(listOf(a[1].name, a[0].name), rank(a))
        assertEquals(listOf(a[1].name), rank(a, abis = listOf("arm64-v8a")))
    }

    @Test fun filterAndInvertedFilter() {
        val a = names("app-fdroid-arm64-v8a.apk", "app-play-arm64-v8a.apk")
        assertEquals(listOf("app-fdroid-arm64-v8a.apk"), rank(a, "fdroid"))
        assertEquals(listOf("app-fdroid-arm64-v8a.apk"), rank(a, "!play"))
        // A bad regex is plain text.
        assertEquals(listOf("app-[x].apk"), rank(names("app-[x].apk", "app-y.apk"), "[x"))
    }

    @Test(timeout = 2_000) fun hostileFilterStaysFast() {
        val name = "app-" + "a".repeat(44) + "-release.apk"
        assertEquals(60, name.length)
        val hostile = listOf("(.*.*.*.*.*)*#", "(a+)+b", "((a+))+b", "(a|a)*b", ".*.*.*.*.*.*.*.*#", "(a)\\1b") +
            listOf("a?".repeat(45) + "a".repeat(45), ".?".repeat(40) + "#", "(a|a)".repeat(30) + "b", "(?:a|b)?".repeat(20)) +
            listOf("(?:\\c[)?" + ".?".repeat(30) + "#", "(?:\\Q[\\E)?" + ".?".repeat(30) + "#", "(?x)(a+) +?b") +
            listOf("(a+[a[a])])+?b", "(a+[]a)])+?b")
        for (f in hostile) {
            // Plain text: no match on the long name, a match on a name with the filter in it.
            assertEquals(emptyList(), rank(names(name), f), f)
            assertEquals(listOf("x$f.apk"), rank(names("x$f.apk"), f), f)
        }
        assertTrue(Apks.slow("a".repeat(201)))
        // Rules that no filter above needs: five repeats with no group, a comment group, and "]" first in a negated class.
        for (f in listOf(".*.*.*.*.*#", "(?#x)a", "(?:[^]a)])+?b")) assertTrue(Apks.slow(f), f)
        assertEquals(emptyList(), rank(names("a".repeat(197) + ".apk")))
    }

    @Test fun usualFiltersStayRegexes() {
        val usual = listOf("arm64.*", "^((?!play).)*$", "^(?!.*debug).*\\.apk$", "app-(arm64-v8a|universal)-release", ".*-v\\d+\\.\\d+-.*") +
            listOf("(arm64-v8a|armeabi-v7a|x86_64|x86|universal|noarch)", "v?\\d+\\.\\d+(\\.\\d+)?", ".*-v?\\d+\\.\\d+-.*") +
            listOf("(?i)^app-?(?:foss)?-?release\\.apk$", "arm64[-_]v8a")
        for (f in usual) {
            assertFalse(Apks.slow(f), f)
        }
        assertEquals(listOf("app-fdroid.apk"), rank(names("app-fdroid.apk", "app-play.apk"), "^((?!play).)*$"))
    }

    /** Review T-M20: the dialogs refuse a filter that would only match as plain text. */
    @Test fun usableFilters() {
        for (f in listOf("", "!", "arm64", "!debug", "fdroid|foss", " \\.apk$ ")) assertTrue(Apks.usable(f), f)
        for (f in listOf("[", "(a", "!(a+)+", "a{2,")) assertFalse(Apks.usable(f), f)
    }

    @Test fun x86DeviceDropsArm() {
        assertEquals(listOf("a-x86_64.apk", "a.apk"), rank(names("a-arm64.apk", "a.apk", "a-x86_64.apk"), abis = listOf("x86_64", "x86")))
    }
}
