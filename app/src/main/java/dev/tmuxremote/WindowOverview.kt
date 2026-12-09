package dev.tmuxremote

import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun WindowOverview(
    windowKey: String, tabs: List<WindowTab>, panes: List<Pane>, allPanes: List<Pane>, online: Boolean, busy: Boolean,
    onFocus: (PaneRef) -> Unit, onSelectWindow: (String) -> Unit,
    onViewWindow: () -> Unit, onRunCommand: suspend (PaneRef, WindowCommand) -> CommandFeedback,
) {
    val sorted = panes.sortedBy { it.paneIndex }
    val first = sorted.firstOrNull()
    val zoomed = sorted.any { it.geometry.zoomed }
    val canDraw = first != null && !zoomed && sorted.all { pane ->
        pane.geometry.fitsWindow() && pane.geometry.windowWidth == first.geometry.windowWidth &&
            pane.geometry.windowHeight == first.geometry.windowHeight
    }
    val selectedIndex = tabs.indexOfFirst { it.key == windowKey }
    val tabScroll = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex.coerceAtLeast(0))
    LaunchedEffect(windowKey, selectedIndex, tabs.size) {
        if (selectedIndex >= 0 && tabScroll.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) {
            tabScroll.scrollToItem(selectedIndex)
        }
    }
    // Reset commands and the pane list when changing tabs, but retain the tab strip's pan position.
    key(windowKey) {
        val scope = rememberCoroutineScope()
        var commandFeedback by remember { mutableStateOf<CommandFeedback?>(null) }
        fun runLayoutCommand(from: PaneRef, command: WindowCommand) {
            commandFeedback = null
            scope.launch { commandFeedback = onRunCommand(from, command) }
        }
        WindowCommandDrawer(sorted, allPanes, online, busy, onRunCommand) { openCommands ->
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(first?.sessionName ?: "Pane layout",
                        Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = openCommands, enabled = !busy && sorted.isNotEmpty()) { Text("Commands") }
                }
                if (tabs.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            WindowTabStrip(tabs, windowKey, tabScroll, online && first != null, busy, onSelectWindow,
                                onMove = { order, from, to ->
                                    if (first != null) runLayoutCommand(first.ref, WindowCommand.ReorderWindows(order, from, to))
                                })
                        }
                        IconButton(onClick = { if (first != null) runLayoutCommand(first.ref, WindowCommand.NewWindow) },
                            enabled = online && !busy && first != null,
                            modifier = Modifier.semantics { contentDescription = "New window" }) {
                            Text("+", Modifier.clearAndSetSemantics {}, fontSize = 24.sp)
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (first == null) {
                        item { Text(if (online) "This window is no longer available." else "Waiting for the window layout…") }
                    } else if (zoomed) {
                        item { Text("This window is zoomed in tmux. Choose a pane below.") }
                    }
                    if (canDraw) {
                        item { OutlinedButton(onClick = onViewWindow, enabled = online && !busy) { Text("View window") } }
                        item {
                            PaneMap(sorted, online && !busy, onFocus) { from, to ->
                                runLayoutCommand(from, WindowCommand.SwapPanes(to))
                            }
                        }
                    }
                    commandFeedback?.let { feedback ->
                        item {
                            Text(feedback.text, style = MaterialTheme.typography.bodySmall,
                                color = if (feedback.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(sorted, key = { it.ref.savedValue() }) { pane ->
                        // Keep full-size touch targets available even when the map is crowded.
                        OutlinedButton(onClick = { onFocus(pane.ref) }, enabled = online && !busy,
                            modifier = Modifier.fillMaxWidth()) { Text("${pane.title} · ${pane.displayId}") }
                    }
                }
            }
        }
    }
}

private data class PaneDrag(val source: PaneRef, val at: Offset, val grab: Offset, val viewport: IntSize)
private data class PaneTile(val pane: Pane, val bounds: State<Rect>)

@Composable
private fun PaneMap(panes: List<Pane>, online: Boolean, onFocus: (PaneRef) -> Unit, onSwap: (PaneRef, PaneRef) -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val colors = MaterialTheme.colorScheme
    // The index belongs to the slot; animation state belongs to the running pane.
    val tiles = panes.map { pane ->
        key(pane.ref) {
            PaneTile(pane, animateRectAsState(pane.geometry.relativeBounds(), tween(280), label = "Pane position"))
        }
    }
    var dragging by remember { mutableStateOf<PaneDrag?>(null) }
    val latestTiles by rememberUpdatedState(tiles)
    val latestSwap by rememberUpdatedState(onSwap)
    val canDrag = online && panes.size > 1
    val gripPx = with(LocalDensity.current) { 34.dp.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(canDrag) { if (!canDrag) dragging = null }
    val gesture = if (canDrag) Modifier.pointerInput(gripPx, rtl) {
        detectLayoutReorder(
            hit = { point, viewport ->
                tileAt(latestTiles, point, viewport)?.let { tile ->
                    val rect = tile.bounds.value.inPixels(viewport)
                    val atEnd = if (rtl) point.x < rect.left + gripPx else point.x >= rect.right - gripPx
                    ReorderAnchor(tile.pane.ref, atEnd && point.y < rect.top + gripPx)
                }
            },
            onStart = { source, down, point, viewport ->
                latestTiles.firstOrNull { it.pane.ref == source }?.let { tile ->
                    val grab = down - tile.bounds.value.inPixels(viewport).topLeft
                    dragging = PaneDrag(source, point, grab, viewport)
                }
            },
            onMove = { point, viewport -> dragging = dragging?.copy(at = point, viewport = viewport) },
            onDrop = { source, point, viewport ->
                val destination = tileAt(latestTiles, point, viewport)?.pane?.ref
                if (dragging?.source == source && destination != null && destination != source &&
                    latestTiles.any { it.pane.ref == source }) {
                    latestSwap(source, destination)
                }
            },
            onStop = { dragging = null },
        )
    } else Modifier
    val drag = dragging
    val ghost = tiles.firstOrNull { it.pane.ref == drag?.source }
    val drop = drag?.let { tileAt(tiles, it.at, it.viewport)?.pane?.ref }
    Layout(
        modifier = Modifier.fillMaxWidth().height(220.dp).clip(shape).background(colors.surfaceVariant).then(gesture),
        content = {
            tiles.forEach { tile ->
                val pane = tile.pane
                key(pane.ref) {
                    val source = drag?.source == pane.ref
                    PaneMapTile(pane, showGrip = canDrag, highlighted = !source && drop == pane.ref,
                        modifier = Modifier.alpha(if (source) 0.4f else 1f)
                            .clickable(enabled = online, role = Role.Button) { if (dragging == null) onFocus(pane.ref) })
                }
            }
            if (ghost != null) {
                PaneMapTile(ghost.pane, showGrip = true, highlighted = true,
                    modifier = Modifier.alpha(0.85f).clearAndSetSemantics { hideFromAccessibility() })
            }
        },
    ) { measurables, constraints ->
        val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
        val boxes = tiles.mapIndexed { index, tile ->
            val bounds = tile.bounds.value.inPixels(viewport)
            val child = measurables[index].measure(Constraints.fixed(bounds.width.toInt(), bounds.height.toInt()))
            child to bounds.topLeft
        }
        val floating = if (drag != null && ghost != null) {
            val bounds = ghost.bounds.value.inPixels(viewport)
            measurables.last().measure(Constraints.fixed(bounds.width.toInt(), bounds.height.toInt()))
        } else null
        layout(viewport.width, viewport.height) {
            // Coordinates are absolute: a right-to-left locale must not mirror the tmux layout.
            boxes.forEach { (child, at) -> child.place(at.x.toInt(), at.y.toInt()) }
            if (floating != null && drag != null) {
                val at = drag.at - drag.grab
                floating.place(at.x.roundToInt(), at.y.roundToInt(), zIndex = 1f)
            }
        }
    }
}

@Composable
private fun PaneMapTile(pane: Pane, showGrip: Boolean, highlighted: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.padding(2.dp).clip(shape).then(modifier).background(colors.secondaryContainer)
        .border(if (highlighted) 2.dp else 1.dp, if (highlighted) colors.primary else colors.outlineVariant, shape),
        contentAlignment = Alignment.Center) {
        if (showGrip) ReorderGrip(Modifier.align(Alignment.TopEnd).padding(6.dp))
        Column(Modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Pane ${pane.paneIndex}", style = MaterialTheme.typography.labelLarge,
                color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${pane.displayId} · ${pane.program}", style = MaterialTheme.typography.labelSmall,
                color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val Pane.displayId: String get() = "ID: ${ref.pane.removePrefix("%")}"
private fun tileAt(tiles: List<PaneTile>, point: Offset, viewport: IntSize): PaneTile? =
    // Hit-test the top tile while animations overlap, not the destination slot.
    tiles.lastOrNull { it.bounds.value.inPixels(viewport).contains(point) }

private fun PaneGeometry.relativeBounds(): Rect = Rect(
    left.toFloat() / windowWidth, top.toFloat() / windowHeight,
    (left + width).toFloat() / windowWidth, (top + height).toFloat() / windowHeight,
)

private fun Rect.inPixels(viewport: IntSize): Rect = Rect(
    (left * viewport.width).roundToInt().toFloat(), (top * viewport.height).roundToInt().toFloat(),
    (right * viewport.width).roundToInt().toFloat(), (bottom * viewport.height).roundToInt().toFloat(),
)
