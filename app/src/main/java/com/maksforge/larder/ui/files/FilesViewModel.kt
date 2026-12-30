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
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.tip.tipAskDue
import com.maksforge.larder.transfer.Progress
import com.maksforge.larder.transfer.Transfer
import com.maksforge.larder.transfer.TransferKind
import com.maksforge.larder.transfer.isPending
import com.maksforge.larder.ui.common.FolderProblem
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.makeFolder
import com.maksforge.larder.ui.common.read
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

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
    val showBackupAsk: Boolean = false,
) {
    val status get() = statuses[current?.id]
}

private data class View(
    val pane: Pane = Pane.Loading,
    val refreshing: Boolean = false,
    val statuses: Map<String, ServerStatus> = emptyMap(),
    val showTipAsk: Boolean = false,
    val showBackupAsk: Boolean = false,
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
            val asks = path.isEmpty() && view.pane is Pane.Listing && current?.isDemo != true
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
                showTipAsk = view.showTipAsk && !view.showBackupAsk && asks,
                showBackupAsk = view.showBackupAsk && asks,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FilesUiState())

    init {
        viewModelScope.launch {
            container.preferences.backupAskAnswered.collect { answered ->
                view.update { it.copy(showBackupAsk = !answered) }
            }
        }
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

    fun startDemo(onNoRoom: () -> Unit) {
        val starting = container.applicationScope.async { container.startDemo() }
        viewModelScope.launch { if (!starting.await()) onNoRoom() }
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

    fun cancelUpload(id: String) {
        viewModelScope.launch { transfers.cancel(id) }
    }

    fun makeFolder(
        name: String,
        onResult: (FolderProblem?) -> Unit,
    ) {
        viewModelScope.launch {
            val server = servers.book.current.first()
            val problem = servers.makeFolder(server?.id.orEmpty(), folder.value + name)
            if (problem == null) load()
            onResult(problem)
        }
    }

    fun answerBackupAsk() {
        viewModelScope.launch { container.preferences.markBackupAskAnswered() }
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
        val asked = folder.value
        val reading = servers.read(server.id, asked)
        if (folder.value == asked) folder.value = reading.folder
        if (reading.status != null) {
            view.update { it.copy(statuses = it.statuses + (server.id to reading.status)) }
            transfers.serverReached(server.id)
        }
        return reading.pane
    }

    companion object {
        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer { FilesViewModel((this[APPLICATION_KEY] as MainApplication).container) }
            }
    }
}
