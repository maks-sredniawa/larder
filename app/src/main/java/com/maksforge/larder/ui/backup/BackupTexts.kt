package com.maksforge.larder.ui.backup

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupState
import com.maksforge.larder.backup.BackupStatus
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.Tile

/** Holds no count, so TalkBack can announce it each time it changes. */
@Composable
private fun BackupState.title(serverName: String): String =
    when (this) {
        BackupState.Off -> stringResource(R.string.backup_off)
        BackupState.Running -> stringResource(R.string.backup_state_running)
        BackupState.NeedsWifi -> stringResource(R.string.backup_state_wifi)
        BackupState.WaitsForServer -> stringResource(R.string.transfers_waiting_for, serverName)
        BackupState.Paused -> stringResource(R.string.backup_state_paused)
        BackupState.Refused -> stringResource(R.string.backup_state_refused)
        BackupState.Done -> stringResource(R.string.backup_state_done)
        BackupState.SomeLeftOut -> stringResource(R.string.backup_state_some_left)
        BackupState.NoAlbum -> stringResource(R.string.backup_state_no_album)
        BackupState.Empty -> stringResource(R.string.backup_state_empty)
        BackupState.NothingNew -> stringResource(R.string.backup_state_nothing_new)
        BackupState.NoAccess -> stringResource(R.string.backup_state_no_access)
        BackupState.Partial -> stringResource(R.string.backup_state_partial)
        BackupState.Revoked -> stringResource(R.string.revoked_title)
        BackupState.OtherKey -> stringResource(R.string.revoked_other_key, serverName)
        BackupState.ServerFull -> stringResource(R.string.stop_server_full)
    }

@Composable
internal fun BackupStatus.title(serverName: String): String =
    if (state == BackupState.Done && setup.since != null) {
        stringResource(R.string.backup_state_done_new)
    } else {
        state.title(serverName)
    }

@Composable
private fun BackupStatus.summary(serverName: String): String =
    if (state == BackupState.Running) {
        pluralStringResource(R.plurals.backup_running_left, left, left)
    } else {
        title(serverName)
    }

/** The backup in one line, for the row in Settings. */
@Composable
fun backupSummary(): String? {
    val container = (LocalContext.current.applicationContext as MainApplication).container
    val setup by container.backup.book.setup
        .collectAsStateWithLifecycle(initialValue = null)
    val status by container.backup.status.collectAsStateWithLifecycle(initialValue = null)
    val servers by container.servers.book.servers
        .collectAsStateWithLifecycle(initialValue = emptyList())
    if (setup?.on == false) return stringResource(R.string.backup_off)
    return status?.let { shown -> shown.summary(servers.firstOrNull { it.id == shown.setup.serverId }?.name.orEmpty()) }
}

/** The backup's one row in Transfers. Its photos never get rows of their own. */
@Composable
fun BackupRow(
    status: BackupStatus,
    serverName: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val moves = status.state == BackupState.Running
    EntryRow(
        name = stringResource(R.string.backup_title),
        detail = status.summary(serverName),
        detailColor =
            when {
                status.state.needsUser -> colors.error
                moves -> colors.onSurfaceVariant
                else -> colors.tertiary
            },
        tile = {
            when {
                status.state.needsUser -> Tile(R.drawable.ic_image, colors.errorContainer, colors.onErrorContainer)
                moves -> Tile(R.drawable.ic_image, colors.primaryContainer, colors.onPrimaryContainer)
                else -> Tile(R.drawable.ic_image, colors.surfaceContainerHigh, colors.onSurfaceVariant)
            }
        },
        progress = status.percent.takeUnless { status.state.needsUser },
        onClick = onClick,
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
    }
}
