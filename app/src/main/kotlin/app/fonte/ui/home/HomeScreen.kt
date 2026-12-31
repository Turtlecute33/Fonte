package app.fonte.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fonte.Library
import app.fonte.Row
import app.fonte.app
import app.fonte.source.Links
import app.fonte.transfer.AddLink
import app.fonte.ui.AppIcon
import app.fonte.ui.GroupItem
import app.fonte.ui.IMPORT_TYPES
import app.fonte.ui.Icons
import app.fonte.ui.ItemRow
import app.fonte.ui.SectionTitle
import app.fonte.ui.TaskIndicator
import app.fonte.ui.confirm
import app.fonte.ui.importFile
import app.fonte.ui.nav.Navigator
import app.fonte.ui.nav.Route
import app.fonte.ui.taskText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(nav: Navigator) {
    val context = LocalContext.current
    val app = context.app
    val rows by app.rows.collectAsStateWithLifecycle()
    val checking by app.library.checking.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }
    var adding by rememberSaveable { mutableStateOf(false) }
    var request by rememberSaveable(stateSaver = RequestSaver) { mutableStateOf(AddLink.NONE) }
    var canInstall by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        canInstall = context.packageManager.canRequestPackageInstalls()
        onPauseOrDispose {}
    }
    LaunchedEffect(nav.request) {
        val asked = nav.request ?: return@LaunchedEffect
        app.ready.first { it }
        // An app that is in the list already: its page, where the user can install or update it.
        val known = (Links.parse(asked.link) as? Links.Parsed.Known)?.source?.id?.takeIf { app.store.app(it) != null }
        request = if (known == null) asked else AddLink.NONE
        adding = known == null
        known?.let { nav.go(Route.Detail(it)) }
        nav.request = null
    }
    LaunchedEffect(Unit) { app.installer.messages.collectLatest { snackbar.showSnackbar(it) } }

    /** Apps that the user added: Fonte's own entry does not count. */
    fun added() = app.store.apps.count { !Library.isSelf(it) }

    /** Offline: one message, not one error for each app (Review UIUX-9). */
    fun whenOnline(run: () -> Unit) {
        if (context.getSystemService(ConnectivityManager::class.java).activeNetwork == null) scope.launch { snackbar.showSnackbar("No network") } else run()
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun askNotifications() {
        if (app.store.settings.background &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val first = added() == 0
            val text = importFile(context, uri, app)
            // Before the message: it holds this coroutine for some seconds, and a tap on another screen ends it.
            if (first && added() > 0) askNotifications()
            snackbar.showSnackbar(text, duration = SnackbarDuration.Long)
        }
    }

    val (updates, installed, missing) = remember(rows) {
        Triple(rows.filter { it.update }, rows.filter { !it.update && it.installed != null }, rows.filter { it.installed == null })
    }
    val problems = remember(installed) { installed.count { it.app.problem != null } }
    // Only Fonte itself, with nothing to do: the start screen shows, with its import button.
    val empty = rows.all { Library.isSelf(it.app) && !it.update && it.task == null }
    val list = rememberLazyListState()
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    val bar = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val refresh = rememberPullToRefreshState()

    Scaffold(
        modifier = Modifier.nestedScroll(bar.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Fonte") },
                subtitle = {
                    Text(
                        when {
                            checking -> "Checking…"
                            empty -> "No apps"
                            updates.isNotEmpty() -> if (updates.size == 1) "1 update" else "${updates.size} updates"
                            // Not "Up to date" when a check or an install of an installed app failed.
                            problems > 0 -> if (problems == 1) "1 problem" else "$problems problems"
                            installed.isNotEmpty() -> "Up to date"
                            else -> if (rows.size == 1) "1 app" else "${rows.size} apps"
                        },
                        // Pull to refresh is only a gesture: TalkBack and Switch Access get the same check as an action.
                        // TalkBack reads the new text, so that the action has an answer.
                        modifier = Modifier.semantics {
                            liveRegion = LiveRegionMode.Polite
                            if (!checking) customActions = listOf(
                                CustomAccessibilityAction("Check for updates") { whenOnline { app.scope.launch { app.library.checkAll() } }; true },
                            )
                        },
                    )
                },
                actions = {
                    IconButton(onClick = { nav.go(Route.Settings) }) { Icon(Icons.Settings, contentDescription = "Settings") }
                },
                scrollBehavior = bar,
            )
        },
        floatingActionButton = {
            if (!empty) {
                ExtendedFloatingActionButton(
                    onClick = { adding = true },
                    expanded = atTop,
                    // The button clears the semantics of its text: the icon carries the name for TalkBack.
                    icon = { Icon(Icons.Add, contentDescription = "Add app") },
                    text = { Text("Add app") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // The bottom inset goes inside the list, so that the last app scrolls clear of the navigation bar.
        val dir = LocalLayoutDirection.current
        PullToRefreshBox(
            isRefreshing = checking,
            // The app scope: the check runs on when the screen goes or turns.
            onRefresh = { whenOnline { app.scope.launch { app.library.checkAll() } } },
            state = refresh,
            modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(), start = padding.calculateStartPadding(dir), end = padding.calculateEndPadding(dir)),
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(state = refresh, isRefreshing = checking, modifier = Modifier.align(Alignment.TopCenter))
            },
        ) {
            if (empty) {
                Empty(onAdd = { adding = true }, onImport = { importer.launch(IMPORT_TYPES) }, modifier = Modifier.padding(bottom = padding.calculateBottomPadding()))
            } else {
                LazyColumn(state = list, contentPadding = PaddingValues(bottom = 104.dp + padding.calculateBottomPadding()), modifier = Modifier.fillMaxSize()) {
                    // The list keeps its first visible item in view when items go in above it. At the top, stay at
                    // the top: the installed state arrives after the first layout, and an update moves its app up.
                    // This block runs again when the items change, before the list measures them.
                    Snapshot.withoutReadObservation {
                        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 && !list.isScrollInProgress) {
                            list.requestScrollToItem(0)
                        }
                    }
                    if (!canInstall) item(key = "permission") { InstallPermission(context) }
                    section("Updates", updates, nav) {
                        if (updates.any { it.task == null }) {
                            TextButton(onClick = {
                                whenOnline {
                                    haptic.confirm()
                                    // Fonte last: its install ends this process.
                                    updates.sortedBy { Library.isSelf(it.app) }.forEach { app.installer.start(it.app.id) }
                                }
                            }) { Text("Update all") }
                        }
                    }
                    section("Installed", installed, nav)
                    section("Not installed", missing, nav)
                }
            }
        }
    }

    if (adding) {
        AddSheet(
            initial = request,
            onDismiss = {
                adding = false
                request = AddLink.NONE
            },
            onAdded = { added ->
                adding = false
                request = AddLink.NONE
                scope.launch {
                    if (added() == 1) askNotifications()
                    if (withContext(Dispatchers.IO) { added.packageName?.let(app.packages::info) } == null) {
                        // Not installed: the row goes to the end of the list. Its page shows the version and the Install button.
                        nav.go(Route.Detail(added.id))
                    } else {
                        snackbar.showSnackbar("Added ${added.name}")
                    }
                }
            },
        )
    }
}

