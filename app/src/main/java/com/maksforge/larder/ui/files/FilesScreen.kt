package com.maksforge.larder.ui.files

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.percent
import com.maksforge.larder.transfer.stoppedPercent
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.Breadcrumb
import com.maksforge.larder.ui.common.EmptyState
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.FileSheet
import com.maksforge.larder.ui.common.NewFolderDialog
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.ProblemPane
import com.maksforge.larder.ui.common.StatusLine
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.UnreachablePane
import com.maksforge.larder.ui.common.WideButton
import com.maksforge.larder.ui.common.dateText
import com.maksforge.larder.ui.common.factsText
import com.maksforge.larder.ui.common.fileIcon
import com.maksforge.larder.ui.common.openedFileSaver
import com.maksforge.larder.ui.common.rememberDownload
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.ui.demo.DemoNote
import com.maksforge.larder.ui.demo.LeaveDemoDialog
import com.maksforge.larder.work.rememberNotificationPermissionAsk
import kotlinx.coroutines.launch

private enum class Sheet { Servers, Add }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    onPair: (String) -> Unit,
    onOpenServer: (String) -> Unit,
    onView: (OpenedFile) -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenBackup: () -> Unit,
    onPairFromDemo: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FilesViewModel = viewModel(factory = FilesViewModel.Factory, extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val entry = rememberPairingEntry(onPair)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
    var leavingDemo by rememberSaveable { mutableStateOf(false) }
    var namingFolder by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable(stateSaver = openedFileSaver) { mutableStateOf<OpenedFile?>(null) }

    LifecycleResumeEffect(viewModel) {
        viewModel.resume()
        onPauseOrDispose { }
    }
    BackHandler(enabled = state.current != null && state.folder.isNotEmpty()) {
        viewModel.openFolder(state.folder.dropLast(1))
    }

    fun say(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val view = resources.getString(R.string.action_view)
            val result = snackbar.showSnackbar(message, view, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onOpenTransfers()
        }
    }

    // Refusing costs only the progress notification, so nothing waits on the answer.
    val askNotifications = rememberNotificationPermissionAsk { }

    fun upload(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        viewModel.upload(uris)
        askNotifications()
        say(resources.getQuantityString(R.plurals.uploads_started, uris.size, uris.size))
    }

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::upload)
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::upload)
    val download = rememberDownload { say(resources.getString(R.string.download_started)) }

    Scaffold(
        modifier = modifier,
        topBar = {
            if (state.current != null) {
                TopAppBar(
                    title = { ServerTitle(state, onClick = { sheet = Sheet.Servers }) },
                    actions = {
                        if (state.pane is Pane.Listing) {
                            IconButton(onClick = viewModel::refresh) {
                                Icon(Icons.Filled.Refresh, stringResource(R.string.files_refresh))
                            }
                        }
                    },
                    expandedHeight = serverTitleHeight(),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state.current != null && state.pane is Pane.Listing) {
                FloatingActionButton(onClick = { sheet = Sheet.Add }) {
                    Icon(Icons.Filled.Add, stringResource(R.string.add_action))
                }
            }
        },
    ) { insets ->
        val current = state.current
        when {
            !state.ready -> Unit
            current == null ->
                FirstRun(
                    entry,
                    onDemo = { onFailed ->
                        viewModel.startDemo {
                            onFailed()
                            scope.launch { snackbar.showSnackbar(resources.getString(R.string.stop_phone_full)) }
                        }
                    },
                    Modifier.padding(insets),
                )
            else ->
                Column(Modifier.padding(insets)) {
                    if (state.folder.isNotEmpty()) Breadcrumb(state.folder, viewModel::openFolder)
                    ServerPane(
                        state = state,
                        current = current,
                        viewModel = viewModel,
                        onOpenFile = {
                            val file = OpenedFile(current.id, state.folder, it)
                            if (mediaKind(it.name) == null) opened = file else onView(file)
                        },
                        onFileDetails = { opened = OpenedFile(current.id, state.folder, it) },
                        onPairAgain = entry.scan,
                        onRemove = { onOpenServer(current.id) },
                        onOpenSupport = onOpenSupport,
                        onOpenBackup = onOpenBackup,
                        onPairFromDemo = onPairFromDemo,
                        onLeaveDemo = { leavingDemo = true },
                    )
                }
        }
    }

    val folderName = state.folder.lastOrNull() ?: stringResource(R.string.files_all)
    when (sheet) {
        Sheet.Servers ->
            ServersSheet(
                state = state,
                onDismiss = { sheet = null },
                onChoose = {
                    sheet = null
                    if (it.id != state.current?.id) viewModel.choose(it)
                },
                onDetails = {
                    sheet = null
                    onOpenServer(it)
                },
                onAdd = {
                    sheet = null
                    entry.scan()
                },
                onPaste = {
                    sheet = null
                    entry.paste()
                },
                onPairFromDemo = {
                    sheet = null
                    onPairFromDemo()
                },
                onLeaveDemo = {
                    sheet = null
                    leavingDemo = true
                },
            )
        Sheet.Add ->
            AddSheet(
                folderName = folderName,
                inDemo = state.current?.isDemo == true,
                onDismiss = { sheet = null },
                onPhotos = {
                    sheet = null
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                onFiles = {
                    sheet = null
                    documents.launch(arrayOf("*/*"))
                },
                onFolder = {
                    sheet = null
                    namingFolder = true
                },
            )
        null -> Unit
    }
    if (namingFolder) {
        NewFolderDialog(folderName, onDismiss = { namingFolder = false }, onCreate = viewModel::makeFolder)
    }
    if (leavingDemo) {
        LeaveDemoDialog(onDismiss = { leavingDemo = false }, onLeft = { leavingDemo = false })
    }
    opened?.let { file ->
        FileSheet(
            file = file,
            onDismiss = { opened = null },
            onDownload = {
                opened = null
                download(file)
            },
        )
    }
}

@Composable
private fun ServerTitle(
    state: FilesUiState,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        Modifier.clickable(onClickLabel = stringResource(R.string.files_switch), role = Role.Button, onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.current?.name.orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
        }
        StatusLine(state.pane, state.status, inDemo = state.current?.isDemo == true)
    }
}

