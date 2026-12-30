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
import com.maksforge.larder.backup.LibraryAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BackupAlbumsUiState(
    /** Null until they are read. */
    val albums: List<Album>? = null,
    val chosen: Set<String> = emptySet(),
    val onlyNew: Boolean = false,
    val noAccess: Boolean = false,
)

private data class Library(
    val albums: List<Album>? = null,
    val noAccess: Boolean = false,
)

class BackupAlbumsViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val library = MutableStateFlow(Library())

    val state: StateFlow<BackupAlbumsUiState> =
        combine(container.backup.book.setup, library) { setup, library ->
            BackupAlbumsUiState(library.albums, setup.albums.orEmpty(), setup.since != null, library.noAccess)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BackupAlbumsUiState())

    fun look() {
        viewModelScope.launch(Dispatchers.IO) {
            val noAccess = container.photoLibrary.access() == LibraryAccess.None
            library.value = if (noAccess) Library(noAccess = true) else Library(container.photoLibrary.albums())
        }
    }

    fun setAlbum(
        id: String,
        on: Boolean,
    ) {
        container.applicationScope.launch { container.backup.setAlbum(id, on) }
    }

    companion object {
        val Factory: ViewModelProvider.Factory =
            viewModelFactory {
                initializer { BackupAlbumsViewModel((this[APPLICATION_KEY] as MainApplication).container) }
            }
    }
}