private fun LazyListScope.section(
    title: String,
    rows: List<Row>,
    nav: Navigator,
    action: @Composable RowScope.() -> Unit = {},
) {
    if (rows.isEmpty()) return
    item(key = "title:$title", contentType = "title") { SectionTitle(title, Modifier.animateItem(), action) }
    itemsIndexed(rows, key = { _, r -> r.app.id }, contentType = { _, _ -> "app" }) { i, row ->
        AppItem(row, i, rows.size, onOpen = { nav.go(Route.Detail(row.app.id)) }, modifier = Modifier.animateItem())
    }
}

@Composable
private fun AppItem(row: Row, index: Int, count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = row.app
    val task = row.task
    val installed = row.installed
    val latest = app.latest
    val subtitle = when {
        task != null -> taskText(context, task)
        // The last error shows before the update, so a refused install stays visible (Review UIUX-1).
        app.problem != null -> app.problem
        row.update && installed != null && latest != null -> "${installed.versionName} → ${latest.version}"
        installed != null -> installed.versionName
        latest != null -> latest.version
        else -> "Not checked yet"
    }
    val failed = task == null && app.problem != null
    GroupItem(index, count, modifier, onClick = onOpen) {
        ItemRow(
            title = app.name,
            subtitle = subtitle,
            leading = { AppIcon(app.packageName, installed?.versionCode, app.name, 44.dp) },
            subtitleColor = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            subtitleLines = 1,
            titleLines = 1,
        ) {
            Spacer(Modifier.width(12.dp))
            when {
                // A wait for install constraints or for the system prompt does not block a manual update (Review CRITIC-3).
                task?.busy == true -> TaskIndicator(task)
                // The name of the app in the description: a screen reader else reads the same "Update" for each row.
                row.update -> FilledTonalButton(
                    onClick = { haptic.confirm(); context.app.installer.start(app.id) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.semantics { contentDescription = "Update ${app.name}" },
                ) { Text("Update") }
                installed == null && latest != null -> OutlinedButton(
                    onClick = { haptic.confirm(); context.app.installer.start(app.id) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.semantics { contentDescription = "Install ${app.name}" },
                ) { Text("Install") }
            }
        }
    }
}

@Composable
private fun InstallPermission(context: Context) {
    GroupItem(0, 1, Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text("Allow Fonte to install apps", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Android needs your consent once. Without it, Fonte can check for updates but not install them.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text("Allow") }
        }
    }
}

@Composable
private fun Empty(onAdd: () -> Unit, onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(112.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialShapes.Cookie9Sided.toShape()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Download, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(28.dp))
        Text("No apps yet", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Add apps from GitHub, GitLab, Codeberg, Forgejo, F-Droid, IzzyOnDroid or other F-Droid repos. Fonte keeps them up to date.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        Button(onClick = onAdd, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Add app")
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onImport, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text("Import from Obtainium or Fonte", textAlign = TextAlign.Center)
        }
    }
}
