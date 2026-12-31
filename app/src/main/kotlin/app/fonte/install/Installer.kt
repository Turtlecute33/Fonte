package app.fonte.install

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.fonte.Library
import app.fonte.data.Asset
import app.fonte.data.Release
import app.fonte.data.Store
import app.fonte.data.TrackedApp
import app.fonte.net.Http
import app.fonte.work.DownloadJob
import app.fonte.work.Notifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.nio.channels.Channels
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Download, checks, install. Before a session opens, the APK must:
 * - match the SHA-256 digest that the source publishes (GitHub, or the signed index of another F-Droid repo);
 * - be a valid signed APK for this device's ABIs;
 * - have the package name the app had before;
 * - be signed with the pinned certificate (pinned at the first install or adoption; key rotation is followed);
 * - at a first install from F-Droid or IzzyOnDroid (nothing pinned yet), be in the repo's signed index.
 * [Gate] decides the last three, and if the version is newer than the installed one.
 *
 * Sessions ask for no user action and for update ownership: later updates of apps Fonte installed need no prompt,
 * unless the APK targets an old SDK (see setRequireUserAction), and other installers need the user's consent to update
 * an app whose first install came from Fonte. Android gives no ownership at an update. In the background the commit waits until the app
 * is not in use (Android 14 install constraints). The result arrives in [InstallReceiver].
 */
