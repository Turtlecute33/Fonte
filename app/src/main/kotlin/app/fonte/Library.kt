package app.fonte

import android.util.Log
import androidx.compose.runtime.Immutable
import app.fonte.data.Release
import app.fonte.data.Source
import app.fonte.data.SourceKind
import app.fonte.data.Store
import app.fonte.data.TrackedApp
import app.fonte.install.Packages
import app.fonte.install.RepoIndex
import app.fonte.source.Apks
import app.fonte.source.Check
import app.fonte.source.Ctx
import app.fonte.source.Links
import app.fonte.source.Sources
import app.fonte.transfer.Transfer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import java.io.IOException

/** The tracked apps: add, check, change, remove, import and export. */
class Library(private val store: Store, private val packages: Packages, private val ctx: Ctx) {
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()
    private val checkLock = Mutex()

    /**
     * Checks every app that [skip] does not leave out, [PARALLEL] at a time (one connection per host carries them).
     * Returns at once if a check runs. With [wait], runs after that check: an import adds apps that it does not have
     * (review T-M23).
     */
    suspend fun checkAll(skip: (TrackedApp) -> Boolean = { false }, wait: Boolean = false) {
        if (wait) checkLock.lock() else if (!checkLock.tryLock()) return
        _checking.value = true
        try {
            withContext(Dispatchers.IO) {
                val limit = Semaphore(PARALLEL)
                // A new order each time. With no token GitHub allows 60 requests an hour: in a fixed order the same
                // apps use them each time, and the apps after them never get a check.
                coroutineScope { store.apps.filterNot(skip).shuffled().map { app -> async { limit.withPermit { check(app.id) } } }.awaitAll() }
            }
        } finally {
            _checking.value = false
            checkLock.unlock()
        }
    }

