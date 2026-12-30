package com.maksforge.larder.ui.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.getSystemService
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.theme.Spacing
import com.maksforge.larder.transfer.CreateFile
import com.maksforge.larder.work.rememberNotificationPermissionAsk
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Says where the file is by itself, because the open folder is forgotten if Android ends the app meanwhile. */
@Serializable
data class OpenedFile(
    val serverId: String,
    val folder: List<String>,
    val entry: RemoteEntry,
) {
    val path get() = folder + entry.name
}

val openedFileSaver =
    Saver<OpenedFile?, String>(
        save = { file -> file?.let { Json.encodeToString(it) } },
        restore = { Json.decodeFromString<OpenedFile>(it) },
    )

/** Starts a download. Before Android 10 it first asks where the file should go. */
@Composable
fun rememberDownload(onStarted: () -> Unit): (OpenedFile) -> Unit {
    val container = (LocalContext.current.applicationContext as MainApplication).container
    // Refusing costs only the progress notification, so nothing waits on the answer.
    val askNotifications = rememberNotificationPermissionAsk { }
    var placing by rememberSaveable(stateSaver = openedFileSaver) { mutableStateOf<OpenedFile?>(null) }

    fun start(
        file: OpenedFile,
        chosen: Uri?,
    ) {
        chosen?.let(container.phoneFiles::keepPlace)
        container.applicationScope.launch {
            container.transfers.download(file.serverId, file.path, file.entry.size, chosen?.toString())
        }
        onStarted()
    }

    val place =
        rememberLauncherForActivityResult(CreateFile()) { uri ->
            val file = placing
            placing = null
            if (uri != null && file != null) start(file, uri)
        }
    return { file ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            start(file, null)
            askNotifications()
        } else {
            placing = file
            place.launch(file.entry.name)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileSheet(
    file: OpenedFile,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) = ModalBottomSheet(onDismissRequest = onDismiss) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(bottom = Spacing.section)) {
        EntryRow(
            name = file.entry.name,
            detail = context.factsText(file.entry),
            tile = { Tile(fileIcon(file.entry.name), colors.surfaceContainerHigh, colors.onSurfaceVariant) },
        )
        DownloadOffer(file, onDownload, Modifier.padding(horizontal = Spacing.base))
    }
}

/** The one way to download a file, with where it goes and what it may cost. */
@Composable
fun DownloadOffer(
    file: OpenedFile,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
) = Column(modifier.fillMaxWidth(), horizontalAlignment = alignment) {
    val asksWhere = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
    Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.file_download)) }
    Text(
        stringResource(if (asksWhere) R.string.file_to_chosen else R.string.file_to_downloads),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = Spacing.tight),
    )
    if (LocalContext.current.costsMobileData(file.entry.size, file.serverId)) {
        Text(
            stringResource(R.string.file_metered),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

fun Context.factsText(file: RemoteEntry) = "${sizeText(file.size)} · ${dateText(file.modified)}"

private const val LARGE_FILE = 50_000_000L

fun Context.costsMobileData(
    size: Long,
    serverId: String,
) = size > LARGE_FILE && onMobileData(serverId)

/** False for the demo, which uses no network. */
fun Context.onMobileData(serverId: String) =
    serverId != DEMO_ID && getSystemService<ConnectivityManager>()?.isActiveNetworkMetered == true

@Composable
fun EntryRow(
    name: String,
    detail: String?,
    tile: @Composable () -> Unit,
    detailColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    progress: Int? = null,
    onClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.base),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.combinedClickable(
                            role = Role.Button,
                            onLongClickLabel = onMore?.let { stringResource(R.string.file_more) },
                            onLongClick = onMore,
                            onClick = onClick,
                        )
                    } else {
                        Modifier
                    },
                ).padding(horizontal = Spacing.base, vertical = Spacing.snug),
    ) {
        tile()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.hair)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = detailColor)
            if (progress != null) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
        }
        trailing()
    }
}
