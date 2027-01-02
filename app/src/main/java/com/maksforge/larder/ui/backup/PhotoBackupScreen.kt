package com.maksforge.larder.ui.backup

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupState
import com.maksforge.larder.backup.BackupStatus
import com.maksforge.larder.backup.LibraryAccess
import com.maksforge.larder.backup.OlderPhotos
import com.maksforge.larder.backup.PhotoBackup
import com.maksforge.larder.demo.DEMO_BACKUP_BYTES
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.Progress
import com.maksforge.larder.transfer.percent
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.DetailScaffold
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.FactRow
import com.maksforge.larder.ui.common.LinkRow
import com.maksforge.larder.ui.common.LinkTarget
import com.maksforge.larder.ui.common.Mark
import com.maksforge.larder.ui.common.NewsPlace
import com.maksforge.larder.ui.common.ScrollingSheet
import com.maksforge.larder.ui.common.SectionHeader
import com.maksforge.larder.ui.common.ServerChoice
import com.maksforge.larder.ui.common.SheetRow
import com.maksforge.larder.ui.common.StatusMark
import com.maksforge.larder.ui.common.SwitchRow
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.WarningBanner
import com.maksforge.larder.ui.common.announcedWhen
import com.maksforge.larder.ui.common.dateText
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.demo.DemoNote
import com.maksforge.larder.ui.files.rememberPairingEntry
import com.maksforge.larder.work.NotificationPermissionOutcome
import com.maksforge.larder.work.PhotoLibraryOutcome
import com.maksforge.larder.work.batteryChoiceIsPerApp
import com.maksforge.larder.work.batteryUnrestricted
import com.maksforge.larder.work.notificationsAllowed
import com.maksforge.larder.work.openAppNotificationSettings
import com.maksforge.larder.work.openAppSettings
import com.maksforge.larder.work.openAutostartSettings
import com.maksforge.larder.work.openBatterySettings
import com.maksforge.larder.work.rememberNotificationPermissionAsk
import com.maksforge.larder.work.rememberPhotoLibraryAsk

