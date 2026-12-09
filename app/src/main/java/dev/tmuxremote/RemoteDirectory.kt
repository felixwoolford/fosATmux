package dev.tmuxremote

internal sealed interface DirectoryTarget {
    data object Pane : DirectoryTarget
    data object Home : DirectoryTarget
    data class Path(val value: String) : DirectoryTarget
}

internal enum class EntryKind(val label: String) { DIRECTORY("Folder"), LINK("Link"), FILE("File") }
internal data class DirectoryEntry(val name: String, val kind: EntryKind)
internal data class DirectoryListing(val path: String, val entries: List<DirectoryEntry>, val truncated: Boolean) {
    fun visibleEntries(showHidden: Boolean): List<DirectoryEntry> =
        if (showHidden) entries else entries.filterNot { it.name.startsWith('.') }
}

internal fun isAbsoluteRemotePath(path: String): Boolean = path.startsWith('/') && '\u0000' !in path

internal fun remoteParent(path: String): String? = path.trimEnd('/').let {
    if (it.isEmpty()) null else it.substringBeforeLast('/').ifEmpty { "/" }
}

internal fun isRemoteEntryName(name: String): Boolean =
    name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

internal fun remoteChild(path: String, name: String): String {
    require(isAbsoluteRemotePath(path) && isRemoteEntryName(name))
    return "${path.trimEnd('/')}/$name"
}

internal fun sftpDirectoryArgument(path: String): String = buildString {
    require(isAbsoluteRemotePath(path))
    for (c in path.trimEnd('/')) {
        // JSch treats these as glob characters even though the path came from the server.
        if (c == '*' || c == '?' || c == '\\') append('\\')
        append(c)
    }
    // File paths would otherwise list the matching file rather than fail as a non-directory.
    append('/')
}

internal fun displayRemotePath(path: String): String = buildString {
    for (c in path) {
        when (c) {
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(if (c.isISOControl()) '\uFFFD' else c)
        }
    }
}