    suspend fun check(id: String) = withContext(Dispatchers.IO) {
        val app = store.app(id) ?: return@withContext
        val now = System.currentTimeMillis()
        try {
            // A limit for the whole check: the index of a repo downloads with only a limit for a stall, and a slow
            // server must not hold the check of the other apps and the background job.
            val c = withTimeoutOrNull(CHECK_MS) { Sources.check(app, ctx) } ?: throw IOException("Timed out")
            Log.d(TAG, "Check ${app.id}: ${if (c is Check.Found) c.release?.tag ?: "no APK" else "not modified"}")
            when (c) {
                Check.Same -> store.updateApp(id) { it.copy(checkedAt = now, error = null, installError = installErrorAfter(it, it.latest)) }
                // Options changed during the check: the release was picked with the old ones (Review SOURCES-4).
                is Check.Found -> store.updateApp(id) { old ->
                    if (old.prerelease != app.prerelease || old.apkFilter != app.apkFilter) return@updateApp old.copy(checkedAt = now)
                    val it = old.copy(refusedTag = refusedAfter(old, c.release))
                    it.copy(
                        latest = c.release,
                        etag = c.etag.takeIf { c.release != null },
                        checkedAt = now,
                        error = if (c.release == null) noApk(it) else null,
                        installError = installErrorAfter(it, c.release),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "Check ${app.id} failed", e)
            store.updateApp(id) { it.copy(checkedAt = now, error = userText(e, "Check failed")) }
        }
    }

    sealed interface Added {
        data class App(val app: TrackedApp) : Added

        /** The link names an F-Droid repo but no app: the user chooses one of [apps], by name. */
        data class Choose(val apps: List<Choice>) : Added
    }

    /** An app of an F-Droid repo; [link] adds it. */
    @Immutable
    data class Choice(val link: String, val name: String, val packageName: String)

    /**
     * Resolves [link], reads its latest release, and adds the app. An app that is installed already is adopted.
     * [name] is the name from a repo index, until the app is installed.
     */
    suspend fun add(link: String, prerelease: Boolean, filter: String, name: String? = null): Added = withContext(Dispatchers.IO) {
        (Links.parse(link) as? Links.Parsed.Choose)?.let { repo ->
            val apps = choices(repo)
            return@withContext apps.singleOrNull()?.let { add(it.link, prerelease, filter, it.name) } ?: Added.Choose(apps)
        }
        val source = Sources.resolve(link, ctx)
        store.app(source.id)?.let { throw IOException("${it.name} is in the list already") }
        val draft = newApp(source, null, name, prerelease, filter, true, null)
        val found = Sources.check(draft, ctx) as? Check.Found
        val release = found?.release ?: throw IOException(noApk(draft))
        val app = draft.copy(latest = release, etag = found.etag, checkedAt = System.currentTimeMillis())
        store.update { d -> if (d.apps.any { it.id == app.id }) d else d.copy(apps = d.apps + app) }
        Added.App(app)
    }

    /** The apps in the signed index of [repo], by name. The index stays in the cache for the check that follows. */
    private suspend fun choices(repo: Links.Parsed.Choose): List<Choice> {
        val index = ctx.index.entry(repo.address, repo.key, repo.host)
        // A key that is no package name gives a link that names no app: add() would call itself until the stack
        // overflows (review T-H1).
        val apps = ctx.index.read(repo.address, index, repo.host) { RepoIndex.apps(it) }.filterKeys(Links::isPackageName)
        if (apps.isEmpty()) throw IOException("This repo has no apps")
        return apps.map { (pkg, name) -> Choice(repo.source(pkg).webUrl, name, pkg) }.sortedBy { it.name.lowercase() }
    }

    /** [manual]: how many of the [added] apps do not update themselves, because the file says so or Fonte cannot keep a rule of it. */
    data class Imported(val added: Int, val known: Int, val skipped: List<String>, val manual: Int = 0)

    /**
     * Adds the apps of an Obtainium or Fonte export. The callers check the new apps at once: each new host gets a
     * request then and at each interval (README Privacy). A source kind in the file makes any host a GitLab or Forgejo
     * source.
     */
    suspend fun import(text: String): Imported = withContext(Dispatchers.IO) {
        val entries = try {
            Transfer.parse(text)
        } catch (e: Exception) {
            throw IOException("Not an Obtainium or Fonte export", e)
        }
        // Review STORAGE-1: a bounded list, and a dedupe that is O(1) for each entry.
        if (entries.size > MAX_IMPORT_APPS) throw IOException("More than $MAX_IMPORT_APPS apps in this file")
        val seen = HashSet<String>()
        for (a in store.apps) {
            seen += a.id
            a.packageName?.let { seen += "pkg:$it" }
        }
        val added = ArrayList<TrackedApp>()
        val skipped = ArrayList<String>()
        var known = 0
        for (e in entries) {
            // No probe: only a link whose host or import hint names a supported kind gives a source.
            val source = e.source ?: (Links.parse(e.url, e.hint) as? Links.Parsed.Known)?.source.takeIf { !e.unsupported }
            if (source == null) {
                skipped += e.name ?: e.url
                continue
            }
            if (source.id in seen || e.packageName != null && "pkg:${e.packageName}" in seen) {
                known++
                continue
            }
            val app = newApp(source, e.packageName, e.name, e.prerelease, e.filter, e.autoUpdate, e.cert)
            added += app
            seen += app.id
            app.packageName?.let { seen += "pkg:$it" }
        }
        store.update { d -> d.copy(apps = d.apps + added.filter { a -> d.apps.none { it.id == a.id } }) }
        Imported(added.size, known, skipped, added.count { !it.autoUpdate })
    }

    fun export(): String = Transfer.export(store.apps)

    /** Fonte is always in its own list, so that it updates itself like the other apps. Adds it when it is not there. */
    fun addSelf() {
        if (store.apps.any { it.id == SELF.id || it.packageName == SELF_PACKAGE }) return
        val app = newApp(SELF, SELF_PACKAGE, null, false, "", true, null)
        store.update { d -> if (d.apps.any { it.id == app.id }) d else d.copy(apps = d.apps + app) }
    }

    /**
     * A new entry. An installed package is adopted: its label, and its signing certificate as the pin. The installed
     * certificate wins over a pin from an import file. A pin with no package name is not kept.
     */
    private fun newApp(
        source: Source,
        pkg: String?,
        name: String?,
        prerelease: Boolean,
        filter: String,
        autoUpdate: Boolean,
        cert: String?,
    ): TrackedApp {
        val packageName = pkg ?: source.packageName
        val installed = packageName?.let(packages::info)
        return TrackedApp(
            id = source.id,
            source = source,
            name = installed?.let { packages.label(it.pkg) } ?: name?.take(MAX_NAME) ?: defaultName(source),
            packageName = packageName,
            prerelease = prerelease,
            apkFilter = filter.trim(),
            autoUpdate = autoUpdate,
            cert = installed?.cert ?: cert?.takeIf { packageName != null },
            addedAt = System.currentTimeMillis(),
        )
    }

    /**
     * Changes the options. A change of release choice drops the release and the ETag, so that the check that follows
     * reads the list again. Until it succeeds, no release of the old choice can install (review T-M2).
     */
    suspend fun setOptions(id: String, prerelease: Boolean, filter: String, autoUpdate: Boolean) {
        val before = store.app(id) ?: return
        val reselect = before.prerelease != prerelease || before.apkFilter != filter.trim()
        store.updateApp(id) {
            val options = it.copy(prerelease = prerelease, apkFilter = filter.trim(), autoUpdate = autoUpdate)
            // The error too: "No APK" was the answer for the old choice.
            if (reselect) options.copy(latest = null, etag = null, error = null) else options
        }
        if (reselect) check(id)
    }

    fun remove(id: String) = store.update { d -> d.copy(apps = d.apps.filter { it.id != id }) }

    companion object {
        private const val TAG = "FonteLibrary"
        private const val PARALLEL = 8
        private const val CHECK_MS = 3 * 60_000L
        /** The start of [noApk]. */
        const val NO_APK = "No APK for this device"

        /**
         * Why a good check found no release, with the options of [app] that decide it: the user can change them. A
         * filter from an import file that Fonte uses only as plain text (see [Apks.usable]) is named as the cause.
         */
        fun noApk(app: TrackedApp): String = when {
            !Apks.usable(app.apkFilter) -> "$NO_APK: the name filter is not a regular expression that Fonte can use"
            else -> NO_APK + (if (app.apkFilter.isEmpty()) "" else " that matches the name filter") +
                " in the recent " + (if (app.prerelease) "" else "stable ") + "releases"
        }
        private const val LIMITED_FRESH_MS = 3600_000L
        private const val MAX_TEXT = 200
        private const val MAX_IMPORT_APPS = 1000

        /** The same limit as RepoIndex: a long name from a file makes the screens slow (Review STORAGE-3). */
        private const val MAX_NAME = 100

        /**
         * With no token, the automatic check when Fonte comes to the front leaves out GitHub apps checked in the last
         * hour: then each GitHub request, also a 304, uses 1 of 60 requests an hour. gitlab.com has the same limit, and
         * Fonte has no token for it. An app whose last check failed is not left out: the error can be gone.
         * Pull-to-refresh and the background job check all apps.
         */
        fun skipOnForeground(app: TrackedApp, hasToken: Boolean, now: Long): Boolean =
            (app.source.kind == SourceKind.GitHub && !hasToken || app.source.host == "gitlab.com") &&
                now - app.checkedAt < LIMITED_FRESH_MS && app.error?.startsWith(NO_APK) != false

        /**
         * The install error of [app] after a check that gave [latest]. An error that a new download can pass (no
         * network) goes. The reason of a refusal stays while [latest] is the refused release, so that the user can
         * read it (Review UIUX-1).
         */
        fun installErrorAfter(app: TrackedApp, latest: Release?): String? =
            app.installError.takeIf { latest != null && latest.tag == app.refusedTag }

        /**
         * The refused tag of [app] after a check that gave [latest]. A refusal is for the files of a release: other
         * files under the same tag (a corrected upload, or another choice after an option change) get a new try, and
         * each install gate runs on them again.
         */
        fun refusedAfter(app: TrackedApp, latest: Release?): String? = app.refusedTag.takeIf { latest?.assets == app.latest?.assets }

        /** Where Fonte publishes its releases, and the package of the release build. */
        val SELF = Source(SourceKind.GitHub, "github.com", "Turtlecute33/Fonte")
        const val SELF_PACKAGE = "app.fonte"

        fun isSelf(app: TrackedApp) = app.id == SELF.id

        /**
         * User text for an error: Fonte's own message (at most [MAX_TEXT] characters), one fixed text for parser errors
         * (org.json puts the whole input in its message), or [fallback].
         */
        fun userText(e: Throwable, fallback: String): String =
            if (e is JSONException) "The source sent an answer that Fonte cannot read"
            else e.message?.takeIf { it.isNotBlank() }?.take(MAX_TEXT) ?: fallback

        /** Repository name, or for F-Droid packages the last part of the package name ("org.schabi.newpipe" → "Newpipe"). */
        fun defaultName(source: Source): String =
            source.packageName?.substringAfterLast('.')?.replaceFirstChar { it.uppercase() } ?: source.defaultName
    }
}
