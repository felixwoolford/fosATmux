package dev.tmuxremote

internal enum class SessionSort(val label: String) {
    NAME("Name"),
    ACCESSED("Last accessed"),
    CREATED("Creation date"),
}

internal data class SessionListing(
    val key: String,
    val name: String,
    val createdAt: Long?,
    val accessedAt: Long?,
    val windows: List<List<Pane>>,
)

internal data class WindowTab(val key: String, val index: Int, val name: String) {
    val id: String get() = key.substringAfterLast(' ')
}

internal fun windowTabs(panes: List<Pane>, currentWindow: String): List<WindowTab> {
    val sessionKey = currentWindow.substringBeforeLast(' ')
    return panes.asSequence().filter { it.ref.sessionKey == sessionKey }
        .distinctBy { it.ref.windowKey }
        .map { WindowTab(it.ref.windowKey, it.windowIndex, it.windowName) }
        .sortedBy { it.index }.toList()
}

private val windowOrder = compareBy<Pane> { it.sessionName.lowercase() }.thenBy { it.sessionName }
    .thenBy { it.windowIndex }.thenBy { it.paneIndex }

internal fun paneMoveTargets(panes: List<Pane>, source: PaneRef): List<Pane> =
    panes.asSequence().filter { it.ref.server == source.server && it.ref.window != source.window }
        .sortedWith(windowOrder).distinctBy { it.ref.windowKey }.toList()

internal fun windowMoveTargets(panes: List<Pane>, source: PaneRef): List<Pane> {
    // A window can already be linked into another session, even if it isn't that session's active window.
    val linkedSessions = panes.asSequence().filter { it.ref.server == source.server && it.ref.window == source.window }
        .map { it.ref.session }.toSet()
    return panes.asSequence().filter { it.ref.server == source.server && it.ref.session != source.session &&
        it.ref.session !in linkedSessions }.sortedWith(windowOrder).distinctBy { it.ref.sessionKey }.toList()
}

internal fun mostRecentWindow(panes: List<Pane>, lastOpened: (String) -> Long?): PaneRef? {
    // Access wins; creation time breaks ties and covers sessions that have never been opened.
    val session = listSessions(panes, SessionSort.CREATED, lastOpened).maxByOrNull { it.accessedAt ?: Long.MIN_VALUE }
    // The windows are sorted by tmux index: use 0 if present, otherwise the first index in use.
    return session?.windows?.firstOrNull()?.firstOrNull()?.ref
}

internal fun listSessions(panes: List<Pane>, order: SessionSort, lastOpened: (String) -> Long?): List<SessionListing> {
    val byName = compareBy<SessionListing> { it.name.lowercase() }.thenBy { it.name }.thenBy { it.key }
    val comparator = when (order) {
        SessionSort.NAME -> byName
        SessionSort.ACCESSED -> compareByDescending<SessionListing> { it.accessedAt }.then(byName)
        SessionSort.CREATED -> compareByDescending<SessionListing> { it.createdAt }.then(byName)
    }
    return panes.groupBy { it.ref.sessionKey }.map { (key, group) ->
        val first = group.first()
        val access = listOfNotNull(first.sessionLastAttachedAt, lastOpened(key)).maxOrNull()
        val windows = group.groupBy { it.ref.windowKey }.values.sortedBy { it.first().windowIndex }
        SessionListing(key, first.sessionName, first.sessionCreatedAt, access, windows)
    }.sortedWith(comparator)
}