/** The bar's own height is fixed, and cuts the second line off when the phone's text is large. */
@Composable
private fun serverTitleHeight(): Dp {
    val type = MaterialTheme.typography
    val lines = with(LocalDensity.current) { type.titleLarge.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() }
    return maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, lines + Spacing.base)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerPane(
    state: FilesUiState,
    current: PairedServer,
    viewModel: FilesViewModel,
    onOpenFile: (RemoteEntry) -> Unit,
    onFileDetails: (RemoteEntry) -> Unit,
    onPairAgain: () -> Unit,
    onRemove: () -> Unit,
    onOpenSupport: () -> Unit,
    onOpenBackup: () -> Unit,
    onPairFromDemo: () -> Unit,
    onLeaveDemo: () -> Unit,
) {
    when (val pane = state.pane) {
        Pane.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        Pane.Unreachable -> UnreachablePane(current, onRetry = { viewModel.openFolder(state.folder) })
        Pane.Revoked ->
            RevokedPane(
                stringResource(R.string.revoked_title),
                stringResource(R.string.revoked_body, current.name),
                onPairAgain,
                onRemove,
            )
        Pane.OtherKey ->
            RevokedPane(
                stringResource(R.string.revoked_other_key, current.name),
                stringResource(R.string.revoked_other_body),
                onPairAgain,
                onRemove,
            )
        is Pane.Problem ->
            ProblemPane(
                icon = R.drawable.ic_folder,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer,
                title = state.folder.lastOrNull() ?: stringResource(R.string.files_all),
                body = stringResource(R.string.files_failed, pane.message),
            ) { WideButton(R.string.action_retry) { viewModel.openFolder(state.folder) } }
        is Pane.Listing ->
            PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = viewModel::refresh, Modifier.fillMaxSize()) {
                if (pane.entries.isEmpty() && state.uploads.isEmpty()) EmptyState(stringResource(R.string.files_empty))
                FileList(
                    state = state,
                    entries = pane.entries,
                    viewModel = viewModel,
                    onOpenFile = onOpenFile,
                    onFileDetails = onFileDetails,
                    onOpenSupport = onOpenSupport,
                    onOpenBackup = onOpenBackup,
                    onPairFromDemo = onPairFromDemo,
                    onLeaveDemo = onLeaveDemo,
                )
            }
    }
}

