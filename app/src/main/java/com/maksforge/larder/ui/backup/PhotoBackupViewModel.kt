package com.maksforge.larder.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maksforge.larder.AppContainer
import com.maksforge.larder.MainApplication
import com.maksforge.larder.backup.Album
import com.maksforge.larder.backup.BackupStatus
import com.maksforge.larder.backup.LibraryAccess
import com.maksforge.larder.backup.OlderPhotos
import com.maksforge.larder.backup.PhotoBackup
import com.maksforge.larder.demo.isDemo
import com.maksforge.larder.server.PairedServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PhotoBackupUiState(
    val status: BackupStatus,
    val servers: List<PairedServer>,
    /** Null when none is paired. */
    val server: PairedServer?,
    val folder: String,
    /** Null until they are read. */
    val albums: List<Album>?,
) {
    val on get() = status.setup.on
    val onlyNew get() = status.setup.since != null
    val chosenAlbums get() = albums?.filter { it.id in status.setup.albums.orEmpty() }
}

class PhotoBackupViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val backup = container.backup
    private val library = container.photoLibrary
    private val picked = MutableStateFlow<String?>(null)
    private val albums = MutableStateFlow<List<Album>?>(null)
    private val _asking = MutableStateFlow<OlderPhotos?>(null)

    /** Set while the user is asked whether to back these up too. */
    val asking: StateFlow<OlderPhotos?> = _asking.asStateFlow()

    val state: StateFlow<PhotoBackupUiState?> =
        combine(
            backup.status,
            container.servers.book.servers,
            container.servers.book.current,
            picked,
            albums,
        ) { status, servers, current, picked, albums ->
            if (status == null) return@combine null
            val wanted = if (status.setup.on) status.setup.serverId else picked ?: status.setup.serverId
            val server = servers.firstOrNull { it.id == wanted } ?: current
            val folder = server?.let { PhotoBackup.folderOn(it, status.setup) }.orEmpty()
            PhotoBackupUiState(status, servers, server, folder.joinToString("/"), albums)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch {
            val server =
                container.servers.book.current
                    .first()
            if (server?.isDemo == false) container.preferences.markBackupAskAnswered()
        }
        viewModelScope.launch {
            library.changes().collect {
                backup.look()
                readAlbums()
                delay(LOOK_AT_MOST_EVERY_MS)
            }
        }
    }

    /** Coming back, perhaps from Android's settings. */
    fun look() {
        viewModelScope.launch {
            backup.look()
            readAlbums()
        }
    }

    private suspend fun readAlbums() =
        withContext(Dispatchers.IO) {
            albums.value = if (library.access() == LibraryAccess.None) emptyList() else library.albums()
        }

    /** False when nothing is there to ask about. */
    suspend fun asks(): Boolean {
        _asking.value = state.value?.server?.let { backup.olderFor(it) }
        return _asking.value != null
    }

    fun stopAsking() {
        _asking.value = null
    }

    fun turnOn(onlyNew: Boolean) {
        val server = state.value?.server ?: return
        stopAsking()
        outlivingTheScreen {
            backup.turnOn(server, onlyNew && !server.isDemo)
            picked.value = null
        }
    }

    fun turnOff() = outlivingTheScreen { backup.turnOff() }

    fun chooseServer(server: PairedServer) {
        if (state.value?.on == true) outlivingTheScreen { backup.turnOn(server) } else picked.value = server.id
    }

    fun setOlder(included: Boolean) = outlivingTheScreen { backup.setOlder(included) }

    fun setFolder(folder: List<String>) {
        val server = state.value?.server ?: return
        outlivingTheScreen { backup.setFolder(server, folder) }
    }

    fun setMobileData(allowed: Boolean) = outlivingTheScreen { backup.setMobileData(allowed) }

    fun tryNow() = outlivingTheScreen { backup.tryNow() }

    private fun outlivingTheScreen(action: suspend () -> Unit) {
        container.applicationScope.launch { action() }
    }

    companion object {
        private const val LOOK_AT_MOST_EVERY_MS = 2_000L

        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer { PhotoBackupViewModel((this[APPLICATION_KEY] as MainApplication).container) }
            }
    }
}