@Composable
fun PhotoBackupScreen(
    onBack: () -> Unit,
    onOpenAlbums: () -> Unit,
    onPair: (String) -> Unit,
    viewModel: PhotoBackupViewModel = viewModel(factory = PhotoBackupViewModel.Factory, extras = appViewModelExtras()),
) {
    val context = LocalContext.current
    val library = (context.applicationContext as MainApplication).container.photoLibrary
    val shown by viewModel.state.collectAsStateWithLifecycle()
    val asking by viewModel.asking.collectAsStateWithLifecycle()
    val justTurnedOn by viewModel.justTurnedOn.collectAsStateWithLifecycle()
    val pairing = rememberPairingEntry(onPair)
    var notified by remember { mutableStateOf(context.notificationsAllowed()) }
    var batteryFree by remember { mutableStateOf(context.batteryUnrestricted()) }
    var beingAsked by rememberSaveable { mutableStateOf(false) }
    var seesAll by remember { mutableStateOf(library.access() == LibraryAccess.Full) }
    var notificationsSpent by rememberSaveable { mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) }
    var librarySpent by rememberSaveable { mutableStateOf(false) }
    var wantsOn by rememberSaveable { mutableStateOf(false) }

    val askNotifications =
        rememberNotificationPermissionAsk {
            beingAsked = false
            notified = context.notificationsAllowed()
            // A grant says nothing of whether Android would ask again, and before Android 13 it never does.
            if (it != NotificationPermissionOutcome.Granted) {
                notificationsSpent = it == NotificationPermissionOutcome.PermanentlyDenied
            }
        }

    fun allowed() {
        wantsOn = false
        librarySpent = false
        viewModel.askOrTurnOn()
    }

    val askLibrary =
        rememberPhotoLibraryAsk { outcome ->
            when (outcome) {
                PhotoLibraryOutcome.Full, PhotoLibraryOutcome.Selected -> allowed()
                PhotoLibraryOutcome.Denied -> wantsOn = false
                PhotoLibraryOutcome.PermanentlyDenied -> librarySpent = true
            }
            viewModel.look()
        }
    LifecycleResumeEffect(viewModel) {
        viewModel.look()
        notified = context.notificationsAllowed()
        seesAll = library.access() == LibraryAccess.Full
        batteryFree = context.batteryUnrestricted()
        onPauseOrDispose { }
    }
    val hasServer = shown?.server != null
    LifecycleResumeEffect(wantsOn, hasServer) {
        if (wantsOn && librarySpent && hasServer && library.access() == LibraryAccess.Full) allowed()
        onPauseOrDispose { }
    }

    LaunchedEffect(justTurnedOn) {
        if (justTurnedOn) {
            beingAsked = true
            askNotifications()
            viewModel.askedForNotifications()
        }
    }

    asking?.let {
        OlderSheet(it, onDismiss = viewModel::stopAsking, onChoose = { older -> viewModel.turnOn(onlyNew = !older) })
    }

    DetailScaffold(title = stringResource(R.string.backup_title), onBack = onBack) { modifier ->
        val state = shown ?: return@DetailScaffold
        val inDemo = state.server?.isDemo == true
        Column(modifier.verticalScroll(rememberScrollState())) {
            if (inDemo) DemoNote(stringResource(R.string.demo_backup_note, context.sizeText(DEMO_BACKUP_BYTES)))
            SwitchRow(
                title = stringResource(R.string.backup_switch),
                subtitle =
                    stringResource(
                        if (inDemo) R.string.demo_backup_switch_hint else R.string.backup_switch_hint,
                    ),
                checked = state.on,
                enabled = state.server != null,
                onChange = { on ->
                    if (on) {
                        wantsOn = true
                        askLibrary()
                    } else {
                        wantsOn = false
                        librarySpent = false
                        viewModel.turnOff()
                    }
                },
            )
            if (state.on) {
                val silent = !notified && !beingAsked && !justTurnedOn && !state.status.state.needsUser
                NewsPlace(hasNews = state.status.state.needsUser || silent) {
                    if (silent) {
                        SilentBanner(notificationsSpent, askNotifications, context::openAppNotificationSettings)
                    } else {
                        TroubleBanner(
                            state = state,
                            spent = librarySpent,
                            onAllow = askLibrary,
                            onSettings = context::openAppSettings,
                            onPair = pairing.scan,
                            onRetry = viewModel::tryNow,
                        )
                    }
                }
                if (state.status.state.needsUser) {
                    Counts(state.status)
                } else {
                    StatusCard(state, onRetry = viewModel::tryNow, onOpenAlbums = onOpenAlbums)
                    CurrentPhoto(state.status)
                }
                if (state.status.state != BackupState.NoAccess && state.status.state != BackupState.Partial) {
                    What(state, onOpenAlbums, viewModel::setOlder)
                }
                Where(state, viewModel::chooseServer, viewModel::setFolder)
                WhenItRuns(
                    state.status.setup.onMobileData,
                    inDemo,
                    viewModel::setMobileData,
                    onBattery = (context::openBatterySettings).takeUnless { batteryFree || inDemo },
                    onAutostart = context::openAutostartSettings,
                )
            } else {
                NewsPlace(hasNews = librarySpent) {
                    WarningBanner(
                        stringResource(R.string.backup_denied_title),
                        stringResource(R.string.backup_no_access_settings_body),
                        stringResource(R.string.backup_open_settings),
                        context::openAppSettings,
                        container = MaterialTheme.colorScheme.tertiaryContainer,
                        content = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                if (state.server == null) Note(stringResource(R.string.backup_no_server))
                About(mayAsk = !librarySpent && !seesAll, inDemo = inDemo, onlyNew = state.onlyNew)
                if (state.server != null) Where(state, viewModel::chooseServer, viewModel::setFolder)
            }
            Spacer(Modifier.height(Spacing.section))
        }
    }
}

@Composable
private fun Note(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.tight),
    )

@Composable
private fun Card(
    modifier: Modifier,
    spacing: Arrangement.Vertical,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = MaterialTheme.shapes.medium,
    modifier = modifier.fillMaxWidth(),
) { Column(Modifier.padding(Spacing.base), verticalArrangement = spacing, content = content) }

