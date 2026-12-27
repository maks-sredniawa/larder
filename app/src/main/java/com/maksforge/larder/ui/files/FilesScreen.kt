package com.maksforge.larder.ui.files

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.percent
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.EmptyState
import com.maksforge.larder.ui.common.ProblemPane
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.announcedWhen
import com.maksforge.larder.ui.common.dateText
import com.maksforge.larder.ui.common.fileIcon
import com.maksforge.larder.ui.common.sizeText
import com.maksforge.larder.work.rememberNotificationPermissionAsk
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private const val TAILSCALE = "com.tailscale.ipn"

private val openedFileSaver =
    Saver<OpenedFile?, String>(
        save = { file -> file?.let { Json.encodeToString(it) } },
        restore = { Json.decodeFromString<OpenedFile>(it) },
    )

private enum class Sheet { Servers, Add }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    onPair: (String) -> Unit,
    onOpenServer: (String) -> Unit,
    onOpenTransfers: () -> Unit,
    onOpenSupport: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FilesViewModel = viewModel(factory = FilesViewModel.Factory, extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val entry = rememberPairingEntry(onPair)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    var sheet by rememberSaveable { mutableStateOf<Sheet?>(null) }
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
    val place =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val file = opened
            opened = null
            if (uri != null && file != null) {
                viewModel.download(file, uri)
                say(resources.getString(R.string.download_started))
            }
        }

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
            current == null -> FirstRun(entry, Modifier.padding(insets))
            else ->
                Column(Modifier.padding(insets)) {
                    if (state.folder.isNotEmpty()) Breadcrumb(state.folder, viewModel::openFolder)
                    ServerPane(
                        state = state,
                        current = current,
                        viewModel = viewModel,
                        onOpenFile = { opened = OpenedFile(current.id, state.folder, it) },
                        onPairAgain = entry.scan,
                        onRemove = { onOpenServer(current.id) },
                        onOpenSupport = onOpenSupport,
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
            )
        Sheet.Add ->
            AddSheet(
                folderName = folderName,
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
    opened?.let { file ->
        FileSheet(
            file = file.entry,
            onDismiss = { opened = null },
            onDownload = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    opened = null
                    viewModel.download(file, null)
                    askNotifications()
                    say(resources.getString(R.string.download_started))
                } else {
                    place.launch(file.entry.name)
                }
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
        val colors = MaterialTheme.colorScheme
        val free = state.status?.let { stringResource(R.string.files_free, context.sizeText(it.freeBytes)) }
        val status =
            when (state.pane) {
                Pane.Unreachable -> Status(stringResource(R.string.files_cant_reach), colors.tertiary, Mark.Ring)
                is Pane.Problem -> Status(stringResource(R.string.files_problem), colors.tertiary, Mark.Ring)
                Pane.Revoked -> Status(stringResource(R.string.files_revoked), colors.error, Mark.Square)
                Pane.OtherKey -> Status(stringResource(R.string.files_other_key), colors.error, Mark.Square)
                else -> {
                    val text = free ?: stringResource(R.string.files_connecting)
                    Status(text, colors.primary, Mark.Dot, colors.onSurfaceVariant)
                }
            }
        StatusLine(status)
    }
}

/** The bar's own height is fixed, and cuts the second line off when the phone's text is large. */
@Composable
private fun serverTitleHeight(): Dp {
    val type = MaterialTheme.typography
    val lines = with(LocalDensity.current) { type.titleLarge.lineHeight.toDp() + type.bodySmall.lineHeight.toDp() }
    return maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, lines + Spacing.base)
}

private enum class Mark { Dot, Ring, Square }

/** The shape says the state too, for anyone who cannot tell the colours apart. */
private data class Status(
    val text: String,
    val color: Color,
    val mark: Mark,
    val textColor: Color = color,
)

