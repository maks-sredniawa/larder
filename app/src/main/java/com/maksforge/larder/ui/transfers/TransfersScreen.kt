package com.maksforge.larder.ui.transfers

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupState
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.CreateFile
import com.maksforge.larder.transfer.Progress
import com.maksforge.larder.transfer.StopReason
import com.maksforge.larder.transfer.Transfer
import com.maksforge.larder.transfer.TransferKind
import com.maksforge.larder.transfer.TransferState
import com.maksforge.larder.transfer.isPending
import com.maksforge.larder.transfer.mimeTypeOf
import com.maksforge.larder.transfer.percent
import com.maksforge.larder.transfer.stoppedPercent
import com.maksforge.larder.transfer.waitsForServer
import com.maksforge.larder.ui.backup.BackupRow
import com.maksforge.larder.ui.common.EmptyState
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.SectionHeader
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.common.startActivitySafely
import com.maksforge.larder.ui.demo.DemoNote
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransfersScreen(
    onOpenBackup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val container = (context.applicationContext as MainApplication).container
    val runner = container.transfers
    val scope = rememberCoroutineScope()
    val all by runner.transfers.collectAsStateWithLifecycle(initialValue = null)
    val progress by runner.progress.collectAsStateWithLifecycle()
    val servers by container.servers.book.servers
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val backup by container.backup.status.collectAsStateWithLifecycle(initialValue = null)
    val shownBackup = backup?.takeIf { it.state !in SILENT_STATES }
    val names = servers.associate { it.id to it.name }
    var placing by rememberSaveable { mutableStateOf<String?>(null) }
    val place =
        rememberLauncherForActivityResult(CreateFile()) { uri ->
            val id = placing
            placing = null
            if (uri != null && id != null) {
                container.phoneFiles.keepPlace(uri)
                container.applicationScope.launch { runner.startAgain(id, uri.toString()) }
            }
        }

    fun retry(transfer: Transfer) {
        val needsPlace = transfer.kind == TransferKind.Download && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        when {
            transfer.reason == StopReason.NameTaken -> scope.launch { runner.keepBoth(transfer.id) }
            needsPlace -> {
                placing = transfer.id
                place.launch(transfer.name)
            }
            else -> scope.launch { runner.startAgain(transfer.id) }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Title(all.orEmpty(), backup?.state?.needsUser == true) }) },
    ) { insets ->
        val transfers = all ?: return@Scaffold
        val pending = transfers.filter { it.isPending }.sortedByDescending { it.state == TransferState.Running }
        val stopped = transfers.filter { it.state == TransferState.Stopped }
        val done = transfers.filter { it.state == TransferState.Done }.asReversed()
        LazyColumn(Modifier.padding(insets)) {
            val inDemo = servers.any { it.isDemo }
            if (inDemo) item("demo") { DemoNote(stringResource(R.string.demo_upload_note)) }
            if (transfers.isEmpty() && shownBackup == null) {
                item("empty") {
                    val height = if (inDemo) Modifier else Modifier.fillParentMaxHeight()
                    EmptyState(stringResource(R.string.transfers_empty), height)
                }
            }
            if (shownBackup != null) {
                item("backup") { BackupRow(shownBackup, names[shownBackup.setup.serverId].orEmpty(), onOpenBackup) }
            }
            if (pending.isNotEmpty()) {
                item("summary") { Summary(pending, progress, onCancelAll = { scope.launch { runner.cancelAll() } }) }
            }
            items(pending, key = { it.id }) { transfer ->
                PendingRow(transfer, progress?.takeIf { it.id == transfer.id }, names[transfer.serverId].orEmpty()) {
                    scope.launch { runner.cancel(transfer.id) }
                }
            }
            if (stopped.isNotEmpty()) item("stopped") { SectionHeader(stringResource(R.string.transfers_stopped)) }
            items(stopped, key = { it.id }) { transfer ->
                StoppedRow(
                    transfer,
                    onRetry = { retry(transfer) },
                    onDrop = { scope.launch { runner.cancel(transfer.id) } },
                )
            }
            if (done.isNotEmpty()) {
                item("done") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(stringResource(R.string.transfers_done), Modifier.weight(1f))
                        TextButton(
                            onClick = { scope.launch { runner.clearDone() } },
                            modifier = Modifier.padding(top = Spacing.base),
                        ) { Text(stringResource(R.string.transfers_clear)) }
                    }
                }
            }
            items(done, key = { it.id }) { DoneRow(it, onOpen = { context.openDownload(it) }) }
        }
    }
}

/** The rows come and go, so the title, which stays, is what tells TalkBack that one stopped or finished. */
@Composable
private fun Title(
    transfers: List<Transfer>,
    backupStopped: Boolean,
) {
    val title = stringResource(R.string.tab_transfers)
    val queue = queueNews(transfers) ?: stringResource(R.string.transfers_all_done).takeIf { transfers.isNotEmpty() }
    val backup = if (backupStopped) stringResource(R.string.backup_stopped) else null
    Text(
        title,
        modifier =
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = listOfNotNull(title, queue, backup).joinToString(". ")
            },
    )
}

/** The state of the queue in words, or null when nothing is left to say. */
@Composable
fun transfersNews(
    transfers: List<Transfer>,
    backupStopped: Boolean,
): String? {
    val backup = if (backupStopped) stringResource(R.string.backup_stopped) else null
    return listOfNotNull(queueNews(transfers), backup).joinToString(". ").ifEmpty { null }
}

