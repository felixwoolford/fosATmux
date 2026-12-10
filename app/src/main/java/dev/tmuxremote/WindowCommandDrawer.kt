package dev.tmuxremote

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class CommandGroup(val label: String) { PANE("Pane"), WINDOW("Window"), SESSION("Session") }
private enum class NameAction(val field: String) {
    RENAME_WINDOW("Window name"), RENAME_SESSION("Session name");

    fun command(name: String): WindowCommand = when (this) {
        RENAME_WINDOW -> WindowCommand.RenameWindow(name)
        RENAME_SESSION -> WindowCommand.RenameSession(name)
    }
}

private enum class PickerKind(val title: String, val confirm: String) {
    MOVE_PANE("Move pane", "Move"), LAYOUT("Choose layout", "Apply"), MOVE_WINDOW("Move window to another session", "Move"),
}

private data class NameDraft(val action: NameAction, val text: String)
private data class CloseRequest(val pane: Pane, val kind: CloseTarget)
private data class PickerRequest(val source: PaneRef, val kind: PickerKind)
private data class PickerOption(val label: String, val command: WindowCommand, val detail: String? = null)
private data class Shortcut(val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

@Composable
internal fun WindowCommandDrawer(
    panes: List<Pane>, allPanes: List<Pane>, online: Boolean, busy: Boolean,
    onRun: suspend (PaneRef, WindowCommand) -> CommandFeedback,
    content: @Composable (openDrawer: () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    var running by remember { mutableStateOf(false) }
    val locked by rememberUpdatedState(running || busy)
    val drawer = rememberDrawerState(DrawerValue.Closed) { next -> next != DrawerValue.Closed || !locked }
    var picked by remember { mutableStateOf<PaneRef?>(null) }
    var targetMenu by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(CommandGroup.PANE) }
    var name by remember { mutableStateOf<NameDraft?>(null) }
    var closeRequest by remember { mutableStateOf<CloseRequest?>(null) }
    var picker by remember { mutableStateOf<PickerRequest?>(null) }
    var output by remember { mutableStateOf<CommandFeedback?>(null) }
    val defaultPane = panes.firstOrNull { it.activeInWindow } ?: panes.firstOrNull()
    val target = if (picked == null) defaultPane else panes.firstOrNull { it.ref == picked }
    val canRun = online && !locked && target != null
    val pickerSource = picker?.source ?: target?.ref
    val moveTargets = remember(allPanes, pickerSource) {
        pickerSource?.let { paneMoveTargets(allPanes, it) }.orEmpty()
    }
    val otherSessions = remember(allPanes, pickerSource) {
        pickerSource?.let { windowMoveTargets(allPanes, it) }.orEmpty()
    }

    LaunchedEffect(drawer.currentValue, defaultPane?.ref) {
        if (drawer.isOpen && picked == null) picked = defaultPane?.ref
        if (drawer.isClosed) targetMenu = false
    }
    fun close() {
        if (!locked) {
            keyboard?.hide()
            focus.clearFocus()
            scope.launch { drawer.close() }
        }
    }
    BackHandler(enabled = drawer.isOpen, onBack = ::close)

    fun submit(command: WindowCommand, ref: PaneRef? = target?.ref) {
        if (ref == null || !online || locked || running || panes.none { it.ref == ref }) return
        running = true
        output = null
        keyboard?.hide()
        focus.clearFocus()
        scope.launch {
            try {
                val result = onRun(ref, command)
                output = result
                if (!result.failed && (command is WindowCommand.RenameWindow || command is WindowCommand.RenameSession)) name = null
            } finally {
                running = false
            }
        }
    }

    fun requestClose(kind: CloseTarget) {
        if (canRun) {
            keyboard?.hide()
            focus.clearFocus()
            closeRequest = CloseRequest(target, kind)
        }
    }

    fun openPicker(kind: PickerKind) {
        if (canRun) {
            keyboard?.hide()
            focus.clearFocus()
            picker = PickerRequest(target.ref, kind)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val drawerWidth = minOf(360.dp, (maxWidth - 24.dp).coerceAtLeast(0.dp))
        ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = !locked && (drawer.isOpen || panes.isNotEmpty()), drawerContent = {
            ModalDrawerSheet(Modifier.width(drawerWidth).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("tmux commands", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = ::close, enabled = !locked) { Text("Close") }
                    }
                    val currentWindow = panes.firstOrNull()
                    if (currentWindow != null) {
                        Text("${currentWindow.sessionName} / ${currentWindow.windowName}", style = MaterialTheme.typography.bodySmall)
                    }
                    Box {
                        OutlinedButton(onClick = { targetMenu = true }, enabled = !locked && panes.isNotEmpty()) {
                            Text(target?.let { "Target: ${it.title}" } ?: "Choose a target pane")
                        }
                        DropdownMenu(targetMenu, onDismissRequest = { targetMenu = false }) {
                            for (pane in panes) {
                                DropdownMenuItem(text = { Text(pane.title + if (pane.activeInWindow) " (active)" else "") }, onClick = {
                                    if (pane.ref != target?.ref) {
                                        output = null
                                        name = null
                                    }
                                    picked = pane.ref
                                    targetMenu = false
                                })
                            }
                        }
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        for ((index, option) in CommandGroup.entries.withIndex()) {
                            SegmentedButton(selected = group == option, enabled = !locked, icon = {},
                                shape = SegmentedButtonDefaults.itemShape(index, CommandGroup.entries.size),
                                onClick = {
                                    if (group != option) name = null
                                    group = option
                                }) { Text(option.label) }
                        }
                    }
                    val shortcuts = when (group) {
                        CommandGroup.PANE -> listOf(
                            Shortcut("Split beside") { submit(WindowCommand.Split(sideBySide = true)) },
                            Shortcut("Split below") { submit(WindowCommand.Split(sideBySide = false)) },
                            Shortcut("Move pane…", enabled = panes.size > 1 || moveTargets.isNotEmpty()) {
                                openPicker(PickerKind.MOVE_PANE)
                            },
                            Shortcut("Close pane") { requestClose(CloseTarget.PANE) },
                        )
                        CommandGroup.WINDOW -> listOf(
                            Shortcut("Rename window") { name = NameDraft(NameAction.RENAME_WINDOW, target?.windowName.orEmpty()) },
                            Shortcut("Choose layout") { openPicker(PickerKind.LAYOUT) },
                            Shortcut("Move to another session…", enabled = otherSessions.isNotEmpty()) { openPicker(PickerKind.MOVE_WINDOW) },
                            Shortcut("Close window") { requestClose(CloseTarget.WINDOW) },
                        )
                        CommandGroup.SESSION -> listOf(
                            Shortcut("Rename session") { name = NameDraft(NameAction.RENAME_SESSION, target?.sessionName.orEmpty()) },
                            Shortcut("Close session") { requestClose(CloseTarget.SESSION) },
                        )
                    }
                    ShortcutGrid(shortcuts, canRun)
                    name?.let { draft ->
                        OutlinedTextField(draft.text, { name = draft.copy(text = it.take(120)) },
                            Modifier.fillMaxWidth(), enabled = !locked,
                            label = { Text(draft.action.field) }, singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { submit(draft.action.command(draft.text)) },
                                enabled = canRun && draft.text.isNotBlank()) { Text("Rename") }
                            TextButton(onClick = { name = null }, enabled = !locked) { Text("Cancel") }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(input, { input = it.take(4000) }, Modifier.weight(1f), enabled = !locked,
                            label = { Text("tmux command") }, placeholder = { Text("list-panes") }, prefix = { Text(": ") },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (input.isNotBlank()) submit(WindowCommand.Raw(input)) }))
                        Button(onClick = { submit(WindowCommand.Raw(input)) }, enabled = canRun && input.isNotBlank()) { Text("Run") }
                    }
                    if (running || output != null) HorizontalDivider()
                    if (running) Text("Running…", style = MaterialTheme.typography.bodyMedium)
                    output?.let { result ->
                        SelectionContainer {
                            Text(result.text, Modifier.fillMaxWidth(), fontFamily = FontFamily.Monospace,
                                color = if (result.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }) {
            content { scope.launch { drawer.open() } }
        }
    }
    picker?.let { request ->
        val source = panes.firstOrNull { it.ref == request.source }
        val isLastWindow = allPanes.none { it.ref.sessionKey == request.source.sessionKey && it.ref.window != request.source.window }
        val choices = when (request.kind) {
            PickerKind.MOVE_PANE -> buildList {
                if (panes.size > 1) add(PickerOption("New window", WindowCommand.BreakPane, "In this session"))
                for (pane in moveTargets) {
                    add(PickerOption("${pane.windowIndex} · ${pane.windowName}", WindowCommand.MovePane(pane.ref), pane.sessionName))
                }
            }
            PickerKind.LAYOUT -> LayoutPreset.entries.map { PickerOption(it.label, WindowCommand.ChooseLayout(it)) }
            PickerKind.MOVE_WINDOW -> otherSessions.map { PickerOption(it.sessionName, WindowCommand.MoveWindow(it.ref)) }
        }
        val description = when {
            source == null -> "The original target is no longer available."
            request.kind == PickerKind.MOVE_PANE && panes.size == 1 ->
                if (isLastWindow) "Moving the only pane will close its original window and session."
                else "Moving the only pane will close its original window."
            request.kind == PickerKind.MOVE_WINDOW && isLastWindow -> "Moving the last window will close its original session."
            else -> null
        }
        key(request) {
            CommandPicker(request.kind, choices, description, online && !locked && source != null,
                onCancel = { picker = null }, onConfirm = { command ->
                    picker = null
                    submit(command, request.source)
                })
        }
    }
    closeRequest?.let { request ->
        val current = panes.firstOrNull { it.ref == request.pane.ref }
        val canConfirm = online && !locked && current != null
        val pane = current ?: request.pane
        val heading = when (request.kind) {
            CloseTarget.PANE -> "${pane.title} · ${pane.displayId}"
            CloseTarget.WINDOW -> "${pane.sessionName} / ${pane.windowIndex} · ${pane.windowName}"
            CloseTarget.SESSION -> pane.sessionName
        }
        val detail = if (current == null) "This target is no longer available." else when (request.kind) {
            CloseTarget.PANE -> if (panes.size == 1) {
                "This is the last pane in its window. Closing it also closes the window. Its running program may stop."
            } else "Only this pane will close. Its running program may stop."
            CloseTarget.WINDOW -> "This closes all panes in the window and removes it from any linked sessions."
            CloseTarget.SESSION -> "This closes the session and its unshared windows."
        }
        AlertDialog(
            onDismissRequest = { closeRequest = null },
            title = { Text("Close ${request.kind.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(heading, style = MaterialTheme.typography.titleSmall)
                    if (request.kind == CloseTarget.PANE) Text("Session: ${pane.sessionName}")
                    Text(detail)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    closeRequest = null
                    submit(WindowCommand.Close(request.kind), request.pane.ref)
                }, enabled = canConfirm, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Close ${request.kind.label}")
                }
            },
            dismissButton = { TextButton(onClick = { closeRequest = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CommandPicker(
    kind: PickerKind, choices: List<PickerOption>, description: String?, enabled: Boolean,
    onCancel: () -> Unit, onConfirm: (WindowCommand) -> Unit,
) {
    var selected by remember { mutableStateOf<WindowCommand?>(null) }
    val choice = choices.firstOrNull { it.command == selected }
    AlertDialog(onDismissRequest = onCancel, title = { Text(kind.title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (choices.isEmpty()) Text("No available destinations.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp).selectableGroup()) {
                items(choices) { option ->
                    val checked = selected == option.command
                    Row(Modifier.fillMaxWidth().selectable(selected = checked, enabled = enabled, role = Role.RadioButton,
                        onClick = { selected = option.command }).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RadioButton(selected = checked, onClick = null, enabled = enabled)
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(option.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            option.detail?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { choice?.let { onConfirm(it.command) } },
            enabled = enabled && choice != null) { Text(kind.confirm) }
    }, dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } })
}

@Composable
private fun ShortcutGrid(shortcuts: List<Shortcut>, enabled: Boolean) {
    Column {
        for (row in shortcuts.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (action in row) {
                    TextButton(onClick = action.onClick, modifier = Modifier.weight(1f), enabled = enabled && action.enabled) {
                        Text(action.label, textAlign = TextAlign.Center)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
