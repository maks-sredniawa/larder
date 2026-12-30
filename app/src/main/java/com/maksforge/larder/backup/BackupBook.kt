package com.maksforge.larder.backup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Why the last pass ended early. */
enum class BackupTrouble(
    val needsUser: Boolean = true,
) {
    LostServer(needsUser = false),
    Refused(needsUser = false),
    NoAccess,
    Revoked,
    OtherKey,
    ServerFull,
}

/**
 * What the user chose, and where the last pass left off. [folder] is kept from when the backup is switched on, so a
 * renamed phone does not start over in a new one, until the user names another. [albums] is null until the first time. [begun] names the upload the server may have a part of.
 * [begunIn] is the folder it was for.
 * With [since], in milliseconds, only what was added or changed on the phone from then on is backed up.
 */
@Serializable
data class BackupSetup(
    val on: Boolean = false,
    val serverId: String = "",
    val folder: List<String> = emptyList(),
    val albums: Set<String>? = null,
    val since: Long? = null,
    val onMobileData: Boolean = false,
    val begun: String? = null,
    val begunIn: List<String> = emptyList(),
    val trouble: BackupTrouble? = null,
    /** What the last notification was about. Not every pass that finds a trouble lives to tell it. */
    val told: BackupTrouble? = null,
    val leftOut: Int = 0,
    val completedAt: Long = 0,
)

class BackupBook(
    private val store: DataStore<Preferences>,
) {
    val setup: Flow<BackupSetup> = store.data.map { decode(it[SETUP]) }.distinctUntilChanged()

    suspend fun now(): BackupSetup = setup.first()

    suspend fun update(change: (BackupSetup) -> BackupSetup) {
        store.edit { it[SETUP] = json.encodeToString(change(decode(it[SETUP]))) }
    }

    private companion object {
        val SETUP = stringPreferencesKey("setup")
        val json = Json { ignoreUnknownKeys = true }

        fun decode(encoded: String?): BackupSetup =
            encoded?.let { runCatching { json.decodeFromString<BackupSetup>(it) }.getOrNull() } ?: BackupSetup()
    }
}
