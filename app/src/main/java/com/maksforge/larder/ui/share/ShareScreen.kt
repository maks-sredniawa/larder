package com.maksforge.larder.ui.share

import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.PickedFile
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.NewsPlace
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.WarningBanner
import com.maksforge.larder.ui.common.WideButton
import com.maksforge.larder.ui.common.costsMobileData
import com.maksforge.larder.ui.common.fileIcon
import com.maksforge.larder.ui.common.keepsKeyboardFocus
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.demo.DemoNote
import com.maksforge.larder.work.rememberNotificationPermissionAsk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val COPY_SHOWS_AFTER_MS = 300L
private const val OPENS_WITHIN_MS = 2_000L
private const val SHORT_WINDOW_DP = 480
private const val NAMES_SHOWN = 3

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareScreen(
    intent: Intent,
    onClose: () -> Unit,
    onDone: (message: String) -> Unit,
    onOpenLarder: () -> Unit,
    viewModel: ShareViewModel =
        viewModel(factory = ShareViewModel.factory(intent), extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val copying by rememberUpdatedState(state.copying != null)
    val sheet =
        rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || !copying },
        )
    var answered by rememberSaveable { mutableStateOf(false) }
    val askNotifications = rememberNotificationPermissionAsk { answered = true }
    var asked by rememberSaveable { mutableStateOf(false) }
    val queued = state.outcome is Outcome.Started
    LaunchedEffect(queued) {
        if (!queued || asked) return@LaunchedEffect
        asked = true
        askNotifications()
    }
    CloseWhenDone(state.outcome, answered, onDone)
    if (!state.ready) return

    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(sheet) {
        withTimeoutOrNull(OPENS_WITHIN_MS) {
            snapshotFlow { sheet.currentValue }.first { it == SheetValue.Expanded }
        }
        opened = true
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        BackHandler { if (!viewModel.back()) onClose() }
        val outcome = state.outcome.takeUnless { it is Outcome.Started && it.complete }
        val target = state.target
        val place = state.chooserPlace
        val progress = state.copying.takeIf { lastsAWhile(state.copying != null) }
        val shown =
            listOf(outcome, target?.pane, state.view, place, state.copying != null, progress != null, opened)
        Column(Modifier.weight(1f, fill = false).keepsKeyboardFocus(shown)) {
            when {
                outcome != null -> OutcomeMessage(outcome, onClose)
                target == null -> NoServer(onOpenLarder, onClose)
                state.view == ShareView.Summary || place == null ->
                    TitledPane(stringResource(R.string.share_title)) {
                        Summary(
                            state,
                            progress,
                            target,
                            opened,
                            viewModel,
                            onCancel = onClose,
                            onOpenLarder = onOpenLarder,
                        )
                    }
                state.view == ShareView.Servers ->
                    TitledPane(stringResource(R.string.servers_title)) { ServerChooser(state, place, viewModel) }
                else ->
                    TitledPane(stringResource(R.string.share_choose) + ": " + place.folderName()) {
                        FolderChooser(state, place, viewModel, onOpenLarder)
                    }
            }
        }
    }
}

@Composable
private fun lastsAWhile(copying: Boolean): Boolean {
    var lasts by remember { mutableStateOf(false) }
    LaunchedEffect(copying) {
        lasts = false
        if (!copying) return@LaunchedEffect
        delay(COPY_SHOWS_AFTER_MS)
        lasts = true
    }
    return lasts
}

@Composable
private fun ColumnScope.TitledPane(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    Modifier.weight(1f, fill = false).fillMaxWidth().semantics { paneTitle = title },
    content = content,
)

@Composable
private fun CloseWhenDone(
    outcome: Outcome?,
    answered: Boolean,
    onDone: (String) -> Unit,
) {
    val resources = LocalResources.current
    LaunchedEffect(outcome, answered) {
        if (outcome !is Outcome.Started || !outcome.complete || !answered) return@LaunchedEffect
        val text = if (outcome.waiting) R.plurals.uploads_waiting else R.plurals.uploads_started
        onDone(resources.getQuantityString(text, outcome.uploads, outcome.uploads))
    }
}

