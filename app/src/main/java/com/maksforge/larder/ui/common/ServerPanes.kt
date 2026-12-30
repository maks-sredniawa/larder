package com.maksforge.larder.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.maksforge.larder.R
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.theme.Spacing

private const val TAILSCALE = "com.tailscale.ipn"

@Composable
fun UnreachablePane(
    server: PairedServer,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val tailscale = remember { context.packageManager.getLaunchIntentForPackage(TAILSCALE) }
    val usesTailscale = server.addresses.any(::isTailscale)
    ProblemPane(
        icon = R.drawable.ic_computer,
        container = MaterialTheme.colorScheme.tertiaryContainer,
        content = MaterialTheme.colorScheme.onTertiaryContainer,
        title = stringResource(R.string.reach_title, server.name),
        body = stringResource(R.string.reach_body),
        details = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.section),
            ) {
                Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.snug)) {
                    if (usesTailscale) Text(stringResource(R.string.reach_tailscale))
                    Text(stringResource(R.string.reach_asleep))
                    Text(stringResource(R.string.reach_stopped))
                }
            }
        },
    ) {
        WideButton(R.string.action_retry, onRetry)
        if (usesTailscale && tailscale != null) {
            FilledTonalButton(
                onClick = { context.startActivity(tailscale) },
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.tight),
            ) { Text(stringResource(R.string.reach_open_tailscale)) }
        }
        if (server.lastReached > 0) {
            Text(
                stringResource(R.string.reach_last, context.dateText(server.lastReached)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.section),
            )
        }
    }
}

/** 100.64.0.0/10, the range Tailscale hands out, or a MagicDNS name. */
internal fun isTailscale(address: String): Boolean {
    val host = address.substringBeforeLast(':')
    val parts = host.split('.').map { it.toIntOrNull() }
    return host.endsWith(".ts.net") || (parts.size == 4 && parts[0] == 100 && parts[1] in 64..127)
}

/** One server among several to pick from. */
@Composable
fun ServerChoice(
    server: PairedServer,
    status: ServerStatus?,
    chosen: Boolean,
    onChoose: () -> Unit,
) = Column(Modifier.selectable(selected = chosen, role = Role.RadioButton, onClick = onChoose)) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    EntryRow(
        name = server.name,
        detail =
            if (status == null) {
                stringResource(R.string.reach_last, context.dateText(server.lastReached))
            } else {
                stringResource(
                    R.string.files_free_of,
                    context.sizeText(status.freeBytes),
                    context.sizeText(status.totalBytes),
                )
            },
        tile = {
            if (chosen) {
                Tile(R.drawable.ic_computer, colors.primaryContainer, colors.onPrimaryContainer)
            } else {
                Tile(R.drawable.ic_computer, colors.surfaceContainerHigh, colors.onSurfaceVariant)
            }
        },
    ) { if (chosen) Icon(Icons.Filled.Check, contentDescription = null, tint = colors.primary) }
}

@Composable
fun WideButton(
    label: Int,
    onClick: () -> Unit,
) = WideButton(label, enabled = true, onClick)

@Composable
fun WideButton(
    label: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) = Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