@Composable
private fun FileList(
    state: FilesUiState,
    entries: List<RemoteEntry>,
    viewModel: FilesViewModel,
    onOpenFile: (RemoteEntry) -> Unit,
    onFileDetails: (RemoteEntry) -> Unit,
    onOpenSupport: () -> Unit,
    onOpenBackup: () -> Unit,
    onPairFromDemo: () -> Unit,
    onLeaveDemo: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
        if (state.current?.isDemo == true && state.folder.isEmpty()) {
            item("demo") {
                Box(Modifier.padding(horizontal = Spacing.base)) {
                    DemoCard(onPair = onPairFromDemo, onLeave = onLeaveDemo)
                }
            }
        }
        if (state.showBackupAsk) {
            item("backup") {
                Box(Modifier.padding(horizontal = Spacing.base)) {
                    BackupAskCard(onSetUp = onOpenBackup, onDecline = viewModel::answerBackupAsk)
                }
            }
        }
        if (state.showTipAsk) {
            item("tip") {
                Box(Modifier.padding(horizontal = Spacing.base)) {
                    TipAskCard(
                        onTip = {
                            viewModel.answerTipAsk()
                            onOpenSupport()
                        },
                        onDecline = viewModel::answerTipAsk,
                    )
                }
            }
        }
        items(state.uploads, key = { "upload-${it.id}" }) { upload ->
            val percent = state.progress?.takeIf { it.id == upload.id }?.percent
            EntryRow(
                name = upload.name,
                detail =
                    percent?.let { stringResource(R.string.files_uploading, it) }
                        ?: stringResource(R.string.files_waiting),
                tile = {
                    Tile(
                        R.drawable.ic_upload,
                        colors.primaryContainer,
                        colors.onPrimaryContainer,
                        stringResource(R.string.kind_upload),
                    )
                },
                progress = percent ?: upload.stoppedPercent,
                trailing = {
                    IconButton(onClick = { viewModel.cancelUpload(upload.id) }) {
                        Icon(Icons.Filled.Close, stringResource(R.string.transfers_cancel, upload.name))
                    }
                },
            )
        }
        items(entries, key = { "entry-${it.name}" }) { entry ->
            val date = context.dateText(entry.modified)
            EntryRow(
                name = entry.name,
                detail = if (entry.folder) date else context.factsText(entry),
                tile = {
                    if (entry.folder) {
                        Tile(
                            R.drawable.ic_folder,
                            colors.secondaryContainer,
                            colors.onSecondaryContainer,
                            stringResource(R.string.kind_folder),
                        )
                    } else {
                        Tile(fileIcon(entry.name), colors.surfaceContainerHigh, colors.onSurfaceVariant)
                    }
                },
                onClick = { if (entry.folder) viewModel.openFolder(state.folder + entry.name) else onOpenFile(entry) },
                onMore = if (entry.folder) null else ({ onFileDetails(entry) }),
            )
        }
    }
}

