package dev.tmuxremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Opt-in integration test against the disposable fixture in scripts/test-ssh.sh. */
class SshTmuxIntegrationTest {
    @Test fun authenticatesPinsHostAndRestoresPaneAfterDrop() {
        val env = System.getenv()
        val port = env["TMUX_TEST_SSH_PORT"]?.toIntOrNull()
        assumeTrue("Run scripts/test-ssh.sh to start the loopback fixture", port != null)
        val directory = env.getValue("TMUX_TEST_SOCKET_DIR")
        val hostKey = File(env.getValue("TMUX_TEST_SSH_HOST_KEY")).readText().split(' ')[1]
        val fingerprint = fingerprintOf(Base64.getDecoder().decode(hostKey))
        val identity = identity()
        File(env.getValue("TMUX_TEST_SSH_AUTHORIZED_KEYS")).writeText(identity.authorizedKey + "\n")
        val paneDir = File(directory, "files ' ? * \\")
        val childDir = File(paneDir, "question?")
        check(childDir.mkdirs())
        File(childDir, "hello.txt").writeText("fixture")
        File(paneDir, "README.txt").writeText("fixture")
        localTmux(directory, "new-session", "-d", "-s", "agent test", "-n", "coding window", "-x", "180", "-y", "24", "-c", paneDir.path,
            "stty -echo; printf 'agent ready\\n'; cat")
        try {
            DropProxy(port!!).use { proxy ->
                val host = SshHost("127.0.0.1", proxy.port, env.getValue("TMUX_TEST_SSH_USER"), fingerprint)
                SshClient(host.copy(fingerprint = "SHA256:" + "A".repeat(43)), identity).use { wrong ->
                    assertThrows(HostKeyRejected::class.java) { wrong.execute("true") }
                }
                SshClient(host, identity()).use { wrong ->
                    assertThrows(LoginRejected::class.java) { wrong.execute("true") }
                }
                SshClient(host, identity).use { ssh ->
                    val tmux = Tmux(ssh::execute)
                    val pane = tmux.listPanes().single()
                    assertEquals("agent test", pane.sessionName)
                    assertEquals("coding window", pane.windowName)
                    assertTrue((pane.sessionCreatedAt ?: 0) > 0)
                    await { tmux.capture(pane.ref).contains("agent ready") }
                    val path = tmux.currentDirectory(pane.ref)
                    assertEquals(paneDir.canonicalPath, path)
                    assertEquals(listOf(DirectoryEntry(childDir.name, EntryKind.DIRECTORY), DirectoryEntry("README.txt", EntryKind.FILE)),
                        ssh.listDirectory(path).entries)
                    assertEquals(listOf(DirectoryEntry("hello.txt", EntryKind.FILE)),
                        ssh.listDirectory(remoteChild(path!!, childDir.name)).entries)
                    assertThrows(IOException::class.java) { ssh.listDirectory(remoteChild(path, "README.txt")) }
                    assertEquals(path, tmux.currentDirectory(pane.ref))
                    val reply = "Literal 'quote' \"double\" \\ \$HOME ; #{pane_id} %1 & π 日本語"
                    tmux.send(pane.ref, reply)
                    await { tmux.capture(pane.ref).lineSequence().any { it == reply } }
                    tmux.split(pane.ref, sideBySide = true)
                    val columns = tmux.listPanes().sortedBy { it.geometry.left }
                    assertEquals(2, columns.size)
                    assertEquals(pane.ref, columns[0].ref)
                    assertEquals(columns[0].geometry.width + 1, columns[1].geometry.left)
                    assertEquals(columns[0].geometry.top, columns[1].geometry.top)
                    val swap = WindowCommand.SwapPanes(columns[1].ref)
                    tmux.manageWindow(pane.ref, swap)
                    assertEquals(columns.map { it.ref }.reversed(), tmux.listPanes().sortedBy { it.geometry.left }.map { it.ref })
                    tmux.manageWindow(pane.ref, swap)
                    tmux.split(pane.ref, sideBySide = false)
                    val mixed = tmux.listPanes()
                    assertEquals(3, mixed.size)
                    assertTrue(mixed.all { it.geometry.fitsWindow() && !it.geometry.zoomed })
                    val leftColumn = mixed.filter { it.geometry.left == 0 }.sortedBy { it.geometry.top }
                    assertEquals(2, leftColumn.size)
                    assertEquals(leftColumn[0].geometry.height + 1, leftColumn[1].geometry.top)
                    tmux.manageWindow(pane.ref, WindowCommand.ChooseLayout(LayoutPreset.EVEN_HORIZONTAL))
                    assertTrue(tmux.listPanes().all { it.geometry.top == 0 })
                    tmux.toggleZoom(pane.ref)
                    assertTrue(tmux.listPanes().all { it.geometry.zoomed })
                    tmux.toggleZoom(pane.ref)

                    proxy.dropConnections()
                    val resumed = awaitValue {
                        try { tmux.listPanes().single { it.ref == pane.ref } } catch (_: SshDisconnected) { null }
                    }
                    assertEquals(pane.ref, resumed.ref)
                    assertEquals(1, tmux.capture(resumed.ref).lineSequence().count { it == reply })

                    localTmux(directory, "kill-server")
                    await { tmux.listPanes().isEmpty() }
                    assertEquals("replacement", tmux.newSession("replacement"))
                    val replacement = tmux.listPanes().single().ref
                    assertEquals(pane.ref.pane, replacement.pane)
                    assertThrows(PaneGone::class.java) { tmux.split(pane.ref, sideBySide = true) }
                    assertEquals(1, tmux.listPanes().size)

                    localTmux(directory, "new-session", "-d", "-s", "key probe",
                        "stty raw -echo; printf '\\033[1;38;2;41;132;210;48;2;30;50;70mkey probe ready   \\033[0m\\r\\n'; " +
                            "od -An -tx1 -N 8; sleep 30")
                    val probe = tmux.listPanes().single { it.sessionName == "key probe" }.ref
                    // Defaults must use the drawer's exact pane, not another session's current window.
                    assertEquals("key probe|${probe.pane}", tmux.runWindowCommand(probe, "display-message -p '#{session_name}|#{pane_id}'"))
                    tmux.renameWindow(probe, "probe's window")
                    assertEquals("probe's window", tmux.listPanes().single { it.ref == probe }.windowName)
                    assertThrows(TmuxError::class.java) { tmux.runWindowCommand(probe, "not-a-tmux-command") }
                    await { tmux.capture(probe).contains("key probe ready") }
                    val styled = parseTerminalSnapshot(tmux.capture(probe, styled = true)).first { it.text.startsWith("key probe ready") }
                    assertTrue(styled.runs.any { it.style.bold && it.style.foreground == 0x2984D2 && it.style.background == 0x1E3246 })
                    tmux.runKeyMacro(probe, PaneKeyMacro.parse(":Escape send esc enter"))
                    await { tmux.capture(probe).lineSequence().any { it.trim() == "45 73 63 61 70 65 1b 0d" } }

                    localTmux(directory, "new-session", "-d", "-s", "paste probe",
                        "stty raw -echo; printf '\\033[?2004hpaste probe ready\\r\\n'; od -An -tx1 -v -N 23; sleep 30")
                    val pasteProbe = tmux.listPanes().single { it.sessionName == "paste probe" }.ref
                    await { tmux.capture(pasteProbe).contains("paste probe ready") }
                    val pasteMode = tmux.runWindowCommand(pasteProbe, "display-message -p '#{bracket_paste_flag}'")
                    if (pasteMode.isEmpty()) {
                        // An older tmux can't verify the mode; refuse rather than deliver raw newlines.
                        assertThrows(TmuxError::class.java) {
                            tmux.send(pasteProbe, "one\n\t'two'\n", appendEnter = false)
                        }
                    } else {
                        assertEquals("1", pasteMode)
                        tmux.send(pasteProbe, "one\n\t'two'\n", appendEnter = false)
                        await {
                            val output = tmux.capture(pasteProbe)
                            output.contains("1b 5b 32 30 30 7e 6f 6e 65 0a 09 27 74 77 6f 27") &&
                                output.contains("0a 1b 5b 32 30 31 7e")
                        }
                    }
                    tmux.manageWindow(pasteProbe, WindowCommand.Close(CloseTarget.SESSION))

                    localTmux(directory, "new-session", "-d", "-s", "mouse probe", "-x", "80", "-y", "24",
                        "stty raw -echo; printf '\\033[?1002h\\033[?1006hmouse probe ready\\r\\n'; od -An -tx1 -v -N 31; sleep 30")
                    val mouse = tmux.listPanes().single { it.sessionName == "mouse probe" }
                    val cell = PaneMouseCell(10, 3, mouse.geometry.width, mouse.geometry.height)
                    await { tmux.capture(mouse.ref).contains("mouse probe ready") }
                    assertThrows(TmuxError::class.java) { tmux.click(mouse.ref, cell.copy(width = cell.width + 1)) }
                    assertThrows(TmuxError::class.java) { tmux.click(probe, cell) }
                    assertTrue(tmux.captureFocused(mouse.ref).sgrMouse)
                    tmux.click(mouse.ref, cell)
                    tmux.wheel(mouse.ref, cell, -1)
                    await {
                        val bytes = tmux.capture(mouse.ref).lineSequence().map { it.trim() }.toSet()
                        "1b 5b 3c 30 3b 31 31 3b 34 4d 1b 5b 3c 30 3b 31" in bytes &&
                            "31 3b 34 6d 1b 5b 3c 36 35 3b 31 31 3b 34 4d" in bytes
                    }
                    tmux.manageWindow(mouse.ref, WindowCommand.Close(CloseTarget.SESSION))

                    tmux.newWindow(probe)
                    val created = tmux.listPanes().single { it.ref.session == probe.session && it.ref.window != probe.window }
                    assertEquals("key probe", created.sessionName)
                    val activeWindow = tmux.runWindowCommand(probe, "list-windows -F '#{window_active}:#{window_id}'")
                        .lineSequence().single { it.startsWith("1:") }.substringAfter(':')
                    assertEquals(probe.window, activeWindow)
                    val order = listOf(probe.window, created.ref.window)
                    tmux.manageWindow(probe, WindowCommand.ReorderWindows(order, probe.window, created.ref.window))
                    assertEquals(order.reversed(), tmux.listPanes().filter { it.ref.sessionKey == probe.sessionKey }
                        .sortedBy { it.windowIndex }.map { it.ref.window })
                    assertEquals(probe.window, tmux.runWindowCommand(probe, "list-windows -F '#{window_active}:#{window_id}'")
                        .lineSequence().single { it.startsWith("1:") }.substringAfter(':'))
                    assertEquals("cleanup session", tmux.newSession("cleanup session"))
                    val cleanup = tmux.listPanes().single { it.sessionName == "cleanup session" }.ref
                    tmux.manageWindow(cleanup, WindowCommand.RenameSession("drawer renamed"))
                    tmux.split(cleanup, sideBySide = true)
                    val child = tmux.listPanes().single { it.ref.windowKey == cleanup.windowKey && it.ref != cleanup }.ref
                    tmux.newWindow(cleanup)
                    val extra = tmux.listPanes().single { it.ref.session == cleanup.session && it.ref.window != cleanup.window }.ref
                    tmux.manageWindow(child, WindowCommand.MovePane(extra))
                    assertEquals(listOf(cleanup), tmux.listPanes().filter { it.ref.windowKey == cleanup.windowKey }.map { it.ref })
                    assertEquals(extra.windowKey, tmux.listPanes().single { it.ref.pane == child.pane }.ref.windowKey)
                    tmux.manageWindow(extra, WindowCommand.MoveWindow(probe))
                    val moved = tmux.listPanes().filter { it.ref.window == extra.window }.map { it.ref }
                    assertEquals(setOf(extra.pane, child.pane), moved.map { it.pane }.toSet())
                    assertTrue(moved.all { it.session == probe.session })
                    tmux.manageWindow(moved.single { it.pane == child.pane }, WindowCommand.Close(CloseTarget.PANE))
                    tmux.manageWindow(moved.single { it.pane == extra.pane }, WindowCommand.Close(CloseTarget.WINDOW))
                    assertEquals(listOf(cleanup), tmux.listPanes().filter { it.ref.session == cleanup.session }.map { it.ref })
                    tmux.manageWindow(cleanup, WindowCommand.Close(CloseTarget.SESSION))
                    assertTrue(tmux.listPanes().none { it.ref.session == cleanup.session })
                    assertEquals("key probe", tmux.listPanes().single { it.ref == probe }.sessionName)
                }
            }
        } finally {
            runCatching { localTmux(directory, "kill-server") }
        }
    }

