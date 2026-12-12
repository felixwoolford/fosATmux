package dev.tmuxremote

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val MIN_TEXT_SIZE = 6
internal const val MAX_TEXT_SIZE = 22
private const val DEFAULT_DRAFT_TEXT_SIZE = 8
private val terminalForeground = Color(0xFFE4E8EE)
private val terminalBackground = Color(0xFF151A21)
private val terminalCursorColor = Color(0xFFFFCF71)
private val waitingForOutput = FocusedPaneSnapshot(listOf(TerminalLine("Waiting for pane output…")))

@Composable
internal fun PaneScreen(
    modifier: Modifier, remote: RemoteState, revision: Int, ref: PaneRef,
    onSplit: () -> Unit, onHosts: () -> Unit,
) {
    val pane = remote.panes.firstOrNull { it.ref == ref }
    val title = pane?.let { "${it.sessionName} / ${it.windowName} / ${it.title}" } ?: "Restoring pane…"
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("pane-view", Context.MODE_PRIVATE) }
    var wrap by remember { mutableStateOf(preferences.getBoolean("wrap", true)) }
    var colors by remember { mutableStateOf(preferences.getBoolean("terminal-colors", true)) }
    var textSize by remember { mutableIntStateOf(preferences.getInt("font-size", 14).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)) }
    var draftTextSize by remember {
        mutableIntStateOf(preferences.getInt("draft-font-size", DEFAULT_DRAFT_TEXT_SIZE).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE))
    }
    var optionsOpen by remember { mutableStateOf(false) }
    var keysOpen by remember { mutableStateOf(false) }
    var composing by rememberSaveable { mutableStateOf(false) }
    var filesOpen by remember { mutableStateOf(false) }
    var direct by remember { mutableStateOf(false) }
    var reply by rememberSaveable { mutableStateOf("") }
    var clearedReply by remember { mutableStateOf<String?>(null) }
    val undoProgram = pane?.program?.takeIf(::canTrackUndoProgram)
    val undoSetting = undoProgram?.let { "withdraw-key/${remote.activeHost?.id}/$it" }
    var undoKey by remember(undoSetting) {
        mutableStateOf(undoSetting?.let { preferences.getString(it, null)?.let(PaneUndoKey::parse) })
    }
    var groupDraftSend by remember(undoSetting) {
        mutableStateOf(undoSetting?.let { preferences.getBoolean("$it/group-send", groupDraftSendByDefault(undoProgram)) } ?: false)
    }
    var editUndoKey by remember(undoSetting) { mutableStateOf(false) }
    var confirmWithdraw by remember(undoSetting) { mutableStateOf<SentPaneDraft?>(null) }
    val lastSend = remote.lastSentDraft?.takeIf { it.pane == ref && it.program == undoProgram }
    val outputState = rememberPaneOutputState(remote.preview, pane?.geometry?.height ?: Int.MAX_VALUE)
    LaunchedEffect(filesOpen) {
        if (!filesOpen) outputState.restoreScroll()
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val directKeyboard = remember { DirectKeyboard() }
    val scope = rememberCoroutineScope()
    val canAct = remote.online && !remote.busy && pane != null && remote.preview != null
    fun openComposer() {
        keysOpen = false
        composing = true
    }
    fun closeComposer() {
        outputState.clearTapAnchor()
        if (composing) {
            keyboard?.hide()
            focus.clearFocus()
            composing = false
        }
        filesOpen = false
        direct = false
        keysOpen = false
    }
    BackHandler(enabled = composing && !remote.busy) {
        if (filesOpen) filesOpen = false else closeComposer()
    }

    fun tapLivePane(anchor: PaneEditAnchor?, click: PaneMouseCell?) {
        if (!canAct || outputState.heldOutput != null || (direct && !directKeyboard.ready)) return
        anchor?.let(outputState::anchorTap)
        if (direct) directKeyboard.show() else {
            focus.clearFocus()
            openComposer()
            direct = true
        }
        if (click != null) {
            val connection = remote.directConnection
            scope.launch { remote.clickPane(revision, ref, connection, click) }
        }
    }

    fun saveOutputTextSize(size: Int) {
        preferences.edit().putInt("font-size", size).apply()
    }
    fun resizeText(change: Int) {
        outputState.clearTapAnchor()
        textSize = (textSize + change).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE)
        saveOutputTextSize(textSize)
    }
    fun split(sideBySide: Boolean) {
        optionsOpen = false
        scope.launch {
            if (remote.split(revision, ref, sideBySide)) {
                closeComposer()
                onSplit()
            }
        }
    }
    fun updateDraft(text: String) {
        if (reply == text) return
        reply = text
        clearedReply = null
    }
    fun clearOrRestoreDraft() {
        if (remote.busy) return
        if (reply.isNotEmpty()) {
            clearedReply = reply
            reply = ""
        } else clearedReply?.let(::updateDraft)
    }
    fun typeReply() {
        val text = reply
        val groupedProgram = undoProgram.takeIf { groupDraftSend }
        scope.launch { if (remote.sendDraft(revision, ref, text, groupedProgram) && reply == text) updateDraft("") }
    }
    fun requestWithdraw() {
        if (!canAct || filesOpen || direct || reply.isNotEmpty()) return
        lastSend?.let { if (undoKey == null) editUndoKey = true else confirmWithdraw = it }
    }
    val pressKey: (PaneKey) -> Unit = { key -> scope.launch { remote.press(revision, ref, key) } }

    if (editUndoKey && undoProgram != null && undoSetting != null) {
        PaneUndoKeyDialog(undoProgram, undoKey, groupDraftSend, { editUndoKey = false }) { key, grouped ->
            undoKey = key
            groupDraftSend = grouped
            preferences.edit().putString(undoSetting, key?.label).putBoolean("$undoSetting/group-send", grouped).apply()
            editUndoKey = false
        }
    }
    val withdraw = confirmWithdraw
    val shortcut = undoKey
    if (withdraw != null && shortcut != null) {
        val dismiss = { confirmWithdraw = null }
        WithdrawDraftDialog(shortcut, canAct && lastSend === withdraw && reply.isEmpty(), dismiss) {
            dismiss()
            scope.launch {
                if (reply.isEmpty() && remote.lastSentDraft === withdraw && !remote.busy && remote.online) {
                    updateDraft(withdraw.text)
                    remote.withdrawDraft(revision, withdraw, shortcut)
                }
            }
        }
    }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(32.dp).background(tmuxGreen).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PaneToolbarTitle(title, Modifier.weight(1f))
            Box {
                IconButton(onClick = { optionsOpen = true }, colors = IconButtonDefaults.iconButtonColors(contentColor = onTmuxGreen),
                    modifier = Modifier.semantics { contentDescription = "Pane options" }) {
                    Text("⋮", Modifier.clearAndSetSemantics {}, fontSize = 22.sp)
                }
                DropdownMenu(expanded = optionsOpen, onDismissRequest = { optionsOpen = false }) {
                    Column(Modifier.width(240.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text("${remote.activeHost?.label.orEmpty()} · ${remote.status}", style = MaterialTheme.typography.bodySmall)
                        if (remote.liveRefreshEnabled) {
                            Text(when (remote.liveRefreshBackend) {
                                PaneRefreshBackend.DETACHED -> "Live refresh active"
                                PaneRefreshBackend.CONTROL -> "Live refresh active · control mode attached"
                                null -> "Live refresh enabled · using polling"
                            }, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    DropdownMenuItem(text = { Text("Hosts") }, enabled = !remote.busy, onClick = {
                        optionsOpen = false
                        closeComposer()
                        onHosts()
                    })
                    if (!composing) {
                        DropdownMenuItem(text = { Text("Reply") }, enabled = !remote.busy, onClick = {
                            optionsOpen = false
                            openComposer()
                        })
                        DropdownMenuItem(text = { Text("Keys") }, enabled = canAct, onClick = {
                            optionsOpen = false
                            keysOpen = true
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(if (remote.liveRefreshEnabled) "Disable live refresh" else "Enable live refresh") },
                        enabled = remote.activeHost != null, onClick = {
                            remote.setLiveRefresh(!remote.liveRefreshEnabled)
                            optionsOpen = false
                        })
                    if (remote.liveRefreshEnabled && remote.liveRefreshBackend != PaneRefreshBackend.DETACHED) {
                        DropdownMenuItem(text = {
                            Text(if (remote.controlFallbackEnabled) "Disallow control-mode fallback"
                                else "Allow control-mode attachment on older tmux")
                        }, onClick = {
                            remote.setControlFallback(!remote.controlFallbackEnabled)
                            optionsOpen = false
                        })
                    }
                    DropdownMenuItem(text = { Text(if (wrap) "Turn wrapping off" else "Turn wrapping on") }, onClick = {
                        outputState.clearTapAnchor()
                        wrap = !wrap
                        preferences.edit().putBoolean("wrap", wrap).apply()
                        optionsOpen = false
                    })
                    DropdownMenuItem(text = { Text("Smaller text ($textSize sp)") },
                        enabled = textSize > MIN_TEXT_SIZE, onClick = { resizeText(-1) })
                    DropdownMenuItem(text = { Text("Larger text ($textSize sp)") },
                        enabled = textSize < MAX_TEXT_SIZE, onClick = { resizeText(1) })
                    DropdownMenuItem(text = { Text(if (colors) "Hide terminal colors" else "Show terminal colors") }, onClick = {
                        colors = !colors
                        preferences.edit().putBoolean("terminal-colors", colors).apply()
                        optionsOpen = false
                    })
                    if (undoProgram != null) {
                        DropdownMenuItem(text = { Text("Withdraw key…") }, onClick = {
                            optionsOpen = false
                            editUndoKey = true
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Split side by side") }, enabled = canAct, onClick = { split(true) })
                    DropdownMenuItem(text = { Text("Split top / bottom") }, enabled = canAct, onClick = { split(false) })
                }
                if (!composing) {
                    PaneKeysMenu(keysOpen, canAct, reply.isNotBlank(), { keysOpen = false }, ::typeReply, pressKey)
                }
            }
        }

        if (!remote.online || remote.actionNote != null) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 12.dp, vertical = 4.dp)) {
                if (!remote.online) Text(remote.status, style = MaterialTheme.typography.bodySmall)
                remote.actionNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Leave some room for output in short windows rather than reserving a full keyboard height.
            val dockHeight = if (filesOpen) 0.dp else (maxHeight - 220.dp).coerceIn(0.dp, 248.dp)
            val composerSurface = MaterialTheme.colorScheme.surfaceContainerLow
            Column(Modifier.fillMaxSize()) {
                // Measure the keyboard dock first so growing the draft cannot push it or the keys off screen.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val outputReserve = if (filesOpen) minOf(200.dp, maxHeight / 2) else {
                        with(LocalDensity.current) { (3 * (textSize + 4)).sp.toDp() } + 8.dp
                    }
                    val draftHeight = (maxHeight - 36.dp - PANE_KEY_STRIP_HEIGHT - outputReserve).coerceAtLeast(56.dp)
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (filesOpen) {
                                PaneFiles(Modifier.fillMaxSize(), remote.online) { remote.readDirectory(revision, ref, it) }
                            } else {
                                PaneOutput(Modifier.fillMaxSize(), outputState, remote.preview, wrap, textSize, colors,
                                    showGrip = !composing, liveGrid = pane?.geometry?.takeIf { remote.online && remote.preview != null },
                                    onLiveTap = ::tapLivePane, onResize = {
                                        outputState.clearTapAnchor()
                                        textSize = it
                                    }, onFinishResize = ::saveOutputTextSize, wheelConnection = remote.directConnection,
                                    onWheel = { connection, cell, steps ->
                                        outputState.heldOutput == null && remote.scrollPane(revision, ref, connection, cell, steps)
                                    })
                            }
                            if (!composing) {
                                ComposerGrip(Modifier.align(Alignment.BottomCenter), open = false, enabled = !remote.busy, onActivate = ::openComposer)
                            }
                        }
                        if (composing) {
                            Column(Modifier.fillMaxWidth().background(composerSurface).padding(horizontal = 8.dp)) {
                                Box(Modifier.fillMaxWidth().height(36.dp)) {
                                    if (!filesOpen) PaneInputMode(Modifier.align(Alignment.CenterStart), direct, !remote.busy, canAct) {
                                        if (it != direct) {
                                            outputState.clearTapAnchor()
                                            focus.clearFocus()
                                            direct = it
                                        } else if (it) directKeyboard.show()
                                    }
                                    ComposerGrip(Modifier.align(Alignment.Center), open = true, enabled = !remote.busy,
                                        touchWidth = 56.dp, onActivate = ::closeComposer)
                                    Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                                        if (direct) DirectKeyboardButton(directKeyboard)
                                        if (!direct && (reply.isNotEmpty() || clearedReply != null)) {
                                            val clear = reply.isNotEmpty()
                                            TextButton(onClick = ::clearOrRestoreDraft, enabled = !remote.busy,
                                                modifier = Modifier.height(36.dp).semantics {
                                                    contentDescription = if (clear) "Clear local draft" else "Restore cleared draft"
                                                }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                                Text(if (clear) "Clear" else "Restore", maxLines = 1)
                                            }
                                        }
                                        TextButton(onClick = {
                                            keyboard?.hide()
                                            focus.clearFocus()
                                            if (!filesOpen) outputState.saveScroll()
                                            direct = false
                                            filesOpen = !filesOpen
                                        }, modifier = Modifier.height(36.dp), enabled = filesOpen || canAct,
                                            contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (filesOpen) "Pane" else "Files", maxLines = 1)
                                        }
                                    }
                                }
                                if (direct) {
                                    DirectPaneInput(remote.online && pane != null && remote.preview != null, remote.directConnection,
                                        directKeyboard) { connection, steps ->
                                        remote.sendDirect(revision, ref, connection, steps)
                                    }
                                } else {
                                    val draftFocus = remember { FocusRequester() }
                                    val window = LocalWindowInfo.current
                                    LaunchedEffect(filesOpen, window) {
                                        if (!filesOpen) {
                                            // A popup may still own window focus when switching from Direct.
                                            snapshotFlow { window.isWindowFocused }.first { it }
                                            withFrameNanos { }
                                            if (draftFocus.requestFocus()) {
                                                withFrameNanos { }
                                                keyboard?.show()
                                            }
                                        }
                                    }
                                    VerbatimTextInput {
                                        OutlinedTextField(reply, { updateDraft(normalizePaneDraft(it).take(MAX_PANE_DRAFT_LENGTH)) },
                                            Modifier.focusRequester(draftFocus).fillMaxWidth().heightIn(max = draftHeight).pinchFontSize(draftTextSize,
                                                onResize = { draftTextSize = it }, onFinish = { preferences.edit().putInt("draft-font-size", it).apply() }),
                                            minLines = 1, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace,
                                                fontSize = draftTextSize.sp, lineHeight = (draftTextSize + 4).sp), label = { Text("Reply to pane") },
                                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None,
                                                autoCorrectEnabled = false, imeAction = ImeAction.None))
                                    }
                                    key(filesOpen) {
                                        PaneKeyStrip(canAct = canAct && !filesOpen, hasDraft = reply.isNotBlank(), onDraft = ::updateDraft,
                                            onSend = ::typeReply,
                                            onWithdraw = if (lastSend != null && reply.isEmpty() && !filesOpen) ::requestWithdraw else null,
                                            onKey = { input, modifier ->
                                                scope.launch { remote.press(revision, ref, input, modifier) }
                                            }, onMacro = { macro ->
                                                scope.launch { remote.runKeyMacro(revision, ref, macro) }
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
                if (composing) {
                    Spacer(Modifier.fillMaxWidth().heightIn(min = dockHeight).windowInsetsBottomHeight(WindowInsets.ime)
                        .background(composerSurface))
                }
            }
        }
    }
}

@Composable
private fun PaneInputMode(modifier: Modifier, direct: Boolean, enabled: Boolean, canAct: Boolean, change: (Boolean) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.height(36.dp),
            contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (direct) "Direct ▾" else "Draft ▾", maxLines = 1) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Draft (tap Send)") }, onClick = { expanded = false; change(false) })
            DropdownMenuItem(text = { Text("Direct (send keys live)") }, enabled = canAct, onClick = { expanded = false; change(true) })
        }
    }
}