@Composable
private fun RevokedPane(
    title: String,
    body: String,
    onPairAgain: () -> Unit,
    onRemove: () -> Unit,
) = ProblemPane(
    icon = R.drawable.ic_computer,
    container = MaterialTheme.colorScheme.errorContainer,
    content = MaterialTheme.colorScheme.onErrorContainer,
    title = title,
    body = body,
) {
    WideButton(R.string.revoked_pair, onPairAgain)
    TextButton(onClick = onRemove, modifier = Modifier.padding(top = Spacing.tight)) {
        Text(stringResource(R.string.remove_action))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServersSheet(
    state: FilesUiState,
    onDismiss: () -> Unit,
    onChoose: (PairedServer) -> Unit,
    onDetails: (String) -> Unit,
    onAdd: () -> Unit,
    onPaste: () -> Unit,
    onPairFromDemo: () -> Unit,
    onLeaveDemo: () -> Unit,
) = ScrollingSheet(onDismiss) {
    val inDemo = state.current?.isDemo == true
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(if (inDemo) R.string.demo_card_title else R.string.servers_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = Spacing.base).semantics { heading() },
    )
    for (server in state.servers) {
        val selected = server.id == state.current?.id
        val status = state.statuses[server.id]
        EntryRow(
            name = server.name,
            detail =
                when {
                    server.isDemo -> stringResource(R.string.demo_status)
                    status != null ->
                        stringResource(
                            R.string.files_free_of,
                            context.sizeText(status.freeBytes),
                            context.sizeText(status.totalBytes),
                        )
                    else -> stringResource(R.string.reach_last, context.dateText(server.lastReached))
                },
            tile = {
                if (server.isDemo) {
                    Tile(R.drawable.ic_phone, colors.secondaryContainer, colors.onSecondaryContainer)
                } else if (selected) {
                    Tile(R.drawable.ic_computer, colors.primaryContainer, colors.onPrimaryContainer)
                } else {
                    Tile(R.drawable.ic_computer, colors.surfaceContainerHigh, colors.onSurfaceVariant)
                }
            },
            onClick = { onChoose(server) },
        ) {
            if (selected) Icon(Icons.Filled.Check, stringResource(R.string.servers_current), tint = colors.primary)
            IconButton(onClick = { onDetails(server.id) }) {
                Icon(Icons.Filled.Info, stringResource(R.string.servers_details, server.name))
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = Spacing.tight))
    if (inDemo) {
        SheetRow(stringResource(R.string.demo_pair), onPairFromDemo, stringResource(R.string.demo_pair_hint))
        SheetRow(stringResource(R.string.demo_leave), onLeaveDemo)
    } else {
        SheetRow(stringResource(R.string.servers_add), onAdd)
        SheetRow(stringResource(R.string.first_paste), onPaste)
    }
}

/** In landscape a sheet is lower than its rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScrollingSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.verticalScroll(rememberScrollState()), content = content)
}

@Composable
private fun SheetRow(
    text: String,
    onClick: () -> Unit,
    hint: String? = null,
) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(Spacing.base),
    verticalArrangement = Arrangement.spacedBy(Spacing.hair),
) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
    if (hint != null) {
        Text(
            hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSheet(
    folderName: String,
    inDemo: Boolean,
    onDismiss: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    onFolder: () -> Unit,
) = ScrollingSheet(onDismiss) {
    Text(
        stringResource(R.string.add_to, folderName),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = Spacing.base, vertical = Spacing.tight).semantics { heading() },
    )
    if (inDemo) DemoNote(stringResource(R.string.demo_upload_note))
    val losesLocation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    SheetRow(
        stringResource(R.string.add_photos),
        onPhotos,
        if (losesLocation) stringResource(R.string.add_photos_hint) else null,
    )
    SheetRow(
        stringResource(R.string.add_files),
        onFiles,
        if (losesLocation) stringResource(R.string.add_files_hint) else null,
    )
    SheetRow(stringResource(R.string.add_folder), onFolder)
}