    @Test fun observesOnlyTheFocusedPaneWithoutResizingOrInterruptingSsh() = runBlocking {
        val env = System.getenv()
        val port = env["TMUX_TEST_SSH_PORT"]?.toIntOrNull()
        assumeTrue("Run scripts/test-ssh.sh to start the loopback fixture", port != null)
        val directory = env.getValue("TMUX_TEST_SOCKET_DIR")
        val fingerprint = fingerprintOf(Base64.getDecoder().decode(File(env.getValue("TMUX_TEST_SSH_HOST_KEY")).readText().split(' ')[1]))
        val identity = identity()
        File(env.getValue("TMUX_TEST_SSH_AUTHORIZED_KEYS")).writeText(identity.authorizedKey + "\n")
        val host = SshHost("127.0.0.1", port!!, env.getValue("TMUX_TEST_SSH_USER"), fingerprint)
        val fixture = "pane event probe"
        localTmux(directory, "new-session", "-d", "-s", fixture, "-x", "137", "-y", "42", "stty -echo; printf 'ready\\n'; exec cat")
        try {
            localTmux(directory, "split-window", "-d", "-t", fixture, "stty -echo; printf 'ready\\n'; exec cat")
            SshClient(host, identity).use { ssh ->
                val tmux = Tmux(ssh::execute)
                val panes = tmux.listPanes().filter { it.sessionName == fixture }.sortedBy { it.paneIndex }
                assertEquals(2, panes.size)
                val (focus, other) = panes
                await { panes.all { tmux.capture(it.ref).contains("ready") } }
                val geometry = panes.associate { it.ref to it.geometry }
                ssh.paneEventChannel(focus.ref).use { channel ->
                    val events = withTimeout(5_000) {
                        runInterruptible(Dispatchers.IO) { channel.start().also { it.subscribe(setOf(other.ref.pane)) } }
                    }
                    assertEquals(geometry, tmux.listPanes().filter { it.sessionName == fixture }.associate { it.ref to it.geometry })
                    // Output on the sibling must not wake the focused observer.
                    tmux.send(other.ref, "unwatched event")
                    await { tmux.capture(other.ref).contains("unwatched event") }
                    assertNull(withTimeoutOrNull(250) { runInterruptible(Dispatchers.IO) { events.awaitChange() } })
                    tmux.send(focus.ref, "watched event")
                    withTimeout(1_500) { runInterruptible(Dispatchers.IO) { events.awaitChange() } }
                    assertTrue(tmux.capture(focus.ref).contains("watched event"))
                }
                await { ssh.execute("tmux list-clients -F '#{client_control_mode}'").stdout.lineSequence().none { it == "1" } }
                assertEquals(geometry, tmux.listPanes().filter { it.sessionName == fixture }.associate { it.ref to it.geometry })
            }
        } finally {
            runCatching { localTmux(directory, "kill-server") }
        }
    }

