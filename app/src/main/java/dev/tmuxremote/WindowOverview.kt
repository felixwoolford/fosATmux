package dev.tmuxremote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun WindowOverview(
    panes: List<Pane>, online: Boolean, onBack: () -> Unit, onFocus: (PaneRef) -> Unit,
) {
    val sorted = panes.sortedBy { it.paneIndex }
    val first = sorted.firstOrNull()
    val zoomed = sorted.any { it.geometry.zoomed }
    val canDraw = first != null && !zoomed && sorted.all { pane ->
        pane.geometry.fitsWindow() && pane.geometry.windowWidth == first.geometry.windowWidth &&
            pane.geometry.windowHeight == first.geometry.windowHeight
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Windows") }
                Text(first?.let { "${it.sessionName} / ${it.windowName}" } ?: "Pane layout",
                    style = MaterialTheme.typography.titleMedium)
            }
        }
        item {
            Text(when {
                first == null -> if (online) "This window is no longer available." else "Waiting for the window layout…"
                zoomed -> "This window is zoomed in tmux. Choose a pane below."
                else -> "Tap a pane to read, reply, or split at full width."
            })
        }
        if (canDraw) item { PaneMap(sorted, online, onFocus) }
        items(sorted, key = { it.ref.savedValue() }) { pane ->
            // Keep full-size touch targets available even when the map is crowded.
            OutlinedButton(onClick = { onFocus(pane.ref) }, enabled = online, modifier = Modifier.fillMaxWidth()) {
                Text(pane.title)
            }
        }
    }
}

@Composable
private fun PaneMap(panes: List<Pane>, online: Boolean, onFocus: (PaneRef) -> Unit) {
    val window = panes.first().geometry
    val shape = RoundedCornerShape(8.dp)
    val colors = MaterialTheme.colorScheme
    Layout(
        modifier = Modifier.fillMaxWidth().height(220.dp).clip(shape).background(colors.surfaceVariant),
        content = {
            panes.forEach { pane ->
                Box(Modifier.padding(2.dp).clip(shape).background(colors.secondaryContainer)
                    .border(1.dp, colors.outlineVariant, shape)
                    .clickable(enabled = online, role = Role.Button, onClick = { onFocus(pane.ref) }),
                    contentAlignment = Alignment.Center) {
                    Text("Pane ${pane.paneIndex}", style = MaterialTheme.typography.labelLarge,
                        color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        fun x(column: Int) = (column.toDouble() / window.windowWidth * width).roundToInt()
        fun y(row: Int) = (row.toDouble() / window.windowHeight * height).roundToInt()
        val boxes = measurables.zip(panes).map { (measurable, pane) ->
            val bounds = pane.geometry
            val left = x(bounds.left)
            val top = y(bounds.top)
            val child = measurable.measure(Constraints.fixed(x(bounds.left + bounds.width) - left,
                y(bounds.top + bounds.height) - top))
            Triple(child, left, top)
        }
        layout(width, height) {
            // Coordinates are absolute: a right-to-left locale must not mirror the tmux layout.
            boxes.forEach { (child, left, top) -> child.place(left, top) }
        }
    }
}
