package com.maksforge.larder.ui.backup

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maksforge.larder.R
import com.maksforge.larder.backup.BackupState
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.ui.appViewModelExtras
import com.maksforge.larder.ui.common.DetailScaffold
import com.maksforge.larder.ui.common.EmptyState
import com.maksforge.larder.ui.common.SwitchRow

@Composable
fun BackupAlbumsScreen(
    onBack: () -> Unit,
    viewModel: PhotoBackupViewModel = viewModel(factory = PhotoBackupViewModel.Factory, extras = appViewModelExtras()),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.look()
        onPauseOrDispose { }
    }
    val noAccess = state?.status?.state == BackupState.NoAccess
    LaunchedEffect(noAccess) { if (noAccess) onBack() }

    DetailScaffold(title = stringResource(R.string.backup_albums), onBack = onBack) { modifier ->
        val albums = state?.albums
        val chosen =
            state
                ?.status
                ?.setup
                ?.albums
                .orEmpty()
        when {
            albums == null -> LinearProgressIndicator(modifier.fillMaxWidth())
            albums.isEmpty() -> EmptyState(stringResource(R.string.backup_albums_empty), modifier)
            else ->
                LazyColumn(modifier, contentPadding = PaddingValues(bottom = Spacing.section)) {
                    item("intro") {
                        Text(
                            stringResource(R.string.backup_albums_intro),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.base, vertical = Spacing.snug),
                        )
                    }
                    items(albums, key = { "album-${it.id}" }) { album ->
                        SwitchRow(
                            title = album.name,
                            subtitle = pluralStringResource(R.plurals.backup_album_count, album.count, album.count),
                            checked = album.id in chosen,
                            onChange = { viewModel.setAlbum(album.id, it) },
                        )
                    }
                }
        }
    }
}