    @Test fun waitsForPaneOutputWithoutAttachingAndCleansUpOnChannelClose() = runBlocking {
        val env = System.getenv()
        val port = env["TMUX_TEST_SSH_PORT"]?.toIntOrNull()
        assumeTrue("Run scripts/test-ssh.sh to start the loopback fixture", port != null)
        val directory = env.getValue("TMUX_TEST_SOCKET_DIR")
        val fingerprint = fingerprintOf(Base64.getDecoder().decode(File(env.getValue("TMUX_TEST_SSH_HOST_KEY")).readText().split(' ')[1]))
        val identity = identity()
        File(env.getValue("TMUX_TEST_SSH_AUTHORIZED_KEYS")).writeText(identity.authorizedKey + "\n")
        val host = SshHost("127.0.0.1", port!!, env.getValue("TMUX_TEST_SSH_USER"), fingerprint)
        val fixture = "detached event probe"
        localTmux(directory, "new-session", "-d", "-s", fixture, "-x", "137", "-y", "42", "stty -echo; printf 'ready\\n'; exec cat")
        try {
            localTmux(directory, "split-window", "-d", "-t", fixture, "stty -echo; printf 'ready\\n'; exec cat")
            SshClient(host, identity).use { ssh ->
                val tmux = Tmux(ssh::execute)
                val (focus, other) = tmux.listPanes().filter { it.sessionName == fixture }.sortedBy { it.paneIndex }
                await { listOf(focus, other).all { tmux.capture(it.ref).contains("ready") } }
                val versionProbe = ssh.execute("tmux display-message -p -t '${focus.ref.target}' '#{pane_output_generation}'")
                assumeTrue("tmux must support pane events", versionProbe.stdout.trim().toULongOrNull() != null)
                fun attachment() = ssh.execute("tmux display-message -p -t '${focus.ref.target}' " +
                    "'#{session_attached}:#{session_last_attached}:#{window_width}:#{window_height}'").stdout
                fun waiters() = ssh.execute("tmux wait-for -E -l pane-activity").also { assertEquals(0, it.status) }.stdout
                val original = attachment()
                ssh.paneEventChannel(focus.ref).use { channel ->
                    val feed = withTimeout(5_000) {
                        runInterruptible(Dispatchers.IO) { channel.startDetached().also { it.awaitReady() } }
                    }
                    await { waiters().contains("event pane-activity waiting:") }
                    assertEquals(original, attachment())
                    tmux.send(other.ref, "sibling output")
                    await { tmux.capture(other.ref).contains("sibling output") }
                    assertNull(withTimeoutOrNull(250) { runInterruptible(Dispatchers.IO) { feed.awaitChange() } })
                    for (marker in listOf("first watched output", "second watched output")) {
                        tmux.send(focus.ref, marker)
                        withTimeout(1_500) { runInterruptible(Dispatchers.IO) { feed.awaitChange() } }
                        assertTrue(tmux.capture(focus.ref).contains(marker))
                    }
                    await { waiters().contains("event pane-activity waiting:") }
                    assertEquals(original, attachment())
                }
                await { waiters().isBlank() }
                assertEquals(original, attachment())
            }
        } finally {
            runCatching { localTmux(directory, "kill-server") }
        }
    }