@Composable
private fun queueNews(transfers: List<Transfer>): String? {
    val pending = transfers.count { it.isPending }
    val stopped = transfers.any { it.state == TransferState.Stopped }
    val waiting = transfers.any { it.waitsForServer } && transfers.none { it.state == TransferState.Running }
    val count = if (pending > 0) pluralStringResource(R.plurals.transfers_left, pending, pending) else null
    val left = if (waiting && count != null) stringResource(R.string.transfers_left_waiting, count) else count
    return when {
        !stopped -> left
        left == null -> stringResource(R.string.transfers_some_stopped)
        else -> stringResource(R.string.transfers_left_some_stopped, left)
    }
}

/** Nothing moves and nothing is wrong. */
private val SILENT_STATES =
    setOf(BackupState.Off, BackupState.Done, BackupState.NoAlbum, BackupState.Empty, BackupState.NothingNew)

private fun Transfer.icon() = if (kind == TransferKind.Upload) R.drawable.ic_upload else R.drawable.ic_download

@Composable
private fun Transfer.direction() =
    stringResource(if (kind == TransferKind.Upload) R.string.kind_upload else R.string.kind_download)

@Composable
private fun Summary(
    pending: List<Transfer>,
    progress: Progress?,
    onCancelAll: () -> Unit,
) {
    val context = LocalContext.current
    val total = pending.sumOf { it.size }
    val moved = pending.sumOf { if (it.id == progress?.id) progress.done else it.stoppedAt }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(Spacing.base),
    ) {
        Column(Modifier.padding(Spacing.base)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(R.plurals.transfers_left, pending.size, pending.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancelAll) { Text(stringResource(R.string.transfers_cancel_all)) }
            }
            LinearProgressIndicator(
                progress = { if (total > 0) (moved.toFloat() / total).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${context.sizeText(moved)} / ${context.sizeText(total)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.tight),
            )
        }
    }
}

@Composable
private fun PendingRow(
    transfer: Transfer,
    progress: Progress?,
    serverName: String,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val direction = if (transfer.kind == TransferKind.Upload) R.string.transfers_to else R.string.transfers_from
    EntryRow(
        name = transfer.name,
        detail =
            when {
                progress != null ->
                    stringResource(
                        direction,
                        serverName,
                        context.sizeText(progress.done),
                        context.sizeText(progress.total),
                    )
                transfer.waitsForServer -> stringResource(R.string.transfers_waiting_for, serverName)
                else -> stringResource(R.string.files_waiting)
            },
        detailColor = if (transfer.waitsForServer) colors.tertiary else colors.onSurfaceVariant,
        tile = {
            if (progress != null) {
                Tile(transfer.icon(), colors.primaryContainer, colors.onPrimaryContainer, transfer.direction())
            } else {
                Tile(transfer.icon(), colors.surfaceContainerHigh, colors.onSurfaceVariant, transfer.direction())
            }
        },
        progress = progress?.percent ?: transfer.stoppedPercent,
    ) {
        IconButton(
            onClick = onCancel,
        ) { Icon(Icons.Filled.Close, stringResource(R.string.transfers_cancel, transfer.name)) }
    }
}

@Composable
private fun StoppedRow(
    transfer: Transfer,
    onRetry: () -> Unit,
    onDrop: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val percent = transfer.stoppedPercent
    val reason =
        when (transfer.reason) {
            StopReason.NameTaken -> stringResource(R.string.stop_name_taken)
            StopReason.LostServer ->
                if (percent !=
                    null
                ) {
                    stringResource(R.string.stop_lost_at, percent)
                } else {
                    stringResource(R.string.stop_lost)
                }
            StopReason.Revoked -> stringResource(R.string.stop_revoked)
            StopReason.ServerFull -> stringResource(R.string.stop_server_full)
            StopReason.PhoneFull -> stringResource(R.string.stop_phone_full)
            StopReason.Gone -> {
                val upload = transfer.kind == TransferKind.Upload
                stringResource(if (upload) R.string.stop_folder_gone else R.string.stop_gone)
            }
            StopReason.Unreadable -> stringResource(R.string.stop_unreadable)
            StopReason.Failed, null -> stringResource(R.string.stop_failed)
        }
    val canRetry = transfer.reason != StopReason.Gone && transfer.reason != StopReason.Unreadable
    EntryRow(
        name = transfer.name,
        detail = reason,
        detailColor = colors.error,
        tile = { Tile(transfer.icon(), colors.errorContainer, colors.onErrorContainer, transfer.direction()) },
    ) {
        if (canRetry) {
            val label =
                if (transfer.reason ==
                    StopReason.NameTaken
                ) {
                    R.string.transfers_keep_both
                } else {
                    R.string.transfers_start_again
                }
            TextButton(onClick = onRetry) { Text(stringResource(label)) }
        }
        IconButton(
            onClick = onDrop,
        ) { Icon(Icons.Filled.Close, stringResource(R.string.transfers_cancel, transfer.name)) }
    }
}

@Composable
private fun DoneRow(
    transfer: Transfer,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val download = transfer.kind == TransferKind.Download
    EntryRow(
        name = transfer.name,
        detail =
            stringResource(
                if (download) R.string.transfers_saved else R.string.transfers_uploaded,
                context.sizeText(transfer.size),
            ),
        tile = { Tile(transfer.icon(), colors.surfaceContainerHigh, colors.onSurfaceVariant) },
    ) {
        if (download) TextButton(onClick = onOpen) { Text(stringResource(R.string.action_open)) }
    }
}

private fun Context.openDownload(transfer: Transfer) {
    val uri = transfer.localUri?.toUri() ?: return
    startActivitySafely(
        Intent(
            Intent.ACTION_VIEW,
        ).setDataAndType(uri, mimeTypeOf(transfer.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )
}
