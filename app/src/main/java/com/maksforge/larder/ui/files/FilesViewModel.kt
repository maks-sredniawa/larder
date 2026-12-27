package com.maksforge.larder.ui.files

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maksforge.larder.AppContainer
import com.maksforge.larder.MainApplication
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.server.ServerUnreachable
import com.maksforge.larder.tip.tipAskDue
import com.maksforge.larder.transfer.Progress
import com.maksforge.larder.transfer.Transfer
import com.maksforge.larder.transfer.TransferKind
import com.maksforge.larder.transfer.isPending
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.IOException
import java.time.Instant

sealed interface Pane {
    data object Loading : Pane

    data class Listing(
        val entries: List<RemoteEntry>,
    ) : Pane

    data object Unreachable : Pane

    data object Revoked : Pane

    data object OtherKey : Pane

    data class Problem(
        val message: String,
    ) : Pane
}

/** Says where the file is by itself, because the open folder is forgotten if Android ends the app meanwhile. */
@Serializable
data class OpenedFile(
    val serverId: String,
    val folder: List<String>,
    val entry: RemoteEntry,
)

enum class FolderProblem { Taken, NotAllowed, Failed }

data class FilesUiState(
    val ready: Boolean = false,
    val servers: List<PairedServer> = emptyList(),
    val current: PairedServer? = null,
    val folder: List<String> = emptyList(),
    val pane: Pane = Pane.Loading,
    val refreshing: Boolean = false,
    val statuses: Map<String, ServerStatus> = emptyMap(),
    val uploads: List<Transfer> = emptyList(),
    val progress: Progress? = null,
    val showTipAsk: Boolean = false,
) {
    val status get() = statuses[current?.id]
}

private data class View(
    val pane: Pane = Pane.Loading,
    val refreshing: Boolean = false,
    val statuses: Map<String, ServerStatus> = emptyMap(),
    val showTipAsk: Boolean = false,
)

class FilesViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val servers = container.servers
    private val transfers = container.transfers
    private val folder = container.servers.openFolder
    private val view = MutableStateFlow(View())
    private var loading: Job? = null

    private val uploads = combine(transfers.transfers, transfers.progress) { all, progress -> all to progress }

    val state: StateFlow<FilesUiState> =
        combine(
            servers.book.servers,
            servers.book.current,
            folder,
            view,
            uploads,
        ) { all, current, path, view, (moving, progress) ->
            FilesUiState(
                ready = true,
                servers = all,
                current = current,
                folder = path,
                pane = view.pane,
                refreshing = view.refreshing,
                statuses = view.statuses,
                uploads =
                    moving.filter {
                        it.isPending &&
                            it.kind == TransferKind.Upload &&
                            it.serverId == current?.id &&
                            it.folder == path
                    },
                progress = progress,
                showTipAsk = view.showTipAsk && path.isEmpty() && view.pane is Pane.Listing,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FilesUiState())

    init {
        viewModelScope.launch {
            servers.book.current
                .distinctUntilChangedBy { it?.id }
                .collect { if (it != null) load(Pane.Loading) }
        }
        viewModelScope.launch {
            transfers.changes.collect { change ->
                if (change.folder == folder.value &&
                    change.serverId ==
                    servers.book.current
                        .first()
                        ?.id
                ) {
                    load()
                }
            }
        }
        viewModelScope.launch {
            val preferences = container.preferences
            if (tipAskDue(
                    preferences.tipAsked.first(),
                    preferences.transfersDone.first(),
                    container.installedAt,
                    Instant.now(),
                )
            ) {
                container.tipJar.refresh()
                container.tipJar.offers.collect { offers -> view.update { it.copy(showTipAsk = offers.isNotEmpty()) } }
            }
        }
    }

    fun openFolder(path: List<String>) {
        folder.value = path
        load(Pane.Loading)
    }

    fun choose(server: PairedServer) {
        viewModelScope.launch { servers.choose(server.id) }
    }

    fun refresh() {
        view.update { it.copy(refreshing = true) }
        load()
    }

    /** Coming back to the app, perhaps from switching Tailscale on. */
    fun resume() = load()

    fun upload(uris: List<Uri>) {
        val path = folder.value
        // Not the screen's scope: reading the picked files must survive leaving this tab.
        container.applicationScope.launch(Dispatchers.IO) {
            val server = servers.book.current.first() ?: return@launch
            uris.forEach(container.phoneFiles::keepAccess)
            transfers.upload(server.id, path, uris.map(Uri::toString))
        }
    }

    fun download(
        file: OpenedFile,
        chosen: Uri?,
    ) {
        chosen?.let(container.phoneFiles::keepPlace)
        container.applicationScope.launch {
            transfers.download(file.serverId, file.folder + file.entry.name, file.entry.size, chosen?.toString())
        }
    }

    fun cancelUpload(id: String) {
        viewModelScope.launch { transfers.cancel(id) }
    }

    fun makeFolder(
        name: String,
        onResult: (FolderProblem?) -> Unit,
    ) {
        viewModelScope.launch {
            val problem =
                try {
                    val server = servers.book.current.first()
                    val api = server?.let { servers.connect(it.id) }
                    if (api == null) {
                        FolderProblem.Failed
                    } else {
                        api.makeFolder(folder.value + name)
                        load()
                        null
                    }
                } catch (e: ServerRefusal) {
                    when (e.code) {
                        "exists" -> FolderProblem.Taken
                        "bad-path" -> FolderProblem.NotAllowed
                        else -> FolderProblem.Failed
                    }
                } catch (e: IOException) {
                    FolderProblem.Failed
                }
            onResult(problem)
        }
    }

    fun answerTipAsk() {
        view.update { it.copy(showTipAsk = false) }
        viewModelScope.launch { container.preferences.markTipAsked() }
    }

    private fun load(meanwhile: Pane? = null) {
        loading?.cancel()
        if (meanwhile != null) view.update { it.copy(pane = meanwhile) }
        loading =
            viewModelScope.launch {
                val server = servers.book.current.first()
                if (server != null) {
                    val pane = read(server)
                    view.update { it.copy(pane = pane) }
                }
                view.update { it.copy(refreshing = false) }
            }
    }

    private suspend fun read(server: PairedServer): Pane {
        val api = servers.connect(server.id) ?: return Pane.Revoked
        return try {
            val entries = api.list(folder.value)
            val status = api.status()
            view.update { it.copy(statuses = it.statuses + (server.id to status)) }
            servers.book.markReached(server.id, System.currentTimeMillis())
            Pane.Listing(entries)
        } catch (e: ServerRefusal) {
            when (e.code) {
                "not-paired" -> Pane.Revoked
                "not-found" if folder.value.isNotEmpty() -> {
                    folder.value = folder.value.dropLast(1)
                    read(server)
                }
                else -> Pane.Problem(e.message.orEmpty())
            }
        } catch (e: ServerUnreachable) {
            if (e.otherKey) Pane.OtherKey else Pane.Unreachable
        } catch (e: IOException) {
            Pane.Unreachable
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer { FilesViewModel((this[APPLICATION_KEY] as MainApplication).container) }
            }
    }
}