    private fun identity() = SshIdentity(KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    })

    private fun localTmux(directory: String, vararg args: String) {
        val process = ProcessBuilder("tmux", "-f", "/dev/null", *args).redirectErrorStream(true).run {
            environment()["TMUX_TMPDIR"] = directory
            environment().remove("TMUX")
            start()
        }
        assertTrue("tmux did not exit", process.waitFor(8, TimeUnit.SECONDS))
        assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
    }

    private fun await(predicate: () -> Boolean) = awaitValue { true.takeIf { predicate() } }
    private fun <T> awaitValue(call: () -> T?): T {
        repeat(30) {
            call()?.let { return it }
            Thread.sleep(100)
        }
        error("Condition did not become true")
    }
}

private class DropProxy(private val upstreamPort: Int) : AutoCloseable {
    private val address = InetAddress.getByName("127.0.0.1")
    private val listener = ServerSocket(0, 8, address)
    val port: Int get() = listener.localPort
    private val connections = mutableSetOf<Socket>()

    init {
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                val downstream = try { listener.accept() } catch (_: IOException) { break }
                val upstream = try { Socket(address, upstreamPort) } catch (_: IOException) {
                    downstream.close()
                    continue
                }
                synchronized(connections) {
                    connections.add(downstream)
                    connections.add(upstream)
                }
                relay(downstream, upstream)
                relay(upstream, downstream)
            }
        }
    }

    private fun relay(from: Socket, to: Socket) {
        thread(isDaemon = true) {
            try { from.getInputStream().copyTo(to.getOutputStream()) } catch (_: IOException) {
                // Disconnects are deliberate in this fixture.
            } finally {
                from.close()
                to.close()
                synchronized(connections) { connections.removeAll(listOf(from, to)) }
            }
        }
    }

    fun dropConnections() = synchronized(connections) {
        for (socket in connections) socket.close()
        connections.clear()
    }

    override fun close() {
        listener.close()
        dropConnections()
    }
}
