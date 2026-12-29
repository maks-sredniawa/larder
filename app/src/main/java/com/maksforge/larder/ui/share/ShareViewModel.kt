package com.maksforge.larder.ui.share

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maksforge.larder.MainApplication
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.transfer.PickedFile
import com.maksforge.larder.transfer.isPhoneFull
import com.maksforge.larder.ui.common.FolderProblem
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.makeFolder
import com.maksforge.larder.ui.common.read
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ShareView { Summary, Folders, Servers }

data class Place(
    val server: PairedServer,
    val folder: List<String>,
    val pane: Pane = Pane.Loading,
)

data class Copying(
    val done: Long,
    /** Null when an app did not say how large its file is. */
    val total: Long?,
)

sealed interface Outcome {
    data class Started(
        val uploads: Int,
        val waiting: Boolean,
        val leftOut: List<String>,
    ) : Outcome {
        val complete get() = leftOut.isEmpty()
    }

    data object NothingShared : Outcome

    data object Unreadable : Outcome

    data class NoRoom(
        val missing: Long,
    ) : Outcome

    data object PhoneFilled : Outcome
}

data class ShareUiState(
    val ready: Boolean = false,
    val files: List<PickedFile> = emptyList(),
    val servers: List<PairedServer> = emptyList(),
    val statuses: Map<String, ServerStatus> = emptyMap(),
    /** Null without a paired server. */
    val target: Place? = null,
    /** The folder used last time is gone, and [target] is its nearest parent. */
    val folderGone: Boolean = false,
    val view: ShareView = ShareView.Summary,
    val chooserPlace: Place? = null,
    val copying: Copying? = null,
    val outcome: Outcome? = null,
) {
    val total: Long? get() = totalSize(files.map { it.size })
}

