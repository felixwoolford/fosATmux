package dev.tmuxremote

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.io.IOException

@Composable
internal fun PaneFiles(modifier: Modifier, online: Boolean, readDirectory: suspend (DirectoryTarget) -> DirectoryListing) {
    var target by remember { mutableStateOf<DirectoryTarget>(DirectoryTarget.Pane) }
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var listing by remember { mutableStateOf<DirectoryListing?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val preferences = remember(context) { context.getSharedPreferences("files-view", Context.MODE_PRIVATE) }
    var showHidden by remember(preferences) { mutableStateOf(preferences.getBoolean("show-hidden", false)) }

    fun browse(next: DirectoryTarget) {
        target = next
        loading = true
        error = null
        request++
    }
    LaunchedEffect(request) {
        try {
            listing = readDirectory(target)
        } catch (e: IOException) {
            error = e.message ?: "Could not list the directory."
        }
        loading = false
    }

    val shown = listing
    val entries = remember(shown, showHidden) { shown?.visibleEntries(showHidden).orEmpty() }
    val canBrowse = online && !loading
    val parent = shown?.path?.let(::remoteParent)
    Column(modifier.background(MaterialTheme.colorScheme.surface).padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Files", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            FilterChip(selected = showHidden, onClick = {
                showHidden = !showHidden
                preferences.edit().putBoolean("show-hidden", showHidden).apply()
            }, label = { Text("Hidden") }, modifier = Modifier.semantics { contentDescription = "Show hidden files and folders" })
            TextButton(enabled = !loading && shown != null, onClick = {
                shown?.let { clipboard?.setPrimaryClip(ClipData.newPlainText("Remote directory", it.path)) }
            }) { Text("Copy path") }
        }
        if (shown != null) {
            Text(displayRemotePath(shown.path), Modifier.fillMaxWidth().basicMarquee(), maxLines = 1,
                softWrap = false, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { parent?.let { browse(DirectoryTarget.Path(it)) } }, enabled = canBrowse && parent != null) { Text("Up") }
            TextButton(onClick = { browse(DirectoryTarget.Pane) }, enabled = canBrowse) { Text("Pane dir") }
            TextButton(onClick = { browse(DirectoryTarget.Home) }, enabled = canBrowse) { Text("Home") }
            TextButton(onClick = { browse(target) }, enabled = canBrowse) { Text("Refresh") }
        }
        HorizontalDivider()
        key(shown?.path, showHidden) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    loading -> item { FileNotice("Reading directory…") }
                    error != null -> item { FileNotice(error.orEmpty()) }
                    shown?.entries?.isEmpty() == true -> item { FileNotice("Empty directory") }
                    shown != null && entries.isEmpty() -> item { FileNotice("No visible entries. Turn on Hidden to see more.") }
                }
                if (!loading && shown != null) {
                    items(entries, key = { it.name }) { entry ->
                        val openable = entry.kind != EntryKind.FILE
                        val row = if (openable) Modifier.clickable(enabled = canBrowse, onClickLabel = "Open directory") {
                            browse(DirectoryTarget.Path(remoteChild(shown.path, entry.name)))
                        } else Modifier
                        Row(row.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(displayRemotePath(entry.name), Modifier.weight(1f), fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium)
                            Text(entry.kind.label, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (shown.truncated) item { FileNotice("Directory listing capped at 2,000 entries.") }
                }
            }
        }
    }
}

@Composable
private fun FileNotice(message: String) {
    Text(message, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
}