@Composable
private fun ComposerGrip(
    modifier: Modifier, open: Boolean, enabled: Boolean, touchWidth: Dp = 100.dp, onActivate: () -> Unit,
) {
    val activate by rememberUpdatedState(onActivate)
    val swipe = if (enabled) Modifier.pointerInput(open) {
        var distance = 0f
        val threshold = 24.dp.toPx()
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = { if ((if (open) distance else -distance) >= threshold) activate() },
            onVerticalDrag = { _, dy -> distance += dy },
        )
    } else Modifier
    Box(modifier.width(touchWidth).height(28.dp).then(swipe)
        .clickable(enabled = enabled, role = Role.Button, onClick = onActivate)
        .semantics { contentDescription = if (open) "Hide reply composer" else "Open reply composer" },
        contentAlignment = if (open) Alignment.Center else Alignment.BottomCenter) {
        Box(Modifier.padding(bottom = if (open) 0.dp else 2.dp).width(34.dp).height(4.dp)
            .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(50)))
    }
}

@Composable
private fun PaneKeysMenu(
    expanded: Boolean, canAct: Boolean, hasReply: Boolean, onDismiss: () -> Unit,
    onType: () -> Unit, onKey: (PaneKey) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Type only") }, enabled = canAct && hasReply, onClick = {
            onDismiss()
            onType()
        })
        for (key in PaneKey.entries) {
            DropdownMenuItem(text = { Text(key.label) }, enabled = canAct, onClick = {
                onDismiss()
                onKey(key)
            })
        }
    }
}

