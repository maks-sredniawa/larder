package com.maksforge.larder.ui.demo

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupSetup
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.common.DetailScaffold
import com.maksforge.larder.ui.files.FirstRun
import com.maksforge.larder.ui.files.rememberPairingEntry
import kotlinx.coroutines.launch

@Composable
fun DemoNote(
    text: String,
    modifier: Modifier = Modifier,
) = Surface(
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    shape = MaterialTheme.shapes.medium,
    modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.base, vertical = Spacing.tight),
) {
    Row(Modifier.padding(Spacing.base), horizontalArrangement = Arrangement.spacedBy(Spacing.snug)) {
        Icon(painterResource(R.drawable.ic_phone), contentDescription = null)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun LeaveDemoDialog(
    onDismiss: () -> Unit,
    onLeft: () -> Unit,
) {
    val container = (LocalContext.current.applicationContext as MainApplication).container
    val setup by container.backup.book.setup
        .collectAsStateWithLifecycle(initialValue = BackupSetup())
    val holdsBackup = setup.on && setup.serverId == DEMO_ID

    @StringRes val body = if (holdsBackup) R.string.demo_leave_body_backup else R.string.demo_leave_body
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.demo_leave_title)) },
        text = { Text(stringResource(body), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(
                onClick = {
                    // Outlives the screen, which may leave at once.
                    container.applicationScope.launch { container.leaveDemo() }
                    onLeft()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.demo_leave_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The first screen again, for someone in the demo who now has a server. */
@Composable
fun PairFromDemoScreen(
    onBack: () -> Unit,
    onPair: (String) -> Unit,
) {
    val entry = rememberPairingEntry(onPair)
    DetailScaffold(title = stringResource(R.string.pair_title), onBack = onBack) { modifier ->
        FirstRun(entry, onDemo = null, modifier)
    }
}
