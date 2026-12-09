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

    @Test fun displaysLineBreaksWithoutChangingPaths() {
        assertEquals("/p/name\\nwith\\tspace", displayRemotePath("/p/name\nwith\tspace"))
    }
}