private class PaneOutputState(val horizontal: ScrollState) {
    val vertical = LazyListState()
    var heldOutput by mutableStateOf<FocusedPaneSnapshot?>(null)
        private set
    // Null means follow the bottom. While panned, don't trim away any row that's been shown.
    var pinnedTrim by mutableStateOf<Int?>(null)
        private set
    var savedScroll by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var tapAnchor by mutableStateOf<PaneEditAnchor?>(null)
        private set
    private var anchorViewportHeight = 0

    fun anchorTap(anchor: PaneEditAnchor) {
        anchorViewportHeight = vertical.layoutInfo.viewportSize.height
        tapAnchor = anchor
    }

    fun clearTapAnchor() { tapAnchor = null }

    fun keepTapVisible(height: Int, paneHeight: Int, output: FocusedPaneSnapshot?) {
        val anchor = tapAnchor ?: return
        val previousHeight = anchorViewportHeight
        anchorViewportHeight = height
        if (height <= 0 || height >= previousHeight || output == null || anchor.fromBottom >= paneHeight) return
        val trim = pinnedTrim ?: output.bottomBlankRows
        if (anchor.fromBottom !in trim until output.rows.size) return
        val info = vertical.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == anchor.fromBottom }
        val offset = anchor.scrollOffset(height, info.beforeContentPadding, info.afterContentPadding, item?.size, item?.offset)
            ?: return
        pinnedTrim = trim
        vertical.requestScrollToItem(anchor.fromBottom - trim, offset)
    }

    fun saveScroll() {
        clearTapAnchor()
        savedScroll = if (pinnedTrim == null) 0 to 0 else vertical.firstVisibleItemIndex to vertical.firstVisibleItemScrollOffset
    }

    fun endPan() {
        pinnedTrim = null
        heldOutput = null
    }

    fun followLatest() {
        clearTapAnchor()
        endPan()
        vertical.requestScrollToItem(0)
    }

    fun onUserScroll(output: FocusedPaneSnapshot?) {
        if (savedScroll != null) return
        clearTapAnchor()
        if (!vertical.canScrollBackward) endPan()
        else if (pinnedTrim == null) pinnedTrim = output?.bottomBlankRows ?: 0
    }

    fun refreshAt(rowFromBottom: Int?, paneHeight: Int, output: FocusedPaneSnapshot?) {
        val trim = pinnedTrim ?: return
        // A shorter phone viewport can pan over the live grid without entering tmux history.
        if (rowFromBottom != null) heldOutput = if (rowFromBottom >= paneHeight) heldOutput ?: output else null
        val displayed = heldOutput ?: output
        if (displayed != null && displayed.bottomBlankRows < trim) pinnedTrim = displayed.bottomBlankRows
    }

    suspend fun restoreScroll() {
        val (index, offset) = savedScroll ?: return
        // Restore against the pane's own viewport, not the transient layout while swapping in Files.
        withFrameNanos { }
        vertical.scrollToItem(index, offset)
        savedScroll = null
    }
}

