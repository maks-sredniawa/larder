package com.maksforge.larder.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maksforge.larder.R
import com.maksforge.larder.theme.Spacing

/**
 * The one time the app mentions the tip unasked (ADR-0007). Either button answers it for this install, and
 * nothing here says what a tip buys, because it buys nothing.
 */
@Composable
internal fun TipAskCard(
    onTip: () -> Unit,
    onDecline: () -> Unit,
) = AskCard(
    title = stringResource(R.string.tip_ask_title),
    body = stringResource(R.string.tip_ask_body),
    accept = stringResource(R.string.tip_ask_accept),
    decline = stringResource(R.string.tip_ask_decline),
    onAccept = onTip,
    onDecline = onDecline,
)

/** Offers photo backup once per install. Android's question comes only from the switch on its own screen. */
@Composable
internal fun BackupAskCard(
    onSetUp: () -> Unit,
    onDecline: () -> Unit,
) = AskCard(
    title = stringResource(R.string.backup_ask_title),
    body = stringResource(R.string.backup_ask_body),
    accept = stringResource(R.string.backup_ask_accept),
    decline = stringResource(R.string.backup_ask_decline),
    onAccept = onSetUp,
    onDecline = onDecline,
)

@Composable
private fun AskCard(
    title: String,
    body: String,
    accept: String,
    decline: String,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.tight)) {
        Column(modifier = Modifier.padding(Spacing.base)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.hair),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.tight),
                modifier = Modifier.padding(top = Spacing.tight),
            ) {
                TextButton(onClick = onAccept) { Text(accept) }
                TextButton(onClick = onDecline) { Text(decline) }
            }
        }
    }
}
