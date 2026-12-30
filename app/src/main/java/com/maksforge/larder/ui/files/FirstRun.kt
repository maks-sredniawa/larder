package com.maksforge.larder.ui.files

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.maksforge.larder.R
import com.maksforge.larder.server.PairingLink
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.common.LinkRow
import com.maksforge.larder.ui.common.LinkTarget
import com.maksforge.larder.ui.common.SectionHeader
import com.maksforge.larder.ui.common.announcedWhen
import com.maksforge.larder.ui.common.startActivitySafely
import com.maksforge.larder.ui.demo.DemoNote
import com.maksforge.larder.ui.support.SupportConfig

/** The two ways to hand the app a pairing link. */
class PairingEntry(
    val scan: () -> Unit,
    val paste: () -> Unit,
)

@Composable
fun rememberPairingEntry(onLink: (String) -> Unit): PairingEntry {
    var pasting by rememberSaveable { mutableStateOf(false) }
    var hint by rememberSaveable { mutableStateOf<Int?>(null) }

    if (pasting) {
        PasteDialog(
            hint = hint,
            onDismiss = { pasting = false },
            onLink = {
                pasting = false
                onLink(it)
            },
        )
    }
    val scanner =
        rememberLauncherForActivityResult(ScanContract()) { result ->
            val text = result.contents
            if (text != null && PairingLink.parse(text) != null) {
                onLink(text)
            } else if (text != null) {
                hint = R.string.paste_wrong
                pasting = true
            } else if (result.originalIntent?.hasExtra(Intents.Scan.MISSING_CAMERA_PERMISSION) == true) {
                hint = R.string.scan_unavailable
                pasting = true
            }
        }
    val prompt = stringResource(R.string.first_step_2)
    return PairingEntry(
        scan = {
            scanner.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(prompt)
                    .setBeepEnabled(false)
                    .setOrientationLocked(false)
                    .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, false),
            )
        },
        paste = {
            hint = null
            pasting = true
        },
    )
}

@Composable
private fun PasteDialog(
    hint: Int?,
    onDismiss: () -> Unit,
    onLink: (String) -> Unit,
) {
    val clipboard = LocalClipboard.current
    var text by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf(hint) }
    LaunchedEffect(Unit) {
        val clip = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }
        val copied = clip?.getItemAt(0)?.text?.toString()
        if (text.isEmpty() && copied != null && PairingLink.parse(copied) != null) text = copied.trim()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    problem = null
                },
                label = { Text(stringResource(R.string.paste_label)) },
                maxLines = 4,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                    ),
                isError = problem != null,
                supportingText = {
                    Text(
                        problem?.let { stringResource(it) }.orEmpty(),
                        modifier = Modifier.announcedWhen(problem != null),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    if (PairingLink.parse(text) !=
                        null
                    ) {
                        onLink(text.trim())
                    } else {
                        problem = R.string.paste_wrong
                    }
                },
            ) { Text(stringResource(R.string.paste_pair)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun FirstRun(
    entry: PairingEntry,
    /** Null inside the demo, which pairing ends. */
    onDemo: ((onFailed: () -> Unit) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = Spacing.section)) {
        if (onDemo == null) DemoNote(stringResource(R.string.demo_pair_ends), Modifier.padding(bottom = Spacing.base))
        Column(Modifier.padding(horizontal = Spacing.base)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.large),
            ) {
                Image(
                    painterResource(R.drawable.ic_launcher_background),
                    contentDescription = null,
                    Modifier.requiredSize(108.dp),
                )
                Image(
                    painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    Modifier.requiredSize(108.dp),
                )
            }
            Text(
                stringResource(R.string.first_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = Spacing.block).semantics { heading() },
            )
            Text(
                stringResource(R.string.first_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.tight),
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.section),
            ) {
                Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.snug)) {
                    Step(1, stringResource(R.string.first_step_1))
                    Step(2, stringResource(R.string.first_step_2))
                    Step(3, stringResource(R.string.first_step_3))
                }
            }
            Button(
                onClick = entry.scan,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.first_scan)) }
            TextButton(onClick = entry.paste, modifier = Modifier.fillMaxWidth().padding(top = Spacing.tight)) {
                Text(stringResource(R.string.first_paste))
            }
        }
        SectionHeader(stringResource(R.string.first_no_server))
        if (onDemo != null) TryDemo(onDemo)
        LinkRow(
            title = stringResource(R.string.first_setup),
            subtitle = stringResource(R.string.first_setup_hint),
            target = LinkTarget.Outside,
            onClick = { context.startActivitySafely(Intent(Intent.ACTION_VIEW, SupportConfig.SETUP_URL.toUri())) },
        )
    }
}

@Composable
private fun TryDemo(onDemo: (onFailed: () -> Unit) -> Unit) =
    Column(Modifier.padding(horizontal = Spacing.base)) {
        var starting by remember { mutableStateOf(false) }
        FilledTonalButton(
            enabled = !starting,
            onClick = {
                starting = true
                onDemo { starting = false }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.first_demo)) }
        Text(
            stringResource(R.string.first_demo_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = Spacing.tight),
        )
    }

@Composable
private fun Step(
    number: Int,
    text: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.snug), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = CircleShape,
            modifier = Modifier.size(with(LocalDensity.current) { 24.sp.toDp() }),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(number.toString(), style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