private data class PaneViewport(
    val awayFromLatest: Boolean, val scrolling: Boolean, val panned: Boolean, val firstRow: Int?,
    val paneHeight: Int, val latest: FocusedPaneSnapshot?,
)

@Composable
private fun rememberPaneOutputState(output: FocusedPaneSnapshot?, paneHeight: Int): PaneOutputState {
    // Keep the pane's viewport while Files is open, but don't restore a stale snapshot after restart.
    val horizontal = rememberScrollState()
    val state = remember(horizontal) { PaneOutputState(horizontal) }
    val vertical = state.vertical
    val latest by rememberUpdatedState(output)
    val liveHeight by rememberUpdatedState(paneHeight)
    LaunchedEffect(state) {
        snapshotFlow { vertical.layoutInfo.viewportSize.height.takeIf { state.tapAnchor != null } }
            .collect { height -> if (height != null) state.keepTapVisible(height, liveHeight, latest) }
    }
    LaunchedEffect(state) {
        snapshotFlow {
            if (state.savedScroll != null) null else {
                val firstIndex = vertical.firstVisibleItemIndex
                val firstRow = vertical.layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstIndex }?.key as? Int
                PaneViewport(vertical.canScrollBackward, vertical.isScrollInProgress, state.pinnedTrim != null,
                    firstRow, liveHeight, latest)
            }
        }.collect { position ->
            if (position == null) return@collect
            when {
                position.panned && position.scrolling && !position.awayFromLatest -> state.endPan()
                position.panned -> state.refreshAt(position.firstRow, position.paneHeight, position.latest)
                position.awayFromLatest && !position.scrolling -> state.followLatest()
            }
        }
    }
    return state
}