class Installer(
    private val context: Context,
    http: Lazy<Http>,
    private val index: RepoIndex,
    /** The GitHub token, read off the main thread: with it, GitHub APKs download through the API (private repositories). */
    private val githubToken: () -> String?,
    private val store: Store,
    private val packages: Packages,
    private val notifier: Notifier,
    private val scope: CoroutineScope,
) {
    sealed interface Task {
        /**
         * False while the task waits for something outside Fonte. The user can then start the install again, and the
         * new install takes the place of this one: a wait that never ends must not hold the app (or Fonte's own update).
         */
        val busy: Boolean get() = true

        /** A download: [total] is 0 when the length is not known. */
        sealed interface Progress : Task {
            val done: Long
            val total: Long
        }

        data class Downloading(override val done: Long, override val total: Long) : Progress

        /** A first install from [repo] downloads the repo's signed index. */
        data class Checking(val repo: String, override val done: Long, override val total: Long) : Progress
        data object Installing : Task

        /** Background install: written, waits until the app is not in use ([onWait]). */
        data object Waiting : Task {
            override val busy get() = false
        }

        /**
         * The system prompt for the install is open, or it opens when Fonte is in front the next time (notifications
         * off). It can go with no answer and no result: the user removes the
         * task from the recent apps, or a policy closes the prompt.
         */
        data object Asking : Task {
            override val busy get() = false
        }
    }

    private val _tasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    val tasks: StateFlow<Map<String, Task>> = _tasks.asStateFlow()

    private val _confirmations = Channel<Intent>(Channel.UNLIMITED)

    /** System install prompts for the visible activity to start. */
    val confirmations: Flow<Intent> = _confirmations.receiveAsFlow()

    /** Short messages for the snackbar. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** True while an activity of the app is started: prompts open at once instead of as notifications. */
    @Volatile var visible = false

    private val http: Http by http
    private val downloads = Semaphore(MAX_PARALLEL)
    private val installer get() = context.packageManager.packageInstaller
    /** Not in the cache: the system can empty that at low storage, also during a download. [cleanUp] deletes leftovers. */
    private val dir get() = File(context.noBackupFilesDir, "apk").apply { mkdirs() }

    /** The current session of each app. 0 while commit() gives up the older ones (review CRITIC-1). */
    private val sessions = ConcurrentHashMap<String, Int>()

    /**
     * Installs from the UI, in a [DownloadJob] when possible: then the download goes on when the user leaves Fonte.
     * A second tap while a task runs does nothing. A task that is not [Task.busy] gives way (review CRITIC-3).
     */
    fun start(appId: String) {
        if (_tasks.value[appId]?.busy == true) return
        val size = store.app(appId)?.latest?.assets?.firstOrNull()?.size ?: 0
        // schedule() makes binder calls: not on the main thread.
        scope.launch { if (!withContext(Dispatchers.IO) { DownloadJob.schedule(context, appId, size) }) install(appId, background = false) }
    }

    /**
     * Downloads, checks and commits the latest release of [appId]. True when the install was committed or nothing
     * was needed; false on an error (stored in the app's install error), or when a background install may not go on.
     */
    suspend fun install(appId: String, background: Boolean): Boolean {
        synchronized(_tasks) {
            if (_tasks.value[appId].let { it != null && (background || it.busy) }) return true
            _tasks.update { it + (appId to Task.Downloading(0, 0)) }
            // From now on the result of an older session is not for this task ([onStatus]).
            sessions[appId] = 0
        }
        val file = File(dir, "${Packages.sha256(appId.toByteArray()).take(16)}.apk")
        var committed = false
        return try {
            withContext(Dispatchers.IO) { run(appId, file, background).also { committed = it == true } } != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Install failed: ${e.javaClass.simpleName}")
            val text = Library.userText(e, "Install failed")
            store.updateApp(appId) { it.copy(installError = text) }
            if (!background) messages.tryEmit("${store.app(appId)?.name ?: "App"}: $text")
            false
        } finally {
            file.delete()
            if (!committed) {
                // Only the 0 of this run: a later failure of an older session that still waits must count again.
                sessions.remove(appId, 0)
                clear(appId)
            }
        }
    }

    /**
     * True when a session was committed; its result clears the task. False when nothing was needed. Null when a
     * background install may not go on ([mayInstall]): the update stays for the user.
     */
    private suspend fun run(appId: String, file: File, background: Boolean): Boolean? {
        val app = store.app(appId) ?: return false
        // A session from an earlier process still waits until the app is not in use: no second download. Its wait
        // ends with a commit, or [onWait] gives it up.
        if (background && app.packageName != null && sessionWaits(app.packageName)) return false
        val release = app.latest ?: throw IOException("No release to install")
        // The system stops the background job after some minutes. A download that needs longer would start again at
        // each run and keep the apps after it, Fonte too, from their updates. Such a release is for the user to
        // install: that job has a much higher limit.
        val archive = if (!background) fetch(appId, release, file) else withTimeoutOrNull(BACKGROUND_MS) { fetch(appId, release, file) } ?: run {
            refuse(appId, release.tag)
            throw IOException("The download is too slow for a background update")
        }

        val pkg = archive.packageName
        val installed = packages.info(pkg)
        val kind = app.source.kind
        val decision = Gate.decide(app, archive, installed) {
            val digests = index.apkDigests(kind, pkg, progress(appId, 0) { done, total -> Task.Checking(kind.label, done, total) })
            _tasks.update { it + (appId to Task.Installing) }
            digests
        }
        val newPin = when (decision) {
            is Gate.Decision.Refuse -> {
                refuse(appId, release.tag)
                throw IOException(decision.reason)
            }
            is Gate.Decision.UpToDate -> {
                // Remember the release, so that it does not count as an update again.
                val label = packages.label(pkg)
                record(appId, pkg, release.tag, installed?.versionCode, decision.pin, label)
                if (!background) messages.tryEmit("${label ?: app.name} is up to date")
                return false
            }
            // The pin follows a key rotation: from now on the new certificate is the one to match.
            is Gate.Decision.Install -> decision.pin
        }
        // Only the installer of record or the update owner may wait until the app is not in use. Other apps need
        // the user anyway: their prompt goes out as a notification at once.
        val own = context.packageName
        val waits = background && installed != null && (installed.installer == own || installed.updateOwner == own)
        // Installing Fonte itself ends this process: the other downloads and installs go first.
        if (pkg == own) _tasks.first { t -> t.none { (id, task) -> id != appId && task.busy } }
        // Removed from the list during the download: nothing installs. In the background the rule is the one at the end
        // of a wait ([onWait], review T-M1), and an app that the user uninstalled gets no install prompt.
        val entry = store.app(appId) ?: return false
        if (background && installed == null) return false
        if (background && !mayInstall(entry, release.tag)) return null
        // Before the commit: its result may arrive at once and clear the task. Not Waiting yet: a manual install can
        // take the place of a task that waits, and it would write the file that commit() copies into the session.
        _tasks.update { it + (appId to Task.Installing) }
        val sessionId = commit(file, archive, release.tag, appId, newPin, background, waits)
        Log.i(TAG, "Committed session $sessionId for $pkg ${archive.versionName}")
        return true
    }

    /** May release [tag] of [app] still install in the background? The user can change this during a download or a wait. */
    private fun mayInstall(app: TrackedApp, tag: String) =
        app.autoUpdate && store.settings.background && store.settings.autoInstall && app.latest?.tag == tag

    /**
     * Downloads the first candidate APK that fits this device and reads it. Code hosts: the first [MAX_TRIES] ranked
     * APKs, so that a hostile release cannot cause many downloads (review SOURCES-10).
     */
    private suspend fun fetch(appId: String, release: Release, file: File): Archive {
        val expected = store.app(appId)?.packageName
        var other: Archive? = null
        val candidates = if (release.assets.size > 1 && release.code != null) byAbi(release.assets) else release.assets.take(MAX_TRIES)
        for (asset in candidates) {
            // The API URL needs the token; it works for private repositories, the browser URL does not.
            val api = asset.api?.takeIf { runCatching { URI(it).host }.getOrNull() == GITHUB_API }
            val auth = api?.let { a -> githubToken()?.let { a to it } }
            val url = auth?.first ?: asset.url
            val headers = auth?.let { mapOf("Accept" to "application/octet-stream", Http.AUTHORIZATION to "Bearer ${it.second}") }.orEmpty()
            val d = downloads.withPermit {
                _tasks.update { it + (appId to Task.Downloading(0, asset.size)) }
                http.download(url, file, MAX_APK, headers, progress(appId, asset.size) { done, total -> Task.Downloading(done, total) })
            }
            // A new download of this release fails in the same way: background runs do not repeat it (review T-M11).
            if (asset.sha256 != null && !asset.sha256.equals(d.sha256, ignoreCase = true)) {
                refuse(appId, release.tag)
                throw IOException("Refused: the download does not match the published SHA-256")
            }
            _tasks.update { it + (appId to Task.Installing) }
            // Both calls parse the file in this process, before the pin check. A hostile APK can make them throw, also
            // an Error: a signing block or a ZIP directory that is larger than the heap. Such a file is refused like each
            // other bad APK, so that it cannot end the process at each background run.
            val (archive, fits) = runCatching { read(file, d.sha256)?.let { it to fits(file) } }.getOrNull() ?: run {
                refuse(appId, release.tag)
                // Android gives no reason: it also cannot read an APK for a newer Android version.
                throw IOException("The APK is not valid, or it needs a newer Android version")
            }
            // Another package next to the one of this app ("-stable" next to "-preview"): the next file can be the right one.
            if (fits && (expected == null || archive.packageName == expected)) return archive
            if (fits && other == null) other = archive
        }
        // No file has the package: [Gate] refuses this one, and its text names both packages.
        other?.let { return it }
        if (release.assets.isEmpty()) throw IOException("No APK to install")
        refuse(appId, release.tag)
        throw IOException("No build for this device's processor (${Build.SUPPORTED_ABIS.first()})")
    }

    /**
     * A new download of [tag] would fail in the same way, or it is too slow for the background job (one slow network
     * then costs the silent install of this release; the other choice is the same part of a download at each run).
     * Background runs do not download it again (review CRITIC-2); a manual install still can. The reason stays on the
     * entry until then.
     */
    private fun refuse(appId: String, tag: String?) = store.updateApp(appId) { it.copy(refusedTag = tag) }

    /**
     * A download callback that sets [appId]'s task to [task] once per percent (or per MB without a size): the list
     * redraws no more often than that. [size] is the length when the server does not tell it.
     */
    private fun progress(appId: String, size: Long, task: (done: Long, total: Long) -> Task): (Long, Long) -> Unit {
        var shown = -1L
        return { done, total ->
            val s = if (total > 0) total else size
            val step = if (s > 0) done * 100 / s else done shr 20
            if (step != shown) {
                shown = step
                _tasks.update { if (appId in it) it + (appId to task(done, s)) else it }
            }
        }
    }

    /**
     * F-Droid lists one version code per ABI build. Reads the end of each file (a few hundred KB; up to [TAIL] times 8
     * for an app with a large ZIP directory) to see which ABIs it carries, and orders the builds: this device's main
     * ABI, then no native code, then a build that no probe could read, then other ABIs it runs. A build that is not
     * known comes before one that is known to be second best: a wrong guess costs one download, because [fits] sends
     * the install on to the next build. Empty when each probe shows only other ABIs: then nothing downloads (review
     * INSTALL-3).
     */
    private suspend fun byAbi(assets: List<Asset>): List<Asset> = coroutineScope {
        val abis = Build.SUPPORTED_ABIS.toList()
        val probed = assets.map { a ->
            async {
                val found = runCatching {
                    listOf(TAIL, TAIL shl 3).firstNotNullOfOrNull { tail ->
                        val r = http.get(a.url, mapOf("Range" to "bytes=-$tail"), maxBytes = tail + 1024)
                        if (r.code == 206) ZipAbis.fromTail(r.body, ZipAbis.totalFromContentRange(r.header("Content-Range")) ?: -1) else null
                    }
                }.getOrNull()
                a to found
            }
        }.awaitAll()
        probed.mapNotNull { (a, found) ->
            val rank = when {
                found == null -> 2
                found.isEmpty() -> 1
                abis.first() in found -> 0
                found.any { it in abis } -> 3
                else -> return@mapNotNull null
            }
            a to rank
        }.sortedBy { it.second }.map { it.first }
    }

    private fun read(file: File, sha256: String): Archive? {
        val pi = context.packageManager.getPackageArchiveInfo(
            file.path,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
        ) ?: return null
        val si = pi.signingInfo ?: return null
        val current = Packages.current(si)
        if (current.isEmpty()) return null
        return Archive(pi.packageName, pi.longVersionCode, pi.versionName.orEmpty(), current, Packages.lineage(si), sha256)
    }

    /** True when the APK has no native code, or native code for one of this device's ABIs. */
    private fun fits(file: File): Boolean = ZipFile(file).use { zip ->
        val abis = zip.entries().asSequence().mapNotNull { ZipAbis.abi(it.name) }.toSet()
        abis.isEmpty() || abis.any { it in Build.SUPPORTED_ABIS }
    }

    /**
     * True when a session for [pkg] can still wait for install constraints: it is not committed, a wait ends some hours
     * before [SESSION_MS], and a reboot ends each wait. Another session is one that a stopped process or an install prompt
     * with no answer left behind; [commit] gives it up.
     */
    private fun sessionWaits(pkg: String): Boolean {
        val now = System.currentTimeMillis()
        val limit = minOf(SESSION_MS, SystemClock.elapsedRealtime())
        return installer.mySessions.any { it.appPackageName == pkg && !it.isCommitted && now - it.createdMillis < limit }
    }

    private fun commit(file: File, archive: Archive, tag: String, appId: String, pin: String, background: Boolean, waits: Boolean): Int {
        val pi = installer
        // An older session for this app (a background install that still waits) gives way to this one.
        sessions[appId] = 0
        pi.mySessions.filter { it.appPackageName == archive.packageName }.forEach { runCatching { pi.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(archive.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            setRequestUpdateOwnership(true)
            // An app that the user disabled stays disabled: without this, each install turns it on again.
            setApplicationEnabledSettingPersistent()
        }
        val id = pi.createSession(params)
        sessions[appId] = id
        try {
            pi.openSession(id).use { session ->
                val size = file.length()
                FileInputStream(file).channel.use { input ->
                    session.openWrite("base.apk", 0, size).use { out ->
                        // A kernel copy (sendfile) when the session hands out a file descriptor.
                        val target = (out as? FileOutputStream)?.channel ?: Channels.newChannel(out)
                        var done = 0L
                        while (done < size) done += input.transferTo(done, size - done, target)
                        session.fsync(out)
                    }
                }
                if (!waits) session.commit(sender(id, null, appId, tag, archive.versionCode, archive.versionName, pin, background))
            }
            // The system holds the callback, so the wait also ends well after this process ends. Not
            // commitSessionAfterInstallConstraintsAreMet: it waits in this process, and all its waits share one
            // callback, so the first app that is not in use commits each waiting session (review T-M29).
            if (waits) {
                val constraints = PackageInstaller.InstallConstraints.Builder()
                    .setAppNotForegroundRequired()
                    .setAppNotInteractingRequired()
                    .build()
                val callback = sender(id, ACTION_WAIT, appId, tag, archive.versionCode, archive.versionName, pin, background)
                // The file is in the session now. Before the call: its callback can come at once.
                _tasks.update { it + (appId to Task.Waiting) }
                pi.waitForInstallConstraints(listOf(archive.packageName), constraints, callback, WAIT_MS)
            }
        } catch (e: Exception) {
            runCatching { pi.abandonSession(id) }
            throw e
        }
        return id
    }

    /**
     * The callback to [InstallReceiver] for [sessionId]: its result, or with [ACTION_WAIT] the end of the wait for
     * install constraints. The action makes the two separate PendingIntents.
     */
    private fun sender(sessionId: Int, action: String?, appId: String, tag: String, code: Long, name: String, pin: String, background: Boolean): IntentSender {
        val intent = Intent(context, InstallReceiver::class.java)
            .setAction(action)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId)
            .putExtra(EXTRA_APP, appId)
            .putExtra(EXTRA_TAG, tag)
            .putExtra(EXTRA_CODE, code)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_CERT, pin)
            .putExtra(EXTRA_BACKGROUND, background)
        // Mutable: the system adds the status extras. Explicit, so no other app can receive it.
        return PendingIntent.getBroadcast(context, sessionId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender
    }

    /** A session result, or the end of a wait, from [InstallReceiver]. */
    suspend fun onStatus(intent: Intent) {
        if (intent.action == ACTION_WAIT) return onWait(intent)
        val appId = intent.getStringExtra(EXTRA_APP) ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val background = intent.getBooleanExtra(EXTRA_BACKGROUND, false)
        store.awaitLoaded()
        val name = store.app(appId)?.name ?: "App"
        // An older session that a new install of the app will give up in its commit(): the task is of the new install.
        val older = sessions[appId].let { it != null && it != sessionId }
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The new install asks by itself.
                if (older) return
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                if (!withContext(Dispatchers.IO) { isSystemActivity(confirm) }) return
                // With notifications off, the prompt of an install that the user started waits for the next time that
                // Fonte is in front: else the install would end with no trace.
                if (visible || !background && !notifier.enabled) {
                    watchSessions()
                    _tasks.update { it + (appId to Task.Asking) }
                    _confirmations.trySend(confirm)
                } else {
                    // The session waits for the user's tap on the notification; the list shows the update meanwhile.
                    clear(appId)
                    refuse(appId, intent.getStringExtra(EXTRA_TAG))
                    notifier.confirm(sessionId, name, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                notifier.cancelConfirm(sessionId)
                val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME)
                val info = pkg?.let { withContext(Dispatchers.IO) { packages.refresh(it) } }
                val label = pkg?.let { withContext(Dispatchers.IO) { packages.label(it) } }
                record(
                    appId,
                    pkg,
                    intent.getStringExtra(EXTRA_TAG),
                    intent.getLongExtra(EXTRA_CODE, 0).takeIf { it > 0 } ?: info?.versionCode,
                    intent.getStringExtra(EXTRA_CERT),
                    label,
                )
                clear(appId)
                if (background) notifier.installed(appId, name, info?.versionName)
            }
            else -> {
                notifier.cancelConfirm(sessionId)
                if (older) return
                // The user said no in the system prompt: no second dialog.
                val asked = _tasks.value[appId] is Task.Asking
                clear(appId)
                // The user said no, or a background install waited too long: not an error. But the system also says
                // "aborted" when its app verification blocks the APK: that is a refusal, and the user must see it.
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                val blocked = status == PackageInstaller.STATUS_FAILURE_ABORTED && message?.startsWith(VERIFICATION) == true
                if (!blocked && (status == PackageInstaller.STATUS_FAILURE_ABORTED || status == PackageInstaller.STATUS_FAILURE_TIMEOUT)) return
                val text = failure(status, message)
                // The system refused the APK: background runs do not download this release again, and their
                // notification names the app.
                val tag = intent.getStringExtra(EXTRA_TAG)
                store.updateApp(appId) { it.copy(installError = text, refusedTag = tag) }
                if (!visible) return
                // Developer verification: the system has a screen that tells the reason and what the user can do.
                val why = if (blocked && !background && !asked) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else null
                if (why != null && withContext(Dispatchers.IO) { isSystemActivity(why) }) _confirmations.trySend(why)
                else messages.tryEmit("$name: $text")
            }
        }
    }

    /**
     * A wait for install constraints ended: commits the session when the app is not in use, is still in the list, is
     * still installed with an older version, and may still update in the background, and the session is of the latest
     * release. A removal, a settings change or a newer release after the download stops it (review T-M1). Else the session goes; after a wait with the app in
     * use to its end, the release is also refused for background runs. A session that a newer install gave up
     * ([commit]) is gone already: nothing changes then.
     */
    private suspend fun onWait(intent: Intent) {
        val appId = intent.getStringExtra(EXTRA_APP) ?: return
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val met = intent.getParcelableExtra(PackageInstaller.EXTRA_INSTALL_CONSTRAINTS_RESULT, PackageInstaller.InstallConstraintsResult::class.java)
            ?.areAllConstraintsSatisfied() == true
        store.awaitLoaded()
        val app = store.app(appId)
        val tag = intent.getStringExtra(EXTRA_TAG).orEmpty()
        val allowed = app != null && mayInstall(app, tag)
        val committed = withContext(Dispatchers.IO) {
            val pi = installer
            // Gone: a newer install gave it up, and the task is of that install.
            val session = pi.getSessionInfo(sessionId) ?: return@withContext null
            val code = intent.getLongExtra(EXTRA_CODE, 0)
            val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
            val pin = intent.getStringExtra(EXTRA_CERT).orEmpty()
            // The version gate again: the wait can be a day long. An app that was removed in that time gets no
            // install prompt, and one that another installer updated is not installed a second time.
            val older = session.appPackageName?.let(packages::info)?.let { Gate.newer(code, name, it) } == true
            val ok = met && allowed && older && runCatching {
                pi.openSession(sessionId).use { it.commit(sender(sessionId, null, appId, tag, code, name, pin, background = true)) }
            }.onFailure { Log.w(TAG, "Commit after the wait failed: ${it.javaClass.simpleName}") }.isSuccess
            if (!ok) runCatching { pi.abandonSession(sessionId) }
            ok
        } ?: return
        Log.i(TAG, "Wait of session $sessionId ended: met $met, allowed $allowed, committed $committed")
        // The app was in use for the whole wait (an app with a foreground service always is). Background runs do not
        // download this release again; the next one lists it as an update for the user to install.
        if (!met && allowed) refuse(appId, tag)
        if (!committed && _tasks.value[appId] is Task.Waiting) clear(appId)
    }

    private fun record(appId: String, pkg: String?, tag: String?, code: Long?, cert: String?, label: String?) =
        store.updateApp(appId) {
            it.copy(
                packageName = pkg ?: it.packageName,
                installedTag = tag ?: it.installedTag,
                installedCode = code ?: it.installedCode,
                cert = cert ?: it.cert,
                name = label ?: it.name,
                error = null,
                installError = null,
            )
        }

    private fun clear(appId: String) = _tasks.update { it - appId }

    private var watching = false

    /**
     * After the user accepts the system prompt, the system installs the app, which can take some seconds. The
     * session is active again then: the task changes from [Task.Asking] to [Task.Installing], so that a second tap
     * does not start the install again. A prompt that goes with no answer stays [Task.Asking]. Call on the main thread.
     */
    private fun watchSessions() {
        if (watching) return
        watching = true
        installer.registerSessionCallback(object : PackageInstaller.SessionCallback() {
            override fun onActiveChanged(sessionId: Int, active: Boolean) {
                val appId = sessions.entries.firstOrNull { it.value == sessionId }?.key
                Log.d(TAG, "Session $sessionId active: $active")
                if (active && appId != null) _tasks.update { if (it[appId] is Task.Asking) it + (appId to Task.Installing) else it }
            }

            override fun onCreated(sessionId: Int) = Unit
            override fun onBadgingChanged(sessionId: Int) = Unit
            override fun onProgressChanged(sessionId: Int, progress: Float) = Unit
            override fun onFinished(sessionId: Int, success: Boolean) = Unit
        })
    }

    /**
     * The install prompt must be a system activity: the intent comes from the system, but check before starting it.
     * A binder call: off the main thread.
     */
    private fun isSystemActivity(intent: Intent): Boolean {
        val info = context.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0)) ?: return false
        return info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    /** Removes APKs that a killed process left behind, and the indexes of the last run. */
    fun cleanUp() {
        dir.listFiles()?.forEach { it.delete() }
        index.clear()
    }

    private fun failure(status: Int, message: String?): String = when (status) {
        // True also when the user said no to an install that the verification could not check.
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The app verification of the system did not pass"
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Blocked by the system"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Conflicts with the installed app (other signing key?)"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Not compatible with this device"
        PackageInstaller.STATUS_FAILURE_INVALID -> "Invalid APK"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough storage"
        else -> message?.takeIf { it.isNotBlank() } ?: "Install failed"
    }

    companion object {
        private const val TAG = "FonteInstaller"
        private const val MAX_PARALLEL = 3
        private const val MAX_TRIES = 3
        private const val MAX_APK = 2L shl 30
        private const val TAIL = 256 shl 10
        private const val SESSION_MS = 24 * 3600_000L
        /** The timer of the system stops in deep sleep: a margin, so that a wait ends before [sessionWaits] gives it up. */
        private const val WAIT_MS = SESSION_MS - 6 * 3600_000L
        private const val BACKGROUND_MS = 6 * 60_000L
        private const val GITHUB_API = "api.github.com"

        /** The start of the status message when the package verifier or the developer verification refuses an APK. */
        private const val VERIFICATION = "INSTALL_FAILED_VERIFICATION"
        const val ACTION_WAIT = "app.fonte.action.WAIT"
        const val EXTRA_APP = "app.fonte.extra.APP"
        const val EXTRA_TAG = "app.fonte.extra.TAG"
        const val EXTRA_CODE = "app.fonte.extra.CODE"
        const val EXTRA_NAME = "app.fonte.extra.NAME"
        const val EXTRA_CERT = "app.fonte.extra.CERT"
        const val EXTRA_BACKGROUND = "app.fonte.extra.BACKGROUND"
    }
}
