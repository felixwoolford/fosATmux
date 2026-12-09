package dev.tmuxremote

import android.content.SharedPreferences
import java.util.UUID

internal data class SavedHost(val id: String, val ssh: SshHost, val pane: PaneRef? = null) {
    val label: String
        get() = "${ssh.user}@${if (':' in ssh.address) "[${ssh.address}]" else ssh.address}:${ssh.port}"
}

/** Profile IDs, not addresses or pane IDs, own the saved selections. */
@ConsistentCopyVisibility
internal data class HostProfiles private constructor(val hosts: List<SavedHost>, val activeId: String?) {
    val active: SavedHost? get() = hosts.firstOrNull { it.id == activeId }

    fun save(id: String?, ssh: SshHost): HostProfiles {
        val previous = id?.let { existing ->
            requireNotNull(hosts.firstOrNull { it.id == existing }) { "That saved host no longer exists." }
        }
        require(hosts.none { it.id != id && it.ssh.address == ssh.address && it.ssh.port == ssh.port && it.ssh.user == ssh.user }) {
            "That SSH host and user are already saved. Edit the existing profile instead."
        }
        val updated = SavedHost(previous?.id ?: UUID.randomUUID().toString(), ssh, previous?.takeIf { it.ssh == ssh }?.pane)
        val list = if (previous == null) hosts + updated else hosts.map { if (it.id == id) updated else it }
        return HostProfiles(list, updated.id)
    }

    fun activate(id: String): HostProfiles =
        if (hosts.any { it.id == id }) copy(activeId = id) else this

    fun remove(id: String): HostProfiles {
        val remaining = hosts.filterNot { it.id == id }
        return HostProfiles(remaining, if (activeId == id) remaining.firstOrNull()?.id else activeId)
    }

    fun select(pane: PaneRef?): HostProfiles = copy(hosts = hosts.map { if (it.id == activeId) it.copy(pane = pane) else it })

    fun encode(): Map<String, Any> = buildMap {
        put(HOST_IDS, hosts.joinToString(" ") { it.id })
        activeId?.let { put("active-host", it) }
        for (host in hosts) {
            val prefix = "host.${host.id}."
            put(prefix + "address", host.ssh.address)
            put(prefix + "user", host.ssh.user)
            put(prefix + "port", host.ssh.port)
            put(prefix + "fingerprint", host.ssh.fingerprint)
            host.pane?.let { put(prefix + "pane", it.savedValue()) }
        }
    }

    companion object {
        const val HOST_IDS = "host-ids"
        private val idPattern = Regex("[a-z0-9-]{1,36}")

        fun decode(values: Map<String, *>): HostProfiles {
            if (HOST_IDS !in values) {
                val legacy = readHost(values, "", "legacy")
                return HostProfiles(listOfNotNull(legacy), legacy?.id)
            }
            val hosts = (values[HOST_IDS] as? String).orEmpty().split(' ')
                .filter { it.matches(idPattern) }.distinct().mapNotNull { readHost(values, "host.$it.", it) }
            val active = hosts.firstOrNull { it.id == values["active-host"] } ?: hosts.firstOrNull()
            return HostProfiles(hosts, active?.id)
        }

        private fun readHost(values: Map<String, *>, prefix: String, id: String): SavedHost? {
            val address = values[prefix + "address"] as? String ?: return null
            val user = values[prefix + "user"] as? String ?: return null
            val pin = values[prefix + "fingerprint"] as? String ?: return null
            val port = (values[prefix + "port"] as? Int)
                ?: if (prefix.isEmpty() && "port" !in values) 22 else return null
            val ssh = try { SshHost(address, port, user, pin) } catch (_: IllegalArgumentException) { return null }
            val fields = (values[prefix + "pane"] as? String).orEmpty().split(' ')
            val pane = if (fields.size != 4) null else try {
                PaneRef(fields[0], fields[1], fields[2], fields[3])
            } catch (_: IllegalArgumentException) { null }
            return SavedHost(id, ssh, pane)
        }
    }
}

internal class HostStore(private val prefs: SharedPreferences) {
    fun load(): HostProfiles {
        val fields = prefs.all
        return HostProfiles.decode(fields).also { profiles ->
            if (HostProfiles.HOST_IDS !in fields && profiles.active != null) save(profiles)
        }
    }

    fun save(profiles: HostProfiles) {
        // This preferences file belongs to the host store. Rewrite it in one transaction so
        // migration, removal, and the active profile cannot get out of sync with pane state.
        val editor = prefs.edit().clear()
        for ((key, value) in profiles.encode()) {
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
            }
        }
        editor.apply()
    }
}
