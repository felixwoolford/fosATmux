package dev.tmuxremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HostProfilesTest {
    private val first = SshHost("first.example", 22, "dev", "SHA256:" + "A".repeat(43))
    private val second = SshHost("second.example", 2222, "agent", "SHA256:" + "B".repeat(43))
    private val firstPane = PaneRef("123:456", "\$0", "@0", "%0")
    // A different host may use the same tmux target IDs.
    private val secondPane = firstPane.copy(pane = "%1")
    private val legacy = mapOf(
        "address" to first.address, "port" to first.port, "user" to first.user,
        "fingerprint" to first.fingerprint, "pane" to firstPane.savedValue(),
    )

    @Test fun migratesExistingHostAndPane() {
        val migrated = HostProfiles.decode(legacy)
        val saved = migrated.active!!
        assertEquals(first, saved.ssh)
        assertEquals(firstPane, saved.pane)
        assertEquals(listOf(saved), migrated.hosts)
        assertEquals(migrated, HostProfiles.decode(migrated.encode()))
        assertTrue("address" !in migrated.encode())
    }

    @Test fun switchesAndRestoresEachHostsPaneAcrossRestarts() {
        val a = HostProfiles.decode(legacy)
        val aId = a.activeId!!
        val b = a.save(null, second)
        val bId = b.activeId!!
        assertNotEquals(aId, bId)
        assertEquals(second, b.active?.ssh)
        assertNull(b.active?.pane)

        val restarted = HostProfiles.decode(b.select(secondPane).encode())
        assertEquals(bId, restarted.activeId)
        assertEquals(secondPane, restarted.active?.pane)
        val back = restarted.activate(aId)
        assertEquals(firstPane, back.active?.pane)
        assertNull(back.select(null).active?.pane)
        assertEquals(secondPane, back.select(null).activate(bId).active?.pane)
    }

    @Test fun editingKeepsTheIdButClearsPaneWhenSettingsChange() {
        val a = HostProfiles.decode(legacy)
        val id = a.activeId!!
        val b = a.save(null, second).select(secondPane)
        assertEquals(firstPane, b.save(id, first).active?.pane)
        val edited = b.save(id, first.copy(fingerprint = second.fingerprint))
        assertEquals(id, edited.activeId)
        assertNull(edited.active?.pane)
        assertEquals(secondPane, edited.hosts.single { it.ssh == second }.pane)
    }

    @Test fun removingActiveHostSelectsAnotherProfileAndLastRemovalDoesNotRemigrate() {
        val a = HostProfiles.decode(legacy)
        val b = a.save(null, second)
        val back = b.remove(b.activeId!!)
        assertEquals(a, back)
        assertEquals(b.active, b.remove(a.activeId!!).active)
        val empty = back.remove(back.activeId!!)
        // Even if old values linger after a restore, a saved empty profile list is authoritative.
        val restarted = HostProfiles.decode(legacy + empty.encode())
        assertTrue(restarted.hosts.isEmpty())
        assertNull(restarted.active)
    }

    @Test fun preventsAmbiguousDuplicateEndpointForTheSameUser() {
        val a = HostProfiles.decode(legacy)
        assertThrows(IllegalArgumentException::class.java) {
            a.save(null, first.copy(fingerprint = second.fingerprint))
        }
        val b = a.save(null, first.copy(user = second.user))
        assertEquals(2, b.hosts.size)
    }

    @Test fun damagedPaneReferenceDoesNotDiscardHost() {
        val decoded = HostProfiles.decode(legacy + ("pane" to "invalid pane"))
        assertEquals(first, decoded.active?.ssh)
        assertNull(decoded.active?.pane)
    }
}
