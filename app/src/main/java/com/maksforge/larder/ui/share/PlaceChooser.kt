package com.maksforge.larder.ui.share

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maksforge.larder.R
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.common.Breadcrumb
import com.maksforge.larder.ui.common.EntryRow
import com.maksforge.larder.ui.common.NewFolderDialog
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.ProblemPane
import com.maksforge.larder.ui.common.StatusLine
import com.maksforge.larder.ui.common.Tile
import com.maksforge.larder.ui.common.UnreachablePane
import com.maksforge.larder.ui.common.WideButton
import com.maksforge.larder.ui.common.dateText
import com.maksforge.larder.ui.common.sizeText

private const val SHORT_WINDOW_DP = 480

@Composable
internal fun Place.folderName() = folder.lastOrNull() ?: stringResource(R.string.files_all)

@Composable
internal fun ColumnScope.FolderChooser(
    state: ShareUiState,
    place: Place,
    viewModel: ShareViewModel,
    onOpenLarder: () -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    val folderName = place.folderName()
    val short = LocalConfiguration.current.screenHeightDp < SHORT_WINDOW_DP
    val listed = place.pane is Pane.Listing

    ChooserTitle(stringResource(R.string.share_choose), onBack = { viewModel.show(ShareView.Summary) }) {
        if (short) {
            Button(
                onClick = viewModel::uploadHere,
                enabled = listed,
                modifier = Modifier.padding(end = Spacing.tight),
            ) {
                Text(stringResource(R.string.share_upload_here))
            }
        }
    }
    Column(Modifier.weight(1f)) {
        if (state.servers.size > 1) {
            ServerSwitch(state, place, onClick = { viewModel.show(ShareView.Servers) })
        }
        if (place.folder.isNotEmpty()) Breadcrumb(place.folder) { viewModel.browse(place.server, it) }
        when (val pane = place.pane) {
            Pane.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is Pane.Listing ->
                Folders(
                    folders = pane.entries.filter { it.folder },
                    parent = folderName,
                    onOpen = { viewModel.browse(place.server, place.folder + it.name) },
                    onNew = { naming = true },
                )
            Pane.Unreachable ->
                UnreachablePane(place.server, onRetry = { viewModel.browse(place.server, place.folder) })
            Pane.Revoked ->
                Refused(
                    stringResource(R.string.revoked_title),
                    stringResource(R.string.revoked_body, place.server.name),
                    onOpenLarder,
                )
            Pane.OtherKey ->
                Refused(
                    stringResource(R.string.revoked_other_key, place.server.name),
                    stringResource(R.string.revoked_other_body),
                    onOpenLarder,
                )
            is Pane.Problem ->
                ProblemPane(
                    icon = R.drawable.ic_folder,
                    container = MaterialTheme.colorScheme.tertiaryContainer,
                    content = MaterialTheme.colorScheme.onTertiaryContainer,
                    title = folderName,
                    body = stringResource(R.string.files_failed, pane.message),
                ) { WideButton(R.string.action_retry) { viewModel.browse(place.server, place.folder) } }
        }
    }
    if (!short) {
        HorizontalDivider()
        Column(Modifier.padding(Spacing.base)) {
            WideButton(R.string.share_upload_here, enabled = listed, viewModel::uploadHere)
        }
    }
    if (naming) NewFolderDialog(folderName, onDismiss = { naming = false }, onCreate = viewModel::makeFolder)
}

@Composable
private fun Refused(
    title: String,
    body: String,
    onOpenLarder: () -> Unit,
) = ProblemPane(
    icon = R.drawable.ic_computer,
    container = MaterialTheme.colorScheme.errorContainer,
    content = MaterialTheme.colorScheme.onErrorContainer,
    title = title,
    body = body,
) { WideButton(R.string.share_open_app, onOpenLarder) }

@Composable
private fun ChooserTitle(
    title: String,
    onBack: () -> Unit,
    action: @Composable () -> Unit = {},
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Spacing.hair),
) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
    }
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.weight(1f).semantics { heading() },
    )
    action()
}

@Composable
private fun ServerSwitch(
    state: ShareUiState,
    place: Place,
    onClick: () -> Unit,
) = Column(
    Modifier
        .fillMaxWidth()
        .clickable(onClickLabel = stringResource(R.string.files_switch), role = Role.Button, onClick = onClick)
        .padding(horizontal = Spacing.base, vertical = Spacing.tight),
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(place.server.name, style = MaterialTheme.typography.titleMedium)
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null)
    }
    StatusLine(place.pane, state.statuses[place.server.id])
}

@Composable
private fun Folders(
    folders: List<RemoteEntry>,
    parent: String,
    onOpen: (RemoteEntry) -> Unit,
    onNew: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    LazyColumn {
        item("new") {
            EntryRow(
                name = stringResource(R.string.add_folder),
                detail = stringResource(R.string.folder_goes_in, parent),
                tile = { Tile(R.drawable.ic_folder_new, colors.surfaceContainerHigh, colors.primary) },
                onClick = onNew,
            )
        }
        items(folders, key = { "folder-${it.name}" }) { folder ->
            EntryRow(
                name = folder.name,
                detail = context.dateText(folder.modified),
                tile = {
                    Tile(
                        R.drawable.ic_folder,
                        colors.secondaryContainer,
                        colors.onSecondaryContainer,
                        stringResource(R.string.kind_folder),
                    )
                },
                onClick = { onOpen(folder) },
            )
        }
    }
}

@Composable
internal fun ColumnScope.ServerChooser(
    state: ShareUiState,
    place: Place,
    viewModel: ShareViewModel,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    ChooserTitle(stringResource(R.string.servers_title), onBack = { viewModel.show(ShareView.Folders) })
    LazyColumn(Modifier.weight(1f)) {
        items(state.servers, key = { it.id }) { server ->
            val chosen = server.id == place.server.id
            val status = state.statuses[server.id]
            Column(
                Modifier.selectable(selected = chosen, role = Role.RadioButton) {
                    viewModel.browse(server, server.lastShareFolder)
                },
            ) {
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
        }
    }
}