class ShareViewModel(
    app: MainApplication,
    intent: Intent,
) : ViewModel() {
    private val servers = app.container.servers
    private val transfers = app.container.transfers
    private val copies = app.container.sharedCopies
    private var items = emptyList<SharedItem>()
    private var checking: Job? = null
    private var browsing: Job? = null

    private val _state = MutableStateFlow(ShareUiState())
    val state: StateFlow<ShareUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            items = withContext(Dispatchers.IO) { sharedItems(app, app.container.phoneFiles, intent) }
            val target = servers.book.shareTarget.first()
            _state.update {
                it.copy(
                    ready = true,
                    files = items.map(SharedItem::file),
                    target = target?.let { server -> Place(server, server.lastShareFolder) },
                    outcome = if (items.isEmpty()) Outcome.NothingShared else null,
                )
            }
            launch { servers.book.servers.collect { all -> _state.update { it.copy(servers = all) } } }
            check()
        }
    }

    fun check() {
        val target = _state.value.target ?: return
        checking?.cancel()
        _state.update { it.copy(target = target.copy(pane = Pane.Loading)) }
        checking =
            viewModelScope.launch {
                val reading = servers.read(target.server.id, target.folder)
                _state.update {
                    it.copy(
                        target = target.copy(folder = reading.folder, pane = reading.pane),
                        folderGone = it.folderGone || reading.folder != target.folder,
                    )
                }
                note(target.server.id, reading.status)
            }
    }

    fun chooseFolder() {
        val target = _state.value.target ?: return
        browse(target.server, target.folder)
    }

    fun browse(
        server: PairedServer,
        folder: List<String>,
    ) {
        browsing?.cancel()
        _state.update { it.copy(view = ShareView.Folders, chooserPlace = Place(server, folder)) }
        browsing =
            viewModelScope.launch {
                val reading = servers.read(server.id, folder)
                _state.update { it.copy(chooserPlace = Place(server, reading.folder, reading.pane)) }
                note(server.id, reading.status)
            }
    }

    private suspend fun note(
        serverId: String,
        status: ServerStatus?,
    ) {
        if (status == null) return
        _state.update { it.copy(statuses = it.statuses + (serverId to status)) }
        transfers.serverReached(serverId)
    }

    fun show(view: ShareView) = _state.update { it.copy(view = view) }

    /** False at the first view, where Back leaves. */
    fun back(): Boolean {
        val state = _state.value
        val place = state.chooserPlace
        when {
            state.view == ShareView.Servers -> show(ShareView.Folders)
            state.view == ShareView.Folders && place != null && place.folder.isNotEmpty() ->
                browse(place.server, place.folder.dropLast(1))
            state.view == ShareView.Folders -> show(ShareView.Summary)
            else -> return false
        }
        return true
    }

    fun makeFolder(
        name: String,
        onResult: (FolderProblem?) -> Unit,
    ) {
        val place = _state.value.chooserPlace ?: return
        viewModelScope.launch {
            val problem = servers.makeFolder(place.server.id, place.folder + name)
            if (problem == null) browse(place.server, place.folder + name)
            onResult(problem)
        }
    }

    fun uploadHere() {
        val place = _state.value.chooserPlace?.takeIf { it.pane is Pane.Listing } ?: return
        checking?.cancel()
        _state.update { it.copy(target = place, folderGone = false, view = ShareView.Summary) }
        upload(place.folder)
    }

    fun upload(shownFolder: List<String>) {
        if (_state.value.target == null) return
        if (_state.value.copying != null || _state.value.outcome != null) return
        val total = _state.value.total
        val missing = missingRoom(total ?: 0, copies.freeSpace)
        if (missing > 0) {
            _state.update { it.copy(outcome = Outcome.NoRoom(roundedUp(missing))) }
            return
        }
        _state.update { it.copy(copying = Copying(0, total)) }
        viewModelScope.launch {
            val outcome = _state.uploadTarget(shownFolder)?.let { copyAndQueue(it) }
            val closing = outcome is Outcome.Started && outcome.complete
            _state.update { it.copy(copying = it.copying.takeIf { closing }, outcome = outcome) }
        }
    }

    /** Nothing is queued before every file is copied, so leaving before that uploads nothing. */
    private suspend fun copyAndQueue(target: Place): Outcome {
        val kept = mutableListOf<Pair<PickedFile, String>>()
        val leftOut = mutableListOf<String>()
        var queued = false
        try {
            for (item in items) {
                var size = 0L
                try {
                    val copy =
                        copies.keep(item.open) { bytes ->
                            size += bytes
                            _state.update { it.copy(copying = it.copying?.run { copy(done = done + bytes) }) }
                        }
                    kept += item.file.copy(size = size) to copy
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e.isPhoneFull()) return Outcome.PhoneFilled
                    leftOut += item.file.name
                }
            }
            if (kept.isEmpty()) return Outcome.Unreadable
            withContext(NonCancellable) {
                queued = true
                servers.book.rememberShare(target.server.id, target.folder)
                transfers.uploadCopies(target.server.id, target.folder, kept)
            }
            return Outcome.Started(kept.size, target.pane == Pane.Unreachable, leftOut)
        } finally {
            if (!queued) kept.forEach { (_, copy) -> copies.discard(copy) }
        }
    }

    companion object {
        fun factory(intent: Intent): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ShareViewModel(this[APPLICATION_KEY] as MainApplication, intent) }
            }
    }
}

internal val Pane.refusesUploads get() = this == Pane.Revoked || this == Pane.OtherKey

/** Waits for the server's answer, and is null when that changed what the sheet shows, so the user has to look before uploading. */
internal suspend fun Flow<ShareUiState>.uploadTarget(shownFolder: List<String>): Place? =
    first { it.target?.pane != Pane.Loading }
        .target
        ?.takeIf { it.folder == shownFolder && !it.pane.refusesUploads }

private const val SPARE_ROOM = 200_000_000L

/** Leaves the phone some room to work with, because a full one misbehaves in every app. */
internal fun missingRoom(
    filesSize: Long,
    free: Long,
) = (filesSize + SPARE_ROOM - free).coerceAtLeast(0)

/** Sizes are shown with two digits, and freeing the amount shown has to be enough. */
internal fun roundedUp(size: Long): Long {
    var step = 1L
    while (size / step >= 100) step *= 10
    return (size + step - 1) / step * step
}

internal fun totalSize(sizes: List<Long>): Long? = if (sizes.any { it < 0 }) null else sizes.sum()
