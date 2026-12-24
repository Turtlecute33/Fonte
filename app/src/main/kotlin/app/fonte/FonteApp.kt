package app.fonte

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StrictMode
import androidx.compose.runtime.Immutable
import app.fonte.data.Store
import app.fonte.data.Token
import app.fonte.data.TrackedApp
import app.fonte.data.Vault
import app.fonte.install.Installer
import app.fonte.install.Packages
import app.fonte.install.RepoIndex
import app.fonte.net.Http
import app.fonte.source.Ctx
import app.fonte.source.Versions
import app.fonte.work.Notifier
import app.fonte.work.UpdateJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * One row of the app list: the tracked app, its installed state, and a running install.
 * Immutable: no list in it changes after it is built, so Compose skips the rows that did not change.
 */
@Immutable
data class Row(val app: TrackedApp, val installed: Packages.Info?, val task: Installer.Task?) {
    val update: Boolean = installed != null && Versions.hasUpdate(app, installed.versionCode, installed.versionName)
}

/** App-wide objects. Heavy parts (the HTTP engine, the Keystore) start on first use, off the main thread. */
class FonteApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
        private set
    lateinit var token: Token
        private set
    lateinit var packages: Packages
        private set
    lateinit var notifier: Notifier
        private set
    lateinit var installer: Installer
        private set
    lateinit var library: Library
        private set
    lateinit var rows: StateFlow<List<Row>>
        private set

    private val _ready = MutableStateFlow(false)

    /** True after the list is read; the splash screen stays until then. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    override fun onCreate() {
        if (BuildConfig.DEBUG) enableStrictMode()
        super.onCreate()
        store = Store(filesDir, scope)
        token = Token(filesDir, Vault())
        packages = Packages(this)
        notifier = Notifier(this)
        // Built on first use, off the main thread: the engine loads the platform's network stack.
        val http = lazy { Http(this) }
        // One cache for checks and installs: a check of a repo leaves its index there for the install.
        val index = RepoIndex(http, File(cacheDir, "index"))
        val ctx = Ctx(http, token::toSend, Build.SUPPORTED_ABIS.toList(), index, token::refuse)
        installer = Installer(this, http, index, token::toSend, store, packages, notifier, scope)
        library = Library(store, packages, ctx)
        // Off the main thread: each check result and each download step builds and sorts the list again.
        rows = combine(store.state, packages.installed, installer.tasks) { data, installed, tasks ->
            data.apps.map { Row(it, it.packageName?.let(installed::get), tasks[it.id]) }
                .sortedWith(compareBy<Row>({ !it.update }, { it.installed == null }, { it.app.name.lowercase() }))
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

        scope.launch(Dispatchers.IO) {
            // Before the load: each install waits for the load, so this cannot delete a new download.
            installer.cleanUp()
            store.load()
            library.addSelf()
            val tracked = trackedPackages().toSet()
            packages.refresh(tracked)
            _ready.value = true
            // A new or removed app: read the installed packages again. The set that was just read does not count.
            launch {
                store.state.map { d -> d.apps.mapNotNull { it.packageName }.toSet() }.distinctUntilChanged().dropWhile { it == tracked }
                    .collect { packages.refresh(it) }
            }
            notifier.setUp()
            // An "updates" notification of an earlier process can be old: the apps were updated or removed since.
            // The collector below sees only changes after this start.
            notifier.refreshUpdates(
                store.apps.filter { a -> a.packageName?.let(packages.installed.value::get)?.let { Versions.hasUpdate(a, it.versionCode, it.versionName) } == true }.map { it.name },
            )
            UpdateJob.schedule(this@FonteApp, store.settings, replace = false)
        }
        // The loaded settings are not a change: a replace moves the next check and stops a running job. So only the
        // settings that the job uses count (review CRITIC-4).
        scope.launch {
            store.awaitLoaded()
            store.state.map { it.settings.background to it.settings.intervalHours }.distinctUntilChanged().drop(1)
                .collect { UpdateJob.schedule(this@FonteApp, store.settings, replace = true) }
        }
        // The updates notification follows the list: an update that the user installs in the app leaves it.
        // Only changes after the start count: the first list can come before the installed versions.
        scope.launch {
            ready.first { it }
            rows.map { r -> r.filter { it.update && (it.task == null || it.task is Installer.Task.Asking) }.map { it.app.name } }
                .distinctUntilChanged().drop(1).collect(notifier::refreshUpdates)
        }
        listenToPackages()
    }

    private fun trackedPackages() = store.apps.mapNotNull { it.packageName }

    /** Debug builds log disk and network work on the main thread, leaks and unsafe intents. */
    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
    }

    /** Installs and removals by anyone (the user, another store) change the list at once. */
    private fun listenToPackages() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            // Not "fully removed": an uninstall that keeps the app's data does not send it.
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // An update also sends "removed": the "replaced" that follows reads the new version.
                if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val pkg = intent.data?.schemeSpecificPart ?: return
                if (pkg in trackedPackages()) scope.launch(Dispatchers.IO) { packages.refresh(pkg) }
            }
        }
        registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
    }

    private var started = 0

    /** An activity came to the front: show the installed state as it is now, and check if the last check is old. */
    fun onForeground() {
        // A count, not a flag: a shared link starts a second activity in the sender's task, and its stop must not
        // hide this one (Review STORAGE-2).
        installer.visible = ++started > 0
        scope.launch {
            // After the start: its read of the installed packages is new, so this one is skipped.
            ready.first { it }
            val online = withContext(Dispatchers.IO) {
                packages.refreshIfOld(trackedPackages())
                // The first read is a Keystore operation that the first frame does not need. A token file that cannot
                // be read shows as not set before the first check (Review STORAGE-4).
                token.get()
                getSystemService(ConnectivityManager::class.java).activeNetwork != null
            }
            // With no network, a check puts the same error on each app and counts as a new check.
            if (!online) return@launch
            val now = System.currentTimeMillis()
            val hasToken = token.isSet.value && !token.refused.value
            val skip = { a: TrackedApp -> Library.skipOnForeground(a, hasToken, now) }
            // Only the apps that this check reads count for the age: a skipped app does not start a check of the others.
            val oldest = store.apps.filterNot(skip).minOfOrNull { it.checkedAt } ?: return@launch
            if (now - oldest > STALE_MS) library.checkAll(skip)
        }
    }

    fun onBackground() {
        installer.visible = --started > 0
    }

    /**
     * The periodic job: check, install what may install itself, and notify about the rest. On a metered network with
     * [Settings.unmeteredOnly][app.fonte.data.Settings.unmeteredOnly], nothing downloads: a later run installs.
     */
    suspend fun runBackground() {
        store.awaitLoaded()
        library.checkAll()
        // The checks go on without a refused token, so only this notice tells the user. One notice for each token:
        // a notice that the user removed does not come back.
        if (withContext(Dispatchers.IO) { token.takeNotice() }) notifier.tokenRefused(true)
        val updates = withContext(Dispatchers.IO) { store.apps.filter(::hasUpdate) }
            .sortedBy { it.packageName == packageName } // Last: the install of Fonte itself ends this process.
        val left = updates.toMutableList()
        try {
            for (a in updates) {
                // The settings, the entry, the installed version and the network as they are before each install: the
                // user can turn installs off, remove an app or update it while an earlier app installs (review T-M1),
                // and the phone can leave the Wi-Fi. A release that a background install refused or sent to the user
                // does not download again (review CRITIC-2).
                val s = store.settings
                val app = store.app(a.id)?.takeIf { withContext(Dispatchers.IO) { hasUpdate(it) } }
                if (app == null) {
                    left -= a
                    continue
                }
                // An install that waits for the user's answer to the system is not done: the notice still names the app.
                val install = s.autoInstall && app.autoUpdate && app.latest?.tag != app.refusedTag &&
                    installer.tasks.value[app.id] !is Installer.Task.Asking &&
                    (!s.unmeteredOnly || withContext(Dispatchers.IO) { unmetered() })
                if (install && installer.install(app.id, background = true)) left -= a
            }
        } finally {
            // Also when the system stops the job during a download: the user still learns of the other updates.
            notifier.updatesAvailable(left.map { it.name })
        }
    }

    private fun hasUpdate(app: TrackedApp): Boolean {
        val info = app.packageName?.let(packages::info) ?: return false
        return Versions.hasUpdate(app, info.versionCode, info.versionName)
    }

    /** The default network, which carries the downloads, as it is now: not the one that the job had at its start. */
    private fun unmetered(): Boolean = getSystemService(ConnectivityManager::class.java).let { cm ->
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private companion object {
        const val STALE_MS = 30 * 60_000L
    }
}

val Context.app: FonteApp get() = applicationContext as FonteApp
