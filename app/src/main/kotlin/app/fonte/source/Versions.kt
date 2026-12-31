package app.fonte.source

import app.fonte.data.TrackedApp
import kotlin.math.max

object Versions {
    /** Is [latest][TrackedApp.latest] newer than what is installed ([code], [name])? */
    fun hasUpdate(app: TrackedApp, code: Long, name: String): Boolean {
        val latest = app.latest ?: return false
        // F-Droid repos give version codes: an exact answer. With one build per ABI, each build has its own code, and
        // no rule orders the codes of two ABIs (AnkiDroid: 22503300 and 225033001 are the same version). So only a
        // code below all of them, above all of them, or equal to one of them is exact; between them, the name decides.
        latest.code?.let { lowest ->
            return when {
                code < lowest -> true
                code >= (latest.codes.maxOrNull() ?: lowest) || code in latest.codes -> false
                else -> compare(latest.version, name) > 0
            }
        }
        // Installed through Fonte and not changed since: the release tag is exact. A release of an older branch is no
        // update (Review SOURCES-2). But a release that is certainly newer than the installed version name is one,
        // whatever the recorded tag says: a tag with a typing error, a dated nightly tag, or a bogus high tag that was
        // recorded with nothing installed must not hide all later releases.
        if (app.installedTag != null && app.installedCode == code) {
            return latest.tag != app.installedTag &&
                (compare(latest.version, fromTag(app.installedTag)) >= 0 || higher(latest.version, name))
        }
        return compare(latest.version, name) > 0
    }

    /**
     * Above zero when [a] is newer than [b]. Compares the first run of two or more numbers ("v1.10.2-beta" → 1.10.2,
     * "K9MAIL_26_1" → 26.1), a first date with hyphens ("r2024-11-01" → 2024.11.1), or else the first number. When
     * those are equal, a final release is newer than a pre-release, and a later pre-release channel is newer than an
     * earlier one (alpha, beta, preview, rc). Then the numbers after the version decide: the build in "0.69.0(402)" is
     * newer than "0.69.0", and "rc2" is newer than "rc1". Versions with no numbers that differ count as newer: the
     * installer then finds the same version code and records it, so this happens once.
     */
    fun compare(a: String, b: String): Int {
        val ma = number(a)
        val mb = number(b)
        if (ma == null || mb == null) return if (normal(a) == normal(b)) 0 else 1
        val c = order(parts(ma.value), parts(mb.value))
        if (c != 0) return c
        val pa = isPre(a)
        val pb = isPre(b)
        if (pa != pb) return if (pa) -1 else 1
        val ca = channel(a)
        val cb = channel(b)
        if (ca != null && cb != null && ca != cb) return ca.compareTo(cb)
        return order(builds(a, ma.range.last + 1), builds(b, mb.range.last + 1))
    }

    private fun order(a: List<Long>, b: List<Long>): Int {
        for (i in 0 until max(a.size, b.size)) {
            val c = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    /** True when [a] is newer than [b] and both have a version number: then the order is certain. */
    fun higher(a: String, b: String): Boolean = numbers(a) != null && numbers(b) != null && compare(a, b) > 0

    /**
     * True when the two tags have the same text before the version and the same count of numbers in it, two or more
     * ("v1.9.5" and "v2.0.1"). Then they come from one numbering scheme, and [higher] can order them. A single build
     * number has no older branch: a higher one that is older is a typing error ("1450" for "1250", NagramXF).
     */
    fun sameShape(a: String, b: String): Boolean {
        val ma = number(a) ?: return false
        val mb = number(b) ?: return false
        return a.substring(0, ma.range.first) == b.substring(0, mb.range.first) && parts(ma.value).size.let { it > 1 && it == parts(mb.value).size }
    }

    /**
     * A YYYY-M-D date first: in "2024-11-01" the plain run is only "2024". Then a run of two or more numbers, with "."
     * or "_" between them: the "9" in "K9MAIL_26_1" is no version. A suffix such as "-rc1" stays out.
     */
    private val NUMBERS = Regex("""\d{4}-\d{1,2}-\d{1,2}(?!\d)|\d+(?:[._]\d+)+""")
    private val NUMBER = Regex("""\d+""")
    private const val WORDS = "alpha|beta|rc|pre|prerelease|preview|dev|nightly|snapshot|canary"
    private val PRE = Regex("""(?i)(?<![a-z])($WORDS)(?![a-z])""")

    /** True when [s] names a pre-release channel as a full word ("beta2", "rc.1"); "Preferences" and "Devices" do not. */
    fun isPre(s: String) = PRE.containsMatchIn(s)

    /** The text after a version that names a channel: "-rc1", " beta 2", " [Beta]", " (35131) alpha". */
    private val BEHIND = Regex("""(?i)^(?: ?\(\d+\))?[^\p{L}\d]{0,4}(?:$WORDS)(?![a-z])""")

    /**
     * True when the release [title] names a pre-release channel in front of the version or directly behind it, or when
     * the [tag] names one too. A title is free text: "v1.0.0 - Out of beta" is a stable release. Only its start is read:
     * a hostile title stays fast.
     */
    fun isPre(tag: String, title: String): Boolean {
        val t = title.take(MAX_TITLE)
        if (!isPre(t)) return false
        val version = number(t)?.range ?: return true
        return isPre(tag) || isPre(t.substring(0, version.first)) || BEHIND.containsMatchIn(t.substring(version.last + 1))
    }

    private const val MAX_TITLE = 200

    /** The place of the pre-release channel of [s] in the usual order, or null for a channel with no fixed place ("nightly"). */
    private fun channel(s: String): Int? = when (PRE.find(s)?.value?.lowercase()) {
        "alpha" -> 0
        "beta" -> 1
        "pre", "prerelease", "preview" -> 2
        "rc" -> 3
        else -> null
    }

    /** A number with no letter or digit after it. [builds] takes it only when what is before it fits. */
    private val BUILD = Regex("""\d+(?![\p{L}\d])""")

    /** The end of the text before a number that counts although a letter touches it: "rc2", "beta02", "-p1", "-r4". */
    private val BEFORE = Regex("""(?i)(?<![a-z])($WORDS|p|r)$""")
    private const val LONGEST = 11

    private fun number(s: String): MatchResult? = NUMBERS.find(s) ?: NUMBER.find(s)

    private fun numbers(s: String): List<Long>? = number(s)?.value?.let(::parts)

    private fun parts(run: String): List<Long> = run.split('.', '-', '_').map { it.toLongOrNull() ?: Long.MAX_VALUE }

    /**
     * The numbers of [s] from [from] on that touch no letter: "(402)" and "-2" count, the digits of a commit hash do
     * not. The number of a pre-release or patch word counts too ([BEFORE]).
     */
    private fun builds(s: String, from: Int): List<Long> = BUILD.findAll(s, from).filter { m ->
        val i = m.range.first
        i == 0 || !s[i - 1].isLetter() || BEFORE.containsMatchIn(s.substring(maxOf(0, i - LONGEST), i))
    }.map { it.value.toLongOrNull() ?: Long.MAX_VALUE }.toList()

    private fun normal(s: String) = s.trim().lowercase().removePrefix("v")

    /** The version to show for a tag: "v1.2.3" → "1.2.3"; other tags stay as they are. */
    fun fromTag(tag: String): String = if (tag.length > 1 && (tag[0] == 'v' || tag[0] == 'V') && tag[1].isDigit()) tag.substring(1) else tag
}
