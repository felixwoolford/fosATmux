package dev.tmuxremote

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun WindowPreviewScreen(
    modifier: Modifier, title: String, preview: WindowPreview?, online: Boolean, status: String,
    horizontal: ScrollState, vertical: ScrollState, onLayout: () -> Unit, onFocus: (PaneRef) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("pane-view", Context.MODE_PRIVATE) }
    val colors = remember(prefs) { prefs.getBoolean("terminal-colors", true) }
    var textSize by remember(prefs) {
        mutableIntStateOf(prefs.getInt("window-font-size", 10).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE))
    }
    fun resize(step: Int) {
        textSize = (textSize + step).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
        prefs.edit().putInt("window-font-size", textSize).apply()
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onLayout, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Windows") }
            Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = { resize(-1) }, enabled = textSize > MIN_TEXT_SIZE,
                modifier = Modifier.semantics { contentDescription = "Smaller window text" }) {
                Text("−", Modifier.clearAndSetSemantics {}, fontSize = 22.sp)
            }
            IconButton(onClick = { resize(1) }, enabled = textSize < MAX_TEXT_SIZE,
                modifier = Modifier.semantics { contentDescription = "Larger window text" }) {
                Text("+", Modifier.clearAndSetSemantics {}, fontSize = 22.sp)
            }
        }
        if (!online || preview is WindowPreview.Ready) {
            Text(if (online) "Drag to pan · Tap a pane to focus" else status,
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodySmall)
        }
        when (preview) {
            is WindowPreview.Ready -> WindowGrid(Modifier.weight(1f).fillMaxWidth(), preview, textSize, colors, online,
                horizontal, vertical, onFocus)
            is WindowPreview.Unavailable -> Text(preview.message, Modifier.padding(16.dp))
            null -> Text("Waiting for window output…", Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun WindowGrid(
    modifier: Modifier, preview: WindowPreview.Ready, textSize: Int, colors: Boolean, online: Boolean,
    horizontal: ScrollState, vertical: ScrollState, onFocus: (PaneRef) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val style = terminalTextStyle(textSize, colors)
    val density = LocalDensity.current
    // Average several glyphs so integer rounding of one glyph doesn't drift over long rows.
    val columnWidth = remember(style, measurer) {
        measurer.measure("M".repeat(40), style, softWrap = false, maxLines = 1).size.width / 40f
    }.coerceAtLeast(1f)
    val rowHeight = with(density) { (textSize + 4).sp.roundToPx().coerceAtLeast(1) }
    val rowHeightDp = with(density) { rowHeight.toDp() }
    fun x(col: Int) = (col * columnWidth).roundToInt()
    fun y(row: Int) = row * rowHeight
    val width = x(preview.columns)
    val height = y(preview.rows)
    // Compose packs the two child dimensions into one constraint. Keep both in a safe range.
    if (width > 8190 || height > 8190) {
        Text("This window is too large at this text size. Try smaller window text.", Modifier.padding(16.dp))
        return
    }
    val surface = terminalSurface(colors)
    val dividers = MaterialTheme.colorScheme.outlineVariant
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.clipToBounds().background(surface)) {
            Box(Modifier.fillMaxSize().horizontalScroll(horizontal).verticalScroll(vertical)) {
                Layout(modifier = Modifier.background(dividers), content = {
                    for ((pane, lines) in preview.tiles) {
                        key(pane.ref) {
                            Column(Modifier.clipToBounds().background(surface)
                                .clickable(enabled = online, role = Role.Button, onClickLabel = "Open ${pane.title}",
                                    onClick = { onFocus(pane.ref) })) {
                                for (line in lines) {
                                    Text(line.annotated(colors), Modifier.fillMaxWidth().height(rowHeightDp),
                                        style = style, softWrap = false, maxLines = 1)
                                }
                            }
                        }
                    }
                }) { children, constraints ->
                    val sizes = children.zip(preview.tiles).map { (child, tile) ->
                        val g = tile.pane.geometry
                        val left = x(g.left)
                        val top = y(g.top)
                        val placeable = child.measure(Constraints.fixed(x(g.left + g.width) - left, y(g.height)))
                        Triple(placeable, left, top)
                    }
                    layout(constraints.constrainWidth(width), constraints.constrainHeight(height)) {
                        sizes.forEach { (child, left, top) -> child.place(left, top) }
                    }
                }
            }
        }
    }
}
