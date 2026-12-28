package com.maksforge.larder.server

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

@Serializable
data class PairedServer(
    val id: String,
    val name: String,
    val keyHash: String,
    val addresses: List<String>,
    val phoneName: String = "",
    val pairedAt: Long = 0,
    val lastReached: Long = 0,
    val lastShareFolder: List<String> = emptyList(),
)

/**
 * The servers this phone is paired with. Its store stays out of backups: the keys live in this phone's
 * Keystore, so a restored list would name servers the new phone cannot open.
 */
class ServerBook(
    private val store: DataStore<Preferences>,
) {
    val servers: Flow<List<PairedServer>> = store.data.map { decode(it[SERVERS]) }

    /**
     * Adds [server] as the one on the Files tab. Pairing again with a known server replaces its entry, and
     * returns the ids whose keys are now unused.
     */
    suspend fun add(server: PairedServer): List<String> {
        var replaced = emptyList<String>()
        store.edit { preferences ->
            val (same, others) = decode(preferences[SERVERS]).partition { it.keyHash == server.keyHash }
            replaced = same.map { it.id } - server.id
            preferences[SERVERS] =
                json.encodeToString(
                    others + server.copy(lastShareFolder = same.firstOrNull()?.lastShareFolder.orEmpty()),
                )
            preferences[CURRENT] = server.id
        }
        return replaced
    }

    suspend fun remove(id: String) {
        store.edit { preferences ->
            preferences[SERVERS] = json.encodeToString(decode(preferences[SERVERS]).filterNot { it.id == id })
        }
    }

    /** The server on the Files tab: the one last chosen, or the first left when that one is gone. */
    val current: Flow<PairedServer?> =
        store.data
            .map { preferences ->
                val servers = decode(preferences[SERVERS])
                servers.firstOrNull { it.id == preferences[CURRENT] } ?: servers.firstOrNull()
            }.distinctUntilChanged()

    /** The server files were last shared to, or the one on the Files tab. */
    val shareTarget: Flow<PairedServer?> =
        store.data.map { preferences ->
            val servers = decode(preferences[SERVERS])
            listOf(preferences[SHARE_SERVER], preferences[CURRENT]).firstNotNullOfOrNull { id ->
                servers.firstOrNull { it.id == id }
            } ?: servers.firstOrNull()
        }

    suspend fun rememberShare(
        id: String,
        folder: List<String>,
    ) {
        store.edit { preferences ->
            val updated =
                decode(preferences[SERVERS]).map { server ->
                    if (server.id == id) server.copy(lastShareFolder = folder) else server
                }
            preferences[SERVERS] = json.encodeToString(updated)
            preferences[SHARE_SERVER] = id
        }
    }

    suspend fun choose(id: String) {
        store.edit { it[CURRENT] = id }
    }

    suspend fun markReached(
        id: String,
        at: Long,
    ) {
        store.edit { preferences ->
            val updated = decode(preferences[SERVERS]).map { if (it.id == id) it.copy(lastReached = at) else it }
            preferences[SERVERS] = json.encodeToString(updated)
        }
    }

    companion object {
        private val CURRENT = stringPreferencesKey("current")
        private val SHARE_SERVER = stringPreferencesKey("share_server")
        private val SERVERS = stringPreferencesKey("servers")
        private val json = Json { ignoreUnknownKeys = true }

        internal fun decode(encoded: String?): List<PairedServer> {
            if (encoded == null) return emptyList()
            val items = runCatching { json.parseToJsonElement(encoded).jsonArray }.getOrNull() ?: return emptyList()
            return items.mapNotNull { runCatching { json.decodeFromJsonElement<PairedServer>(it) }.getOrNull() }
        }
    }
}
