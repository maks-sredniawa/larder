package com.maksforge.larder.ui.servers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupSetup
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.ui.common.DetailScaffold
import com.maksforge.larder.ui.common.FactRow
import com.maksforge.larder.ui.common.LinkRow
import com.maksforge.larder.ui.common.LinkTarget
import com.maksforge.larder.ui.common.dateText
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.demo.DemoNote
import com.maksforge.larder.ui.demo.LeaveDemoDialog
import kotlinx.coroutines.launch
import java.io.IOException

@Composable
fun ServerDetailsScreen(
    serverId: String,
    onBack: () -> Unit,
    onOpenBackup: () -> Unit,
) {
    val context = LocalContext.current
    val container = (context.applicationContext as MainApplication).container
    val servers by container.servers.book.servers
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val server = servers.firstOrNull { it.id == serverId }
    val status by
        produceState<ServerStatus?>(null, serverId) {
            value =
                try {
                    container.servers.connect(serverId)?.status()
                } catch (e: IOException) {
                    null
                }
        }
    val setup by container.backup.book.setup
        .collectAsStateWithLifecycle(initialValue = BackupSetup())
    val holdsBackup = setup.on && setup.serverId == serverId
    var confirming by rememberSaveable { mutableStateOf(false) }

    DetailScaffold(title = server?.name.orEmpty(), onBack = onBack) { modifier ->
        if (server == null) return@DetailScaffold
        val demo = server.isDemo
        Column(modifier.verticalScroll(rememberScrollState())) {
            if (demo) DemoNote(stringResource(R.string.demo_details_note))
            FactRow(
                stringResource(R.string.server_space),
                status?.let {
                    stringResource(
                        R.string.files_free_of,
                        context.sizeText(it.freeBytes),
                        context.sizeText(it.totalBytes),
                    )
                } ?: if (demo) "" else stringResource(R.string.reach_last, context.dateText(server.lastReached)),
            )
            if (!demo) {
                FactRow(stringResource(R.string.server_phone_name), server.phoneName)
                FactRow(stringResource(R.string.server_paired), context.dateText(server.pairedAt))
                FactRow(stringResource(R.string.server_addresses), server.addresses.joinToString("\n"))
            }
            if (holdsBackup) {
                LinkRow(
                    stringResource(R.string.backup_title),
                    LinkTarget.Inside,
                    onClick = onOpenBackup,
                    subtitle = if (demo) null else stringResource(R.string.backup_here_hint),
                )
            }
            val leave = if (demo) R.string.demo_leave else R.string.remove_action
            LinkRow(stringResource(leave), LinkTarget.Here, onClick = { confirming = true })
        }
        if (confirming && demo) {
            LeaveDemoDialog(
                onDismiss = { confirming = false },
                onLeft = {
                    confirming = false
                    onBack()
                },
            )
        } else if (confirming) {
            AlertDialog(
                onDismissRequest = { confirming = false },
                title = { Text(stringResource(R.string.remove_title, server.name)) },
                text = {
                    Text(
                        stringResource(if (holdsBackup) R.string.remove_body_backup else R.string.remove_body),
                        Modifier.verticalScroll(rememberScrollState()),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirming = false
                            // Outlives the screen, which leaves at once.
                            container.applicationScope.launch { container.removeServer(serverId) }
                            onBack()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.remove_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
    }
}