/** The buttons stay on screen while the rest scrolls, and move beside it where the window is short. */
@Composable
private fun ColumnScope.SheetLayout(
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    if (LocalConfiguration.current.screenHeightDp < SHORT_WINDOW_DP) {
        Row(Modifier.weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).verticalScroll(scroll), content = content)
            Column(
                Modifier.width(240.dp).padding(end = Spacing.base, bottom = Spacing.base),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = actions,
            )
        }
    } else {
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), content = content)
        if (scroll.maxValue in 1..<Int.MAX_VALUE) HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().padding(Spacing.base),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = actions,
        )
    }
}

@Composable
private fun Title(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = Spacing.base).semantics { heading() },
    )

@Composable
private fun ColumnScope.Summary(
    state: ShareUiState,
    copying: Copying?,
    target: Place,
    opened: Boolean,
    viewModel: ShareViewModel,
    onCancel: () -> Unit,
    onOpenLarder: () -> Unit,
) {
    // A sheet whose height changes while it opens can stop at the wrong height, so the server's answer waits.
    val firstFolder = remember { target.folder }
    val shown = if (opened) target else target.copy(folder = firstFolder)
    SheetLayout(
        actions = {
            NewsPlace(hasNews = copying != null) {
                Text(
                    pluralStringResource(R.plurals.share_copying, state.files.size, state.files.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = Spacing.tight),
                )
            }
            if (copying != null) {
                CopyProgress(copying)
            } else {
                val enabled = !target.pane.refusesUploads && state.copying == null
                WideButton(R.string.share_upload, enabled) { viewModel.upload(shown.folder) }
            }
            TextButton(onClick = onCancel, modifier = Modifier.padding(top = Spacing.tight)) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Title(stringResource(R.string.share_title))
        FilesRow(state.files, state.total)
        Destination(shown, onChoose = viewModel::chooseFolder.takeIf { state.copying == null })
        if (target.server.isDemo) DemoNote(stringResource(R.string.demo_upload_note))
        ServerNews(
            target = target,
            folderGone = state.folderGone,
            visible = opened && copying == null,
            onRetry = viewModel::check,
            onOpenLarder = onOpenLarder,
        )
        if (copying == null) FileHints(state)
    }
}

@Composable
private fun FilesRow(
    files: List<PickedFile>,
    total: Long?,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val sameKind = files.map { mediaKind(it.name) }.distinct().size == 1
    EntryRow(
        name = files.singleOrNull()?.name ?: pluralStringResource(R.plurals.share_files, files.size, files.size),
        detail = total?.let { context.sizeText(it) },
        tile = {
            val icon = if (sameKind) fileIcon(files.first().name) else R.drawable.ic_file
            Tile(icon, colors.surfaceContainerHigh, colors.onSurfaceVariant)
        },
    )
}

/** Without [onChoose] it only says where the files go. */
@Composable
private fun Destination(
    target: Place,
    onChoose: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val choose =
        if (onChoose == null) {
            Modifier.semantics(mergeDescendants = true) { }
        } else {
            Modifier.clickable(
                onClickLabel = stringResource(R.string.share_choose),
                role = Role.Button,
                onClick = onChoose,
            )
        }
    Column(choose) {
        Text(
            stringResource(R.string.kind_folder),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.base, vertical = Spacing.tight),
        )
        EntryRow(
            name = target.folderName(),
            detail =
                if (target.folder.isEmpty()) {
                    target.server.name
                } else {
                    stringResource(R.string.share_place, target.server.name, target.folder.joinToString("/"))
                },
            tile = { Tile(R.drawable.ic_folder, colors.secondaryContainer, colors.onSecondaryContainer) },
        ) {
            if (onChoose != null) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ServerNews(
    target: Place,
    folderGone: Boolean,
    visible: Boolean,
    onRetry: () -> Unit,
    onOpenLarder: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val name = target.server.name
    val warns = target.pane.refusesUploads || target.pane == Pane.Unreachable
    NewsPlace(hasNews = visible && (warns || folderGone)) {
        when (target.pane) {
            Pane.Unreachable ->
                WarningBanner(
                    stringResource(R.string.reach_title, name),
                    stringResource(R.string.share_waits_body),
                    stringResource(R.string.action_retry),
                    onRetry,
                    container = colors.tertiaryContainer,
                    content = colors.onTertiaryContainer,
                )
            Pane.Revoked ->
                WarningBanner(
                    stringResource(R.string.revoked_title),
                    stringResource(R.string.revoked_body, name),
                    stringResource(R.string.share_open_app),
                    onOpenLarder,
                )
            Pane.OtherKey ->
                WarningBanner(
                    stringResource(R.string.revoked_other_key, name),
                    stringResource(R.string.revoked_other_body),
                    stringResource(R.string.share_open_app),
                    onOpenLarder,
                )
            else -> Unit
        }
        if (folderGone) Hint(stringResource(R.string.share_folder_gone))
    }
}

@Composable
private fun FileHints(state: ShareUiState) {
    val losesLocation =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            state.files.any { mediaKind(it.name) in listOf(MediaKind.Photo, MediaKind.Video) }
    if (losesLocation) Hint(stringResource(R.string.share_location_hint))
    if (LocalContext.current.costsMobileData(
            state.total ?: 0,
            state.target
                ?.server
                ?.id
                .orEmpty(),
        )
    ) {
        Text(
            stringResource(R.string.file_metered),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.tight),
        )
    }
}

@Composable
private fun Hint(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.tight),
    )

@Composable
private fun CopyProgress(copying: Copying) =
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.tight)) {
        val context = LocalContext.current
        val total = copying.total
        if (total == null || total == 0L) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { (copying.done.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val done = context.sizeText(copying.done)
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(
            if (total == null) done else "$done / ${context.sizeText(total)}",
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
        )
        Text(stringResource(R.string.share_copying_hint), style = MaterialTheme.typography.bodyMedium, color = muted)
    }

@Composable
private fun ColumnScope.NoServer(
    onOpenLarder: () -> Unit,
    onClose: () -> Unit,
) = Message(
    title = stringResource(R.string.share_no_server_title),
    body = stringResource(R.string.share_no_server_body),
    actions = {
        WideButton(R.string.share_open_app, onOpenLarder)
        TextButton(onClick = onClose, modifier = Modifier.padding(top = Spacing.tight)) {
            Text(stringResource(R.string.action_cancel))
        }
    },
)

@Composable
private fun ColumnScope.OutcomeMessage(
    outcome: Outcome,
    onClose: () -> Unit,
) {
    val close: @Composable ColumnScope.() -> Unit = { WideButton(R.string.action_close, onClose) }
    when (outcome) {
        Outcome.NothingShared ->
            Message(stringResource(R.string.share_nothing_title), stringResource(R.string.share_nothing_body), close)
        Outcome.Unreadable ->
            Message(
                stringResource(R.string.share_unreadable_title),
                stringResource(R.string.share_unreadable_body),
                close,
            )
        Outcome.PhoneFilled ->
            Message(stringResource(R.string.stop_phone_full), stringResource(R.string.share_phone_filled_body), close)
        is Outcome.NoRoom ->
            Message(
                stringResource(R.string.stop_phone_full),
                stringResource(R.string.share_phone_full_body, LocalContext.current.sizeText(outcome.missing)),
                close,
            )
        is Outcome.Started -> {
            val title = if (outcome.waiting) R.plurals.uploads_waiting else R.plurals.uploads_started
            val missing = outcome.leftOut.size
            Message(
                pluralStringResource(title, outcome.uploads, outcome.uploads),
                pluralStringResource(R.plurals.share_left_out, missing, missing),
                close,
            ) { LeftOutNames(outcome.leftOut) }
        }
    }
}

@Composable
private fun LeftOutNames(leftOut: List<String>) =
    Column(Modifier.padding(Spacing.base), verticalArrangement = Arrangement.spacedBy(Spacing.hair)) {
        val names = leftOut.take(NAMES_SHOWN)
        val more = leftOut.size - names.size
        for (name in names) Text(name, style = MaterialTheme.typography.bodyMedium)
        if (more > 0) {
            Text(pluralStringResource(R.plurals.share_more, more, more), style = MaterialTheme.typography.bodyMedium)
        }
    }

@Composable
private fun ColumnScope.Message(
    title: String,
    body: String,
    actions: @Composable ColumnScope.() -> Unit,
    details: @Composable () -> Unit = {},
) = TitledPane("$title. $body") {
    SheetLayout(actions) {
        Title(title)
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.base, end = Spacing.base, top = Spacing.tight),
        )
        details()
    }
}
