package com.maksforge.larder.transfer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

enum class TransferKind { Upload, Download }

enum class TransferState { Waiting, Running, Done, Stopped }

enum class StopReason { NameTaken, LostServer, Revoked, ServerFull, PhoneFull, Gone, Unreadable, Failed }

/**
 * [localUri] is the file on the phone: the source of an upload, and where a download went. [unfinished] is the
 * file a download made for itself, kept here so that it goes even when the process dies halfway. [stoppedAt] is
 * how far it got before it lost the server; an upload carries on from about there.
 */
@Serializable
data class Transfer(
    val id: String,
    val serverId: String,
    val kind: TransferKind,
    val path: List<String>,
    val localUri: String? = null,
    val size: Long = 0,
    val modified: Long? = null,
    val state: TransferState = TransferState.Waiting,
    val reason: StopReason? = null,
    val stoppedAt: Long = 0,
    val unfinished: String? = null,
    /** Android cut this download off in the background, where it would only start from zero again and again. */
    val needsOpenApp: Boolean = false,
    /** The server may have some of this upload, or all of it. */
    val begun: Boolean = false,
) {
    val name get() = path.last()
    val folder get() = path.dropLast(1)
}

/** Transfers outlive the process, so an upload the system interrupted is picked up again. */
class TransferBook(
    private val store: DataStore<Preferences>,
) {
    val transfers: Flow<List<Transfer>> = store.data.map { decode(it[TRANSFERS]) }

    suspend fun now(): List<Transfer> = transfers.first()

    suspend fun add(added: List<Transfer>) = edit { it + added }

    suspend fun update(
        id: String,
        change: (Transfer) -> Transfer,
    ) = edit { all -> all.map { if (it.id == id) change(it) else it } }

    /** False when the transfer was cancelled in the meantime. */
    suspend fun claim(id: String): Boolean {
        var claimed = false
        edit { all ->
            all.map {
                if (it.id != id || it.state != TransferState.Waiting) return@map it
                claimed = true
                it.copy(state = TransferState.Running, reason = null, begun = true)
            }
        }
        return claimed
    }

    suspend fun edit(change: (List<Transfer>) -> List<Transfer>) {
        store.edit { it[TRANSFERS] = json.encodeToString(change(decode(it[TRANSFERS]))) }
    }

    private companion object {
        val TRANSFERS = stringPreferencesKey("transfers")
        val json = Json { ignoreUnknownKeys = true }

        fun decode(encoded: String?): List<Transfer> {
            if (encoded == null) return emptyList()
            val items = runCatching { json.parseToJsonElement(encoded).jsonArray }.getOrNull() ?: return emptyList()
            return items.mapNotNull { runCatching { json.decodeFromJsonElement<Transfer>(it) }.getOrNull() }
        }
    }
}
