package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteDirectoryTest {
    @Test fun navigatesLiteralNamesAndStopsAtRoot() {
        val child = remoteChild("/projects/", "user's folder *?[1]\\")
        assertEquals("/projects/user's folder *?[1]\\", child)
        assertEquals("/projects", remoteParent(child))
        assertEquals("/", remoteParent("/projects/"))
        assertEquals(null, remoteParent("/"))
        assertThrows(IllegalArgumentException::class.java) { remoteChild("/projects", "../other") }
        assertFalse(isRemoteEntryName(".."))
    }

    @Test fun escapesSftpGlobsAndLeavesOtherCharactersAlone() {
        assertEquals("/files \\?/dir with \\* \\\\/", sftpDirectoryArgument("/files ?/dir with * \\"))
        assertEquals("/", sftpDirectoryArgument("/"))
        assertThrows(IllegalArgumentException::class.java) { sftpDirectoryArgument("relative") }
    }

    @Test fun hidesDotfilesAndDotFoldersUnlessEnabled() {
        val entries = listOf(DirectoryEntry(".git", EntryKind.DIRECTORY), DirectoryEntry("src", EntryKind.DIRECTORY),
            DirectoryEntry(".env", EntryKind.FILE), DirectoryEntry("build.gradle.kts", EntryKind.FILE))
        val listing = DirectoryListing("/project", entries, truncated = false)
        assertEquals(listOf(entries[1], entries[3]), listing.visibleEntries(showHidden = false))
        assertEquals(entries, listing.visibleEntries(showHidden = true))
    }

    @Test fun displaysLineBreaksWithoutChangingPaths() {
        assertEquals("/p/name\\nwith\\tspace", displayRemotePath("/p/name\nwith\tspace"))
    }
}
