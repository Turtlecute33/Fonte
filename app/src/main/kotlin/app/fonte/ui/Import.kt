package app.fonte.ui

import android.content.Context
import android.net.Uri
import app.fonte.FonteApp
import app.fonte.Library
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The file types that the import picker shows: an Obtainium export can have any of them. */
internal val IMPORT_TYPES = arrayOf("application/json", "text/*", "application/octet-stream")

/**
 * Reads an Obtainium or Fonte export (at most [MAX_IMPORT] bytes), adds its apps and starts a check of the apps that
 * have no check yet. Returns the snackbar text. The home and settings screens share it.
 */
internal suspend fun importFile(context: Context, uri: Uri, app: FonteApp): String = try {
    val text = withContext(Dispatchers.IO) {
        // One byte more shows a file that is too large: a cut file would read as "not an export".
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readNBytes(MAX_IMPORT + 1) } ?: ByteArray(0)
        if (bytes.size > MAX_IMPORT) throw IOException("The file is larger than 2 MB")
        bytes.decodeToString()
    }
    val r = app.library.import(text)
    // Reads the releases of the new entries, after a check that runs; on in the app scope when the screen goes. No
    // other app: a file with no new app sends no request (review T-M13).
    if (r.added > 0) app.scope.launch { app.library.checkAll(skip = { it.checkedAt != 0L }, wait = true) }
    buildString {
        append(if (r.added == 1) "Imported 1 app" else "Imported ${r.added} apps")
        if (r.known > 0) append(" · ${r.known} in the list already")
        if (r.skipped.isNotEmpty()) append(" · ${r.skipped.size} from sources Fonte does not read")
        if (r.manual > 0) append(" · ${r.manual} with automatic updates off")
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Library.userText(e, "Import failed")
}

private const val MAX_IMPORT = 2 shl 20
