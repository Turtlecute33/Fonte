package app.fonte.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fonte.BuildConfig
import app.fonte.Library
import app.fonte.app
import app.fonte.data.Settings
import app.fonte.ui.Bar
import app.fonte.ui.DONATE_URL
import app.fonte.ui.GroupItem
import app.fonte.ui.IMPORT_TYPES
import app.fonte.ui.ItemRow
import app.fonte.ui.SectionTitle
import app.fonte.ui.SwitchItem
import app.fonte.ui.importFile
import app.fonte.ui.nav.Navigator
import app.fonte.ui.openLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@Composable
fun SettingsScreen(nav: Navigator) {
    val context = LocalContext.current
    val app = context.app
    val data by app.store.state.collectAsStateWithLifecycle()
    val tokenSet by app.token.isSet.collectAsStateWithLifecycle()
    val tokenRefused by app.token.refused.collectAsStateWithLifecycle()
    val s = data.settings
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var editingToken by rememberSaveable { mutableStateOf(false) }
    fun set(change: (Settings) -> Settings) = app.store.updateSettings(change)

    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    // A provider can return no stream; that is a failure, not an empty success.
                    val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open the file")
                    out.use { it.write(app.library.export().toByteArray()) }
                }
                app.store.apps.size.let { if (it == 1) "Exported 1 app" else "Exported $it apps" }
            } catch (e: Exception) {
                Library.userText(e, "Export failed")
            }
            snackbar.showSnackbar(text)
        }
    }
    /** Without the permission, the "Tap to install" and "updates" notifications of the background check never show. */
    fun askNotifications() {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val before = app.store.apps.size
            val text = importFile(context, uri, app)
            // An import here is the only way to add apps that did not ask before.
            if (app.store.apps.size > before && app.store.settings.background) askNotifications()
            snackbar.showSnackbar(text, duration = SnackbarDuration.Long)
        }
    }

    Scaffold(topBar = { Bar("Settings", onBack = nav::back) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        // The bottom inset goes inside the scroll, so that the last item scrolls clear of the navigation bar.
        val dir = LocalLayoutDirection.current
        Column(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(), start = padding.calculateStartPadding(dir), end = padding.calculateEndPadding(dir))
                .verticalScroll(rememberScrollState()).padding(bottom = 32.dp + padding.calculateBottomPadding()),
        ) {
            SectionTitle("Updates")
            val count = if (s.background) 3 else 1
            SwitchItem(0, count, "Check in the background", s.background, { v ->
                set { it.copy(background = v) }
                if (v) askNotifications()
            })
            if (s.background) {
                GroupItem(1, count) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
                        Text("Check every", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(12.dp))
                        val options = listOf(3, 6, 12, 24)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { i, hours ->
                                SegmentedButton(
                                    selected = s.intervalHours == hours,
                                    onClick = { set { it.copy(intervalHours = hours) } },
                                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                                ) { Text("$hours h") }
                            }
                        }
                    }
                }
                GroupItem(2, count) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
                        Text("Install automatically", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "When the app is not in use. Unmetered: Wi-Fi and other networks with no data limit. " +
                                "Apps that another store installed ask once.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        // The two stored flags give the three choices. With Never, the network choice stays for later.
                        val choice = when {
                            !s.autoInstall -> 0
                            s.unmeteredOnly -> 1
                            else -> 2
                        }
                        val labels = listOf("Never", "Unmetered", "Always")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            labels.forEachIndexed { i, label ->
                                SegmentedButton(
                                    selected = choice == i,
                                    onClick = {
                                        set {
                                            when (i) {
                                                0 -> it.copy(autoInstall = false)
                                                1 -> it.copy(autoInstall = true, unmeteredOnly = true)
                                                else -> it.copy(autoInstall = true, unmeteredOnly = false)
                                            }
                                        }
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(i, labels.size),
                                    // No check mark: with it, "Unmetered" does not fit in a third of a narrow phone.
                                    icon = {},
                                ) { Text(label) }
                            }
                        }
                    }
                }
            }

            SectionTitle("GitHub")
            GroupItem(0, 1, onClick = { editingToken = true }) {
                ItemRow(
                    "Access token",
                    when {
                        tokenRefused -> "Refused by GitHub · tap to replace"
                        tokenSet -> "Set · 5,000 requests an hour"
                        else -> "Not set · 60 requests an hour. Tap for a guide."
                    },
                    subtitleColor = if (tokenRefused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionTitle("Apps")
            GroupItem(0, 2, onClick = { importer.launch(IMPORT_TYPES) }) {
                ItemRow("Import", "From an Obtainium or Fonte export")
            }
            GroupItem(1, 2, onClick = { exporter.launch("fonte-apps.json") }) {
                ItemRow("Export", "The list, its options and the pinned certificates. No token.")
            }

            SectionTitle("About")
            GroupItem(0, 1) { ItemRow("Fonte ${BuildConfig.VERSION_NAME}", "No tracking, no analytics, no account. GPL-3.0.") }

            SectionTitle("Support")
            GroupItem(0, 3, onClick = { openLink(context, DONATE_URL) }) {
                ItemRow("Donate bitcoin", "btcpay.priorato.org")
            }
            GroupItem(1, 3, onClick = { openLink(context, "https://x.com/turtlecute33") }) {
                ItemRow("X", "@turtlecute33")
            }
            GroupItem(2, 3, onClick = { openLink(context, "https://primal.net/turtlecute") }) {
                ItemRow("Nostr", "turtlecute@primal.net")
            }
        }
    }

    if (editingToken) TokenSheet(
        isSet = tokenSet,
        onDismiss = { editingToken = false },
        onSave = { value ->
            editingToken = false
            scope.launch {
                val text = try {
                    withContext(Dispatchers.IO) {
                        app.token.set(value)
                        app.notifier.tokenRefused(false)
                    }
                    if (value.isNullOrBlank()) "Token removed" else "Token saved"
                } catch (e: Exception) {
                    e.message ?: "Could not save the token"
                }
                snackbar.showSnackbar(text)
            }
        },
    )
}