@Composable
private fun About(
    mayAsk: Boolean,
    inDemo: Boolean,
    onlyNew: Boolean,
) = Card(
    Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.tight),
    Arrangement.spacedBy(Spacing.snug),
) {
    val lines =
        listOfNotNull(
            R.string.backup_about_start,
            (if (onlyNew) R.string.backup_older_left_out else R.string.backup_about_older).takeIf { !inDemo },
            R.string.backup_about_wifi.takeIf { !inDemo },
            R.string.backup_about_keeps.takeIf { !inDemo },
            R.string.backup_about_ask.takeIf { mayAsk },
        )
    for (line in lines) Text(stringResource(line), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun SilentBanner(
    spent: Boolean,
    onAllow: () -> Unit,
    onSettings: () -> Unit,
) = WarningBanner(
    stringResource(R.string.backup_silent_title),
    stringResource(R.string.backup_silent_body),
    stringResource(if (spent) R.string.backup_open_settings else R.string.backup_allow),
    if (spent) onSettings else onAllow,
    container = MaterialTheme.colorScheme.tertiaryContainer,
    content = MaterialTheme.colorScheme.onTertiaryContainer,
)

@Composable
private fun TroubleBanner(
    state: PhotoBackupUiState,
    spent: Boolean,
    onAllow: () -> Unit,
    onSettings: () -> Unit,
    onPair: () -> Unit,
    onRetry: () -> Unit,
) {
    val server = state.server?.name.orEmpty()
    val title = state.status.title(server)
    when (state.status.state) {
        BackupState.NoAccess ->
            if (spent) {
                WarningBanner(
                    title,
                    stringResource(R.string.backup_no_access_settings_body),
                    stringResource(R.string.backup_open_settings),
                    onSettings,
                )
            } else {
                WarningBanner(
                    title,
                    stringResource(R.string.backup_no_access_body),
                    stringResource(R.string.backup_allow),
                    onAllow,
                )
            }
        BackupState.Partial ->
            WarningBanner(
                title,
                stringResource(R.string.backup_partial_body),
                stringResource(R.string.backup_open_settings),
                onSettings,
            )
        BackupState.Revoked ->
            WarningBanner(
                title,
                stringResource(R.string.revoked_body, server),
                stringResource(R.string.revoked_pair),
                onPair,
            )
        BackupState.OtherKey ->
            WarningBanner(
                title,
                stringResource(R.string.revoked_other_body),
                stringResource(R.string.revoked_pair),
                onPair,
            )
        BackupState.ServerFull ->
            WarningBanner(
                title,
                stringResource(R.string.backup_full_body),
                stringResource(R.string.action_retry),
                onRetry,
            )
        else -> Unit
    }
}

@Composable
private fun Counts(status: BackupStatus) {
    if (status.total > 0) Note(stringResource(R.string.backup_progress, status.done, status.total))
    if (status.setup.completedAt > 0) Note(lastDone(status))
}

@Composable
private fun lastDone(status: BackupStatus) =
    stringResource(R.string.backup_last_done, LocalContext.current.dateText(status.setup.completedAt))

@Composable
private fun StatusCard(
    state: PhotoBackupUiState,
    onRetry: () -> Unit,
    onOpenAlbums: () -> Unit,
) {
    val status = state.status
    val colors = MaterialTheme.colorScheme
    val fine = status.state in setOf(BackupState.Running, BackupState.Done, BackupState.NothingNew)
    val sentence =
        when (status.state) {
            BackupState.Running -> R.string.backup_running_hint
            BackupState.NeedsWifi -> R.string.backup_wifi_body
            BackupState.WaitsForServer -> R.string.backup_server_body
            BackupState.Paused -> R.string.backup_paused_body
            BackupState.Refused -> R.string.backup_refused_body
            BackupState.NoAlbum -> R.string.backup_no_album_body
            BackupState.NothingNew -> R.string.backup_nothing_new_body
            else -> null
        }
    Card(Modifier.padding(Spacing.base), Arrangement.spacedBy(Spacing.tight)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.tight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (fine) StatusMark(Mark.Dot, colors.primary) else StatusMark(Mark.Ring, colors.tertiary)
            Text(
                status.title(state.server?.name.orEmpty()),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.announcedWhen(true),
            )
        }
        if (status.total > 0 && status.left > 0) {
            LinearProgressIndicator(
                progress = { status.done.toFloat() / status.total },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
            )
        }
        if (status.total > 0) Quiet(stringResource(R.string.backup_progress, status.done, status.total))
        if (sentence != null) Quiet(stringResource(sentence))
        if (state.onlyNew) Quiet(stringResource(R.string.backup_older_left_out))
        if (status.state == BackupState.Done && state.server?.isDemo == true) {
            Quiet(stringResource(R.string.demo_backup_done, LocalContext.current.sizeText(DEMO_BACKUP_BYTES)))
        }
        val leftOut = status.setup.leftOut
        if (leftOut > 0 && status.state != BackupState.Refused) {
            Text(
                pluralStringResource(R.plurals.backup_skipped, leftOut, leftOut),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.tertiary,
            )
        }
        if (status.setup.completedAt > 0 && status.state != BackupState.NothingNew) Quiet(lastDone(status))
        when (status.state) {
            BackupState.WaitsForServer, BackupState.Refused, BackupState.SomeLeftOut ->
                TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            BackupState.NoAlbum, BackupState.Empty ->
                TextButton(onClick = onOpenAlbums) { Text(stringResource(R.string.backup_choose_albums)) }
            else -> Unit
        }
    }
}

@Composable
private fun Quiet(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun CurrentPhoto(status: BackupStatus) {
    val photo = status.current?.current ?: return
    if (status.state != BackupState.Running) return
    val colors = MaterialTheme.colorScheme
    val percent = Progress(photo.key, status.current.done, photo.size).percent
    EntryRow(
        name = photo.name,
        detail = stringResource(R.string.files_uploading, percent),
        tile = {
            Tile(
                R.drawable.ic_upload,
                colors.primaryContainer,
                colors.onPrimaryContainer,
                stringResource(R.string.kind_upload),
            )
        },
        progress = percent,
    )
}

@Composable
private fun What(
    state: PhotoBackupUiState,
    onOpenAlbums: () -> Unit,
    onOlder: (Boolean) -> Unit,
) {
    val chosen = state.chosenAlbums
    SectionHeader(stringResource(R.string.backup_what))
    LinkRow(
        title = stringResource(R.string.backup_albums),
        target = LinkTarget.Inside,
        onClick = onOpenAlbums,
        subtitle =
            when (chosen?.size) {
                null -> null
                0 -> stringResource(R.string.backup_albums_none)
                1 -> chosen.single().name
                else -> pluralStringResource(R.plurals.backup_albums_chosen, chosen.size, chosen.size)
            },
    )
    if (state.server?.isDemo != true) {
        SwitchRow(
            title = stringResource(R.string.backup_older),
            subtitle = stringResource(R.string.backup_older_hint),
            checked = !state.onlyNew,
            onChange = onOlder,
        )
        Note(stringResource(R.string.backup_deleted_note))
    }
}

@Composable
private fun Where(
    state: PhotoBackupUiState,
    onChoose: (PairedServer) -> Unit,
    onFolder: (List<String>) -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }

    SectionHeader(stringResource(R.string.backup_where))
    if (state.server?.isDemo != true) {
        FactRow(stringResource(R.string.backup_server), state.server?.name.orEmpty())
    }
    FactRow(stringResource(R.string.kind_folder), state.folder, stringResource(R.string.backup_folder_hint))
    if (state.server?.isDemo != true) {
        LinkRow(stringResource(R.string.backup_change_folder), LinkTarget.Here, onClick = { naming = true })
    }
    if (naming) {
        FolderDialog(state.folder, onDismiss = { naming = false }) {
            naming = false
            onFolder(it)
        }
    }
    if (state.servers.size > 1) {
        LinkRow(stringResource(R.string.backup_change_server), LinkTarget.Here, onClick = { choosing = true })
    }

    if (choosing) {
        ServerSheet(state, onDismiss = { choosing = false }) { server ->
            choosing = false
            when {
                server.id == state.server?.id -> Unit
                state.on -> confirming = server.id
                else -> onChoose(server)
            }
        }
    }
    state.servers.firstOrNull { it.id == confirming }?.let { server ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.backup_change_title, server.name)) },
            text = {
                Text(
                    stringResource(
                        if (state.onlyNew) R.string.backup_change_body_new else R.string.backup_change_body,
                    ),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = null
                        onChoose(server)
                    },
                ) { Text(stringResource(R.string.backup_change_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun OlderSheet(
    waiting: OlderPhotos,
    onDismiss: () -> Unit,
    onChoose: (older: Boolean) -> Unit,
) = ScrollingSheet(onDismiss, opensFully = true) {
    val size = LocalContext.current.sizeText(waiting.bytes)
    Text(
        stringResource(R.string.backup_older_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = Spacing.base).semantics { heading() },
    )
    SheetRow(
        stringResource(R.string.backup_older_yes),
        onClick = { onChoose(true) },
        hint = pluralStringResource(R.plurals.backup_older_waiting, waiting.count, waiting.count, size),
    )
    SheetRow(
        stringResource(R.string.backup_older_no),
        onClick = { onChoose(false) },
        hint = stringResource(R.string.backup_older_no_hint),
    )
}

private const val FITS_KEYBOARD_DP = 480

@Composable
private fun FolderDialog(
    folder: String,
    onDismiss: () -> Unit,
    onChange: (List<String>) -> Unit,
) {
    var path by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(folder, TextRange(folder.length)))
    }
    val wanted = PhotoBackup.folderNamed(path.text)
    val bad = wanted == null && path.text.isNotBlank()
    val reserved = path.text.split('/').any { it.trim().startsWith(PhotoBackup.RESERVED, ignoreCase = true) }

    // Kept above the keyboard, or it covers the buttons. A phone on its side has no room for both, and there the field stays.
    val fitsBoth = LocalConfiguration.current.screenHeightDp >= FITS_KEYBOARD_DP
    AlertDialog(
        modifier = if (fitsBoth) Modifier.imePadding() else Modifier,
        properties = DialogProperties(decorFitsSystemWindows = !fitsBoth),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_change_folder)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.base),
            ) {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { wanted?.let(onChange) }),
                    label = { Text(stringResource(R.string.kind_folder)) },
                    isError = bad,
                    supportingText = {
                        Text(
                            when {
                                !bad -> stringResource(R.string.backup_folder_slash)
                                reserved ->
                                    stringResource(R.string.backup_folder_reserved, PhotoBackup.RESERVED)
                                else -> stringResource(R.string.backup_folder_bad)
                            },
                            modifier = Modifier.announcedWhen(bad),
                        )
                    },
                )
                Text(stringResource(R.string.backup_folder_body))
            }
        },
        confirmButton = {
            TextButton(enabled = wanted != null, onClick = { wanted?.let(onChange) }) {
                Text(stringResource(R.string.backup_change_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerSheet(
    state: PhotoBackupUiState,
    onDismiss: () -> Unit,
    onChoose: (PairedServer) -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(
            stringResource(R.string.servers_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = Spacing.base).semantics { heading() },
        )
        for (server in state.servers) {
            ServerChoice(server, status = null, chosen = server.id == state.server?.id, onChoose = { onChoose(server) })
        }
    }
}

@Composable
private fun WhenItRuns(
    onMobileData: Boolean,
    inDemo: Boolean,
    onChange: (Boolean) -> Unit,
    /** Null when there is nothing to gain. */
    onBattery: (() -> Unit)?,
    onAutostart: () -> Unit,
) {
    SectionHeader(stringResource(R.string.backup_when))
    SwitchRow(
        title = stringResource(R.string.backup_mobile),
        subtitle = stringResource(if (inDemo) R.string.demo_backup_mobile_hint else R.string.backup_mobile_hint),
        checked = onMobileData,
        enabled = !inDemo,
        onChange = onChange,
    )
    Note(stringResource(R.string.backup_runs_note))
    if (onBattery != null) {
        LinkRow(
            title = stringResource(R.string.backup_battery),
            subtitle =
                stringResource(
                    if (batteryChoiceIsPerApp) R.string.backup_battery_hint else R.string.backup_battery_hint_old,
                ),
            target = LinkTarget.Outside,
            onClick = onBattery,
        )
    }
    if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
        LinkRow(
            title = stringResource(R.string.backup_autostart),
            subtitle = stringResource(R.string.backup_autostart_hint),
            target = LinkTarget.Outside,
            onClick = onAutostart,
        )
    }
}
