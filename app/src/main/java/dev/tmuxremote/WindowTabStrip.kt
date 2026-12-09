package dev.tmuxremote

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TabDrag(
    val source: String, val order: List<String>, val at: Offset, val viewport: IntSize,
    val grab: Offset, val width: Int,
) {
    val inStrip: Boolean get() = at.x >= 0 && at.x < viewport.width && at.y >= 0 && at.y < viewport.height
}

@Composable
internal fun WindowTabStrip(
    tabs: List<WindowTab>, selected: String, state: LazyListState, online: Boolean, busy: Boolean,
    onSelect: (String) -> Unit, onMove: (List<String>, String, String) -> Unit,
) {
    var dragging by remember { mutableStateOf<TabDrag?>(null) }
    val latestTabs by rememberUpdatedState(tabs)
    val move by rememberUpdatedState(onMove)
    val showGrip = online && tabs.size in 2..128
    val canDrag = showGrip && !busy
    val edgePx = with(LocalDensity.current) { 28.dp.toPx() }
    val gripPx = with(LocalDensity.current) { 36.dp.toPx() }
    val dragStep = with(LocalDensity.current) { 8.dp.toPx() }
    LaunchedEffect(dragging?.source, canDrag) {
        if (!canDrag) {
            dragging = null
        } else {
            while (isActive) {
                val drag = dragging ?: break
                val edge = minOf(edgePx, drag.viewport.width / 3f)
                if (drag.inStrip) {
                    when {
                        drag.at.x < edge -> state.scrollBy(-dragStep)
                        drag.at.x >= drag.viewport.width - edge -> state.scrollBy(dragStep)
                    }
                }
                delay(16)
            }
        }
    }
    val gesture = if (canDrag) Modifier.pointerInput(state, gripPx) {
        detectLayoutReorder(
            hit = { point, _ ->
                state.layoutInfo.visibleItemsInfo.firstOrNull { point.x >= it.offset && point.x < it.offset + it.size }
                    ?.let { item ->
                        val id = item.key as? String
                        id?.let { ReorderAnchor(it, point.x >= item.offset + item.size - gripPx) }
                    }
            },
            onStart = { from, down, point, viewport ->
                state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == from }?.let { item ->
                    val grab = Offset(down.x - item.offset, down.y)
                    dragging = TabDrag(from, latestTabs.map { it.id }, point, viewport, grab, item.size)
                }
            },
            onMove = { point, viewport -> dragging = dragging?.copy(at = point, viewport = viewport) },
            onDrop = { from, point, viewport ->
                val drag = dragging?.copy(at = point, viewport = viewport)
                val to = drag?.takeIf { it.inStrip }?.let { state.dropTabAt(it.at.x) }
                if (drag != null && to != null && to != from && to in drag.order) move(drag.order, from, to)
            },
            onStop = { dragging = null },
        )
    } else Modifier
    val drag = dragging
    val drop = drag?.takeIf { it.inStrip }?.let { state.dropTabAt(it.at.x) }
    val floating = tabs.firstOrNull { it.id == drag?.source }
    // tmux windows follow index order from left to right, as in a terminal status bar.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxWidth().clipToBounds()) {
            LazyRow(Modifier.fillMaxWidth().then(gesture), state = state,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(tabs, key = { it.id }) { tab ->
                    val source = drag?.source == tab.id
                    val target = !source && drop == tab.id
                    val highlight = if (target) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.small)
                        else Modifier
                    FilterChip(selected = tab.key == selected, enabled = !busy, onClick = {
                        if (dragging == null && tab.key != selected) onSelect(tab.key)
                    }, label = {
                        Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }, trailingIcon = if (showGrip) ({ ReorderGrip() }) else null,
                        modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = tween(280), fadeOutSpec = null)
                            .widthIn(max = 176.dp).alpha(if (source) 0.4f else 1f).then(highlight))
                }
            }
            if (drag != null && floating != null) {
                // Overlay the strip rather than putting the ghost in the scrolling list.
                Box(Modifier.matchParentSize()) { TabGhost(floating, drag) }
            }
        }
    }
}

@Composable
private fun TabGhost(tab: WindowTab, drag: TabDrag) {
    val colors = MaterialTheme.colorScheme
    val shape = FilterChipDefaults.shape
    val width = with(LocalDensity.current) { drag.width.toDp() }
    Row(Modifier.absoluteOffset {
        val at = drag.at - drag.grab
        val inset = (drag.viewport.height - FilterChipDefaults.Height.toPx()) / 2f
        IntOffset(at.x.roundToInt(), (at.y + inset).roundToInt())
    }.width(width).height(FilterChipDefaults.Height).clip(shape).alpha(0.85f)
        .clearAndSetSemantics { hideFromAccessibility() }
        .background(colors.secondaryContainer).border(2.dp, colors.primary, shape).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tab.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
            color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        ReorderGrip()
    }
}

private val WindowTab.label: String get() = "$index · $name"

private fun LazyListState.dropTabAt(x: Float): String? {
    val items = layoutInfo.visibleItemsInfo
    val item = items.firstOrNull { x >= it.offset && x < it.offset + it.size }
        ?: items.minByOrNull { abs(it.offset + it.size / 2f - x) }
    return item?.key as? String
}