@Composable
private fun PaneOutput(
    modifier: Modifier, state: PaneOutputState, output: FocusedPaneSnapshot?, wrap: Boolean, textSize: Int,
    colors: Boolean, showGrip: Boolean, liveGrid: PaneGeometry?, onLiveTap: (PaneEditAnchor?, PaneMouseCell?) -> Unit,
    onResize: (Int) -> Unit, onFinishResize: (Int) -> Unit, wheelConnection: DirectConnection?,
    onWheel: suspend (DirectConnection, PaneMouseCell, Int) -> Boolean,
) {
    val vertical = state.vertical
    val latestOutput = rememberUpdatedState(output)
    val userScroll = remember(state) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) state.onUserScroll(latestOutput.value)
                return Offset.Zero
            }
        }
    }
    val display = state.heldOutput ?: output ?: waitingForOutput
    val trim = state.pinnedTrim
    val cursor = display.cursor.takeIf { liveGrid != null && state.heldOutput == null }
    val lines = remember(display, colors, trim, cursor) {
        display.displayRows(trim).map { row ->
            val line = row.line.annotated(colors)
            row.fromBottom to if (row.fromBottom == cursor?.fromBottom) line.withCursorAt(cursor.column) else line
        }
    }
    val style = terminalTextStyle(textSize, colors)
    // The closed grip's hit area overlaps the pane, but its visible pill stays below the last line.
    val padding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = if (showGrip) 8.dp else 4.dp)
    val background = terminalSurface(colors)
    val wheelLayouts = remember { mutableMapOf<Int, TextLayoutResult>() }
    val density = LocalDensity.current
    val inset = with(density) { 8.dp.toPx() }
    val approximateCellWidth = with(density) { textSize.sp.toPx() * 0.6f }.coerceAtLeast(1f)
    val wheelTarget = wheelConnection?.takeIf { liveGrid != null && liveGrid.width > 0 && liveGrid.height > 0 &&
        output?.sgrMouse == true && state.heldOutput == null }
    val wheelScope = rememberCoroutineScope()
    val sendWheel by rememberUpdatedState(onWheel)
    var lastWheel by remember(wheelTarget) { mutableStateOf<PaneWheelGesture?>(null) }
    DisposableEffect(wheelTarget) { onDispose { lastWheel?.discard() } }
    val gestures = Modifier.paneTwoFingerGestures(textSize, onResize, onFinishResize, wheelTarget) { at ->
        if (wheelTarget != null && liveGrid != null) {
            val info = vertical.layoutInfo
            val bottom = info.viewportSize.height - info.beforeContentPadding
            val item = info.visibleItemsInfo.firstOrNull { at.y >= bottom - it.offset - it.size && at.y < bottom - it.offset }
            val fromBottom = item?.key as? Int
            val cell = if (item != null && fromBottom != null) {
                val x = at.x - inset + if (wrap) 0 else state.horizontal.value
                val top = bottom - item.offset - item.size
                val column = wheelLayouts[fromBottom]?.let { paneColumnAt(it, Offset(x, at.y - top)) }
                    ?: (x / approximateCellWidth).toInt().coerceIn(0, liveGrid.width - 1)
                PaneMouseCell.onLiveRow(column, fromBottom, liveGrid.width, liveGrid.height)
            } else {
                // A blank viewport margin has no glyph to map; wheel over the pane itself.
                PaneMouseCell(liveGrid.width / 2, liveGrid.height / 2, liveGrid.width, liveGrid.height)
            }
            cell?.let {
                // Keep the initial cell even as the pane redraws underneath the fingers.
                lastWheel?.discard()
                PaneWheelGesture(wheelScope) { steps ->
                    wheelTarget.valid && sendWheel(wheelTarget, it, steps)
                }.also { lastWheel = it }
            }
        } else null
    }

    BoxWithConstraints(modifier.then(gestures).clipToBounds().background(background)) {
        val viewportWidth = maxWidth
        val columnWidth = if (wrap) viewportWidth else {
            // Measure the full snapshot rather than the visible rows; panning stays stable as rows scroll.
            val measurer = rememberTextMeasurer(cacheSize = 256)
            val widthPx = remember(lines, style, measurer) {
                lines.maxOf { (_, line) -> measurer.measure(line, style, softWrap = false, maxLines = 1).size.width }
            }
            val measured = with(LocalDensity.current) { widthPx.coerceAtMost(32_760).toDp() }
            maxOf(viewportWidth, measured + 16.dp)
        }
        val viewport = if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(state.horizontal)
        val direction = if (wrap) LocalLayoutDirection.current else LayoutDirection.Ltr
        CompositionLocalProvider(LocalLayoutDirection provides direction) {
            Box(viewport) {
                SelectionContainer(Modifier.width(columnWidth).fillMaxHeight()) {
                    LazyColumn(Modifier.fillMaxSize().nestedScroll(userScroll), state = vertical, reverseLayout = true,
                        verticalArrangement = Arrangement.Bottom, contentPadding = padding) {
                        items(lines, key = { it.first }) { (fromBottom, line) ->
                            if (liveGrid != null && fromBottom < liveGrid.height && state.heldOutput == null) {
                                var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
                                DisposableEffect(fromBottom) { onDispose { wheelLayouts.remove(fromBottom) } }
                                val tap by rememberUpdatedState<(Offset) -> Unit> { at ->
                                    val textLayout = layout
                                    val anchor = textLayout?.let {
                                        val visualLine = it.getLineForVerticalPosition(at.y)
                                        val top = it.getLineTop(visualLine)
                                        val bottom = it.getLineBottom(visualLine)
                                        PaneEditAnchor(fromBottom, it.size.height, ((top + bottom) / 2).roundToInt(),
                                            (bottom - top).roundToInt())
                                    }
                                    val click = textLayout?.let { paneColumnAt(it, at) }?.let { column ->
                                        PaneMouseCell.onLiveRow(column, fromBottom, liveGrid.width, liveGrid.height)
                                    }
                                    onLiveTap(anchor, click)
                                }
                                val observeTap = remember { { at: Offset -> tap(at) } }
                                Text(line, Modifier.fillMaxWidth().observePaneTap(observeTap), style = style, softWrap = wrap,
                                    maxLines = if (wrap) Int.MAX_VALUE else 1, onTextLayout = {
                                        layout = it
                                        wheelLayouts[fromBottom] = it
                                    })
                            } else {
                                Text(line, style = style, softWrap = wrap, maxLines = if (wrap) Int.MAX_VALUE else 1)
                            }
                        }
                    }
                }
            }
        }
        if (state.pinnedTrim != null && vertical.canScrollBackward) {
            Button(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp), onClick = state::followLatest) {
                Text("Jump to latest")
            }
        }
    }
}

