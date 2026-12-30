package com.maksforge.larder.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.getSystemService
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** [needsUser]: it does not get better by itself. */
enum class BackupState(
    val needsUser: Boolean = false,
) {
    Off,
    Running,
    NeedsWifi,
    WaitsForServer,
    Paused,
    Refused,
    Done,
    SomeLeftOut,
    NoAlbum,
    Empty,
    NothingNew,
    NoAccess(needsUser = true),
    Partial(needsUser = true),
    Revoked(needsUser = true),
    OtherKey(needsUser = true),
    ServerFull(needsUser = true),
}

enum class NetworkKind { None, Metered, Unmetered }

/** What the last look at the phone's library found. */
data class Seen(
    val access: LibraryAccess,
    val total: Int,
    val left: Int,
)

data class BackupStatus(
    val state: BackupState,
    val setup: BackupSetup,
    val total: Int,
    val left: Int,
    val current: BackupProgress?,
) {
    val done get() = total - left
    val percent get() = if (total > 0) (done.toLong() * 100 / total).toInt() else 0
}

internal fun backupState(
    setup: BackupSetup,
    progress: BackupProgress?,
    seen: Seen,
    network: NetworkKind,
): BackupState =
    when {
        !setup.on -> BackupState.Off
        seen.access == LibraryAccess.None -> BackupState.NoAccess
        seen.access == LibraryAccess.Selected -> BackupState.Partial
        setup.trouble == BackupTrouble.Revoked -> BackupState.Revoked
        setup.trouble == BackupTrouble.OtherKey -> BackupState.OtherKey
        setup.albums.isNullOrEmpty() -> BackupState.NoAlbum
        seen.total == 0 -> if (setup.since == null) BackupState.Empty else BackupState.NothingNew
        progress?.giveWay == true -> BackupState.Paused
        seen.left == 0 && progress == null -> BackupState.Done
        setup.trouble == BackupTrouble.ServerFull -> BackupState.ServerFull
        progress != null && setup.trouble == null -> BackupState.Running
        !setup.onMobileData && network != NetworkKind.Unmetered -> BackupState.NeedsWifi
        setup.trouble == BackupTrouble.LostServer || network == NetworkKind.None -> BackupState.WaitsForServer
        setup.trouble == BackupTrouble.Refused -> BackupState.Refused
        seen.left <= setup.leftOut -> BackupState.SomeLeftOut
        else -> BackupState.Running
    }

fun Context.networkKinds(): Flow<NetworkKind> =
    callbackFlow {
        val manager = getSystemService<ConnectivityManager>()
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) {
                    val free = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    trySend(if (free) NetworkKind.Unmetered else NetworkKind.Metered)
                }

                override fun onLost(network: Network) {
                    trySend(NetworkKind.None)
                }
            }
        // Android says nothing at all when there is no network to begin with.
        if (manager?.activeNetwork == null) trySend(NetworkKind.None)
        manager?.registerDefaultNetworkCallback(callback)
        awaitClose { manager?.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