/** Called from one place, so the node stays and TalkBack announces the new text. */
@Composable
private fun StatusLine(status: Status) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.hair),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape =
            when (status.mark) {
                Mark.Dot -> Modifier.background(status.color, CircleShape)
                Mark.Ring -> Modifier.border(2.dp, status.color, CircleShape)
                Mark.Square -> Modifier.background(status.color, RectangleShape)
            }
        Box(Modifier.size(8.dp).then(shape))
        Text(
            status.text,
            style = MaterialTheme.typography.bodySmall,
            color = status.textColor,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun Breadcrumb(
    folder: List<String>,
    onOpen: (List<String>) -> Unit,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = Spacing.tight),
    ) {
        val colors = MaterialTheme.colorScheme
        for (depth in 0..folder.size) {
            val last = depth == folder.size
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .then(
                            if (last) {
                                Modifier.semantics(mergeDescendants = true) { heading() }
                            } else {
                                Modifier.clickable(role = Role.Button) { onOpen(folder.take(depth)) }
                            },
                        ).padding(horizontal = Spacing.tight),
            ) {
                Text(
                    if (depth == 0) stringResource(R.string.files_all) else folder[depth - 1],
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) colors.onSurface else colors.onSurfaceVariant,
                )
            }
            if (!last) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerPane(
    state: FilesUiState,
    current: PairedServer,
    viewModel: FilesViewModel,
    onOpenFile: (RemoteEntry) -> Unit,
    onPairAgain: () -> Unit,
    onRemove: () -> Unit,
    onOpenSupport: () -> Unit,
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
                FileList(state, pane.entries, viewModel, onOpenFile, onOpenSupport)
            }
    }
}

@Composable
private fun FileList(
    state: FilesUiState,
    entries: List<RemoteEntry>,
    viewModel: FilesViewModel,
    onOpenFile: (RemoteEntry) -> Unit,
    onOpenSupport: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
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
                progress = percent,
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
                detail = if (entry.folder) date else "${context.sizeText(entry.size)} · $date",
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
            )
        }
    }
}

@Composable
fun EntryRow(
    name: String,
    detail: String,
    tile: @Composable () -> Unit,
    detailColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    progress: Int? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = Spacing.base, vertical = Spacing.snug),
    ) {
        tile()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.hair)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = detailColor)
            if (progress != null) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
        }
        trailing()
    }
}

@Composable
private fun WideButton(
    label: Int,
    onClick: () -> Unit,
) = Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }

@Composable
private fun UnreachablePane(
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
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Text(
        stringResource(R.string.servers_title),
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
                    status != null ->
                        stringResource(
                            R.string.files_free_of,
                            context.sizeText(status.freeBytes),
                            context.sizeText(status.totalBytes),
                        )
                    else -> stringResource(R.string.reach_last, context.dateText(server.lastReached))
                },
            tile = {
                if (selected) {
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
    SheetRow(stringResource(R.string.servers_add), onAdd)
    SheetRow(stringResource(R.string.first_paste), onPaste)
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
    onDismiss: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    onFolder: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Text(
        stringResource(R.string.add_to, folderName),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(horizontal = Spacing.base, vertical = Spacing.tight).semantics { heading() },
    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileSheet(
    file: RemoteEntry,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(bottom = Spacing.section)) {
        EntryRow(
            name = file.name,
            detail = "${context.sizeText(file.size)} · ${context.dateText(file.modified)}",
            tile = { Tile(fileIcon(file.name), colors.surfaceContainerHigh, colors.onSurfaceVariant) },
        )
        Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.base)) {
            Text(stringResource(R.string.file_download))
        }
        val place =
            if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.Q
            ) {
                R.string.file_to_downloads
            } else {
                R.string.file_to_chosen
            }
        Text(
            stringResource(place),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.base, vertical = Spacing.tight),
        )
        if (file.size > LARGE_FILE && context.onMobileData()) {
            Text(
                stringResource(R.string.file_metered),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.tertiary,
                modifier = Modifier.padding(horizontal = Spacing.base),
            )
        }
    }
}

private const val LARGE_FILE = 50_000_000L

private fun Context.onMobileData() = getSystemService<ConnectivityManager>()?.isActiveNetworkMetered == true

@Composable
private fun NewFolderDialog(
    parent: String,
    onDismiss: () -> Unit,
    onCreate: (String, (FolderProblem?) -> Unit) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<FolderProblem?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_folder)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    problem = null
                },
                singleLine = true,
                label = { Text(stringResource(R.string.folder_name)) },
                isError = problem != null,
                supportingText = {
                    Text(
                        when (problem) {
                            null -> stringResource(R.string.folder_goes_in, parent)
                            FolderProblem.Taken -> stringResource(R.string.folder_taken)
                            FolderProblem.NotAllowed -> stringResource(R.string.folder_bad)
                            FolderProblem.Failed -> stringResource(R.string.folder_failed)
                        },
                        modifier = Modifier.announcedWhen(problem != null),
                    )
                },
            )
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && !busy,
                onClick = {
                    val wanted = name.trim()
                    if ('/' in wanted || wanted == "." || wanted == "..") {
                        problem = FolderProblem.NotAllowed
                    } else {
                        busy = true
                        onCreate(wanted) {
                            busy = false
                            problem = it
                            if (it == null) onDismiss()
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
