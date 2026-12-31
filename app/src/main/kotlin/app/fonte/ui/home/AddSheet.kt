package app.fonte.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.fonte.Library
import app.fonte.app
import app.fonte.data.SourceKind
import app.fonte.data.TrackedApp
import app.fonte.source.Apks
import app.fonte.source.Links
import app.fonte.transfer.AddLink
import app.fonte.ui.FILTER_ERROR
import app.fonte.ui.Icons
import app.fonte.ui.ItemRow
import app.fonte.ui.paste
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Add an app by link. The link is resolved and its latest release read before the app joins the list, so a
 * wrong link shows its error here. A link to an F-Droid repo shows the apps of its signed index to choose from.
 * The clipboard is read only when the user taps Paste. [initial] comes from a link that another app shared or opened
 * ([AddLink]): it only fills the fields, and its options show, so that the user sees all of it before Add.
 */
@Composable
fun AddSheet(initial: AddLink.Request, onDismiss: () -> Unit, onAdded: (TrackedApp) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val focus = remember { FocusRequester() }
    // Keyed on the initial link: a link shared while the sheet is open replaces the old one (Review UIUX-6).
    var link by rememberSaveable(initial) { mutableStateOf(initial.link) }
    var prerelease by rememberSaveable(initial) { mutableStateOf(initial.prerelease) }
    var filter by rememberSaveable(initial) { mutableStateOf(initial.filter) }
    var showFilter by rememberSaveable(initial) { mutableStateOf(initial.filter.isNotEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable(initial) { mutableStateOf(initial.problem) }
    var choices by remember(initial) { mutableStateOf(emptyList<Library.Choice>()) }
    val usable = remember(filter) { Apks.usable(filter) }
    val failure = error
    // A link that another app sent: the user did not choose its source. The sheet says so, and it holds Add for a
    // moment, so that a second tap that a web page asked for cannot land on the button.
    val outside = initial != AddLink.NONE
    var armed by remember(initial) { mutableStateOf(!outside) }
    LaunchedEffect(initial) {
        if (!armed) {
            delay(HOLD_MS)
            armed = true
        }
    }
    val reads = remember(link) { reads(link) }

    fun submit(target: String = link, name: String? = null) {
        if (busy || !armed || target.isBlank() || !usable) return
        busy = true
        error = null
        scope.launch {
            try {
                when (val added = app.library.add(target, prerelease, filter, name)) {
                    is Library.Added.Choose -> choices = added.apps
                    is Library.Added.App -> {
                        sheet.hide()
                        onAdded(added.app)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = Library.userText(e, "Could not add this app")
            } finally {
                busy = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        // Scrolls, so that the Add button stays reachable with the keyboard, in landscape and at large font (Review UIUX-4).
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).imePadding()) {
            Text("Add app", style = MaterialTheme.typography.headlineSmall)
            if (outside) {
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.shapes.large).padding(16.dp)
                        .semantics(mergeDescendants = true) {},
                ) {
                    Text("This link comes from outside Fonte", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Add the app only if you trust its developer. Fonte installs what this source publishes, and connects to its host at each check.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    "A link to a repository on GitHub, GitLab, Codeberg or Forgejo, to an app on F-Droid or IzzyOnDroid, " +
                        "or to an F-Droid repo with its fingerprint.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = link,
                onValueChange = {
                    link = it
                    error = null
                    choices = emptyList()
                },
                label = { Text("Link") },
                placeholder = { Text("github.com/owner/repo") },
                singleLine = true,
                isError = error != null,
                // The error, or the source that Fonte reads from the link.
                supportingText = (error ?: reads)?.let { { Text(it) } },
                trailingIcon = {
                    IconButton(onClick = {
                        paste(context, AddLink.MAX_TEXT)?.let {
                            // The link that Add uses, as for a shared text: the field must not show another one.
                            val pasted = AddLink.read(it)
                            link = pasted.link
                            if (pasted.prerelease) prerelease = true
                            if (pasted.filter.isNotEmpty()) {
                                filter = pasted.filter
                                showFilter = true
                            }
                            error = pasted.problem
                            choices = emptyList()
                        }
                    }) { Icon(Icons.Paste, contentDescription = "Paste") }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { submit() }),
                // TalkBack reads the reason, not only "invalid input".
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { failure?.let { error(it) } },
            )
            Row(
                Modifier.fillMaxWidth().toggleable(prerelease, role = Role.Switch) { prerelease = it }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Include pre-releases", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(checked = prerelease, onCheckedChange = null)
            }
            if (showFilter) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    label = { Text("APK name filter") },
                    isError = !usable,
                    supportingText = { Text(if (usable) "A regular expression. ! in front: names that do not match." else FILTER_ERROR) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                TextButton(onClick = { showFilter = true }) { Text("Choose APKs by name") }
            }
            if (choices.isNotEmpty()) {
                Text("Choose an app", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(choices, key = { it.packageName }) { c ->
                        Box(Modifier.clip(MaterialTheme.shapes.large).clickable(enabled = !busy && armed) { submit(c.link, c.name) }) {
                            ItemRow(c.name, c.packageName, subtitleLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { submit() },
                enabled = !busy && armed && link.isNotBlank() && choices.isEmpty() && usable,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                // The default colour: the button is disabled while it works, and "onPrimary" does not show on that.
                if (busy) LoadingIndicator(Modifier.size(28.dp)) else Text("Add")
            }
        }
    }
    LaunchedEffect(Unit) { if (initial.link.isEmpty()) focus.requestFocus() }
}

/** How long Add stays off after a link from outside opens the sheet. */
private const val HOLD_MS = 1000L

/**
 * The source that Fonte reads from [link]. The user checks it here: a long link, or a link with the name of another
 * project in its path, cannot hide it.
 */
private fun reads(link: String): String? = when (val p = Links.parse(link)) {
    is Links.Parsed.Known -> p.source.run { if (kind == SourceKind.Repo) "F-Droid repo · $host/$path" else "$label · $path" }
    is Links.Parsed.Choose -> "F-Droid repo · ${p.host}" + if (p.path.isEmpty()) "" else "/${p.path}"
    is Links.Parsed.Probe -> "${p.host} is not a known host. Fonte asks it which software it runs."
    null -> null
}

/** A list of plain values: a saved state must not depend on a class name, which each build can change. */
val RequestSaver = listSaver<AddLink.Request, Any>(
    save = { listOf(it.link, it.prerelease, it.filter, it.problem.orEmpty()) },
    restore = { AddLink.Request(it[0] as String, it[1] as Boolean, it[2] as String, (it[3] as String).ifEmpty { null }) },
)