@Composable
private fun PaneToolbarTitle(title: String, modifier: Modifier) {
    key(title) {
        val scroll = rememberScrollState()
        val style = MaterialTheme.typography.titleSmall
        Box(modifier) {
            Text(title, Modifier.fillMaxWidth().horizontalScroll(scroll), maxLines = 1, softWrap = false,
                color = onTmuxGreen, style = style)
            if (scroll.maxValue > 0 && scroll.value == 0 && !scroll.isScrollInProgress) {
                // At rest show the ellipsis. The scrollable text beneath still handles drags and accessibility.
                Text(title, Modifier.matchParentSize().background(tmuxGreen).clearAndSetSemantics {},
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, color = onTmuxGreen, style = style)
            }
        }
    }
}

@Composable
internal fun terminalTextStyle(textSize: Int, colors: Boolean) =
    MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace,
        color = if (colors) terminalForeground else MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = textSize.sp, lineHeight = (textSize + 4).sp)

@Composable
internal fun terminalSurface(colors: Boolean) =
    if (colors) terminalBackground else MaterialTheme.colorScheme.surfaceVariant

internal fun TerminalLine.annotated(colors: Boolean): AnnotatedString {
    if (!colors || runs.isEmpty()) return AnnotatedString(text.trimEnd(' ', '\t').ifEmpty { " " })
    return buildAnnotatedString {
        append(text)
        for ((start, end, sgr) in runs) {
            val fg = sgr.foreground?.let(::fromRgb) ?: terminalForeground
            val bg = sgr.background?.let(::fromRgb)
            val foreground = if (sgr.inverse) bg ?: terminalBackground else fg
            val decoration = when {
                sgr.underline && sgr.strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                sgr.underline -> TextDecoration.Underline
                sgr.strike -> TextDecoration.LineThrough
                else -> null
            }
            addStyle(SpanStyle(
                color = if (sgr.faint) foreground.copy(alpha = 0.65f) else foreground,
                background = if (sgr.inverse) fg else bg ?: Color.Unspecified,
                fontWeight = if (sgr.bold) FontWeight.Bold else null,
                fontStyle = if (sgr.italic) FontStyle.Italic else null,
                textDecoration = decoration,
            ), start, end)
        }
    }
}

private fun AnnotatedString.withCursorAt(column: Int): AnnotatedString {
    val cell = terminalCursorSpan(text, column) ?: return this
    val replaceLastSpace = cell.padding == 0 && cell.end == text.length && text.lastOrNull() == ' '
    return buildAnnotatedString {
        // Give a cursor beyond the last glyph a drawable cell without inserting a cursor glyph.
        // A nonbreaking space keeps Android from trimming the highlighted end cell on wrapped rows.
        if (replaceLastSpace) {
            append(this@withCursorAt.subSequence(0, cell.start))
            append('\u00a0')
        } else {
            append(this@withCursorAt)
            if (cell.padding > 0) {
                append(" ".repeat(cell.padding - 1))
                append('\u00a0')
            }
        }
        addStyle(SpanStyle(color = terminalBackground, background = terminalCursorColor), cell.start, cell.end)
    }
}

private fun fromRgb(rgb: Int) = Color(rgb or 0xFF000000.toInt())
