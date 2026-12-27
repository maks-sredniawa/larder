package com.maksforge.larder.ui.viewer

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.maksforge.larder.MainApplication
import com.maksforge.larder.media.MediaKind
import com.maksforge.larder.media.Trouble
import com.maksforge.larder.media.decodePhoto
import com.maksforge.larder.media.mediaKind
import com.maksforge.larder.media.troubleOf
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.server.Servers
import com.maksforge.larder.ui.common.OpenedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface Photo {
    data class Loading(
        val done: Long = 0,
        val total: Long = 0,
    ) : Photo

    data class Shown(
        val image: ImageBitmap,
    ) : Photo

    data class Failed(
        val trouble: Trouble,
    ) : Photo
}

data class PhotosUiState(
    val server: PairedServer? = null,
    val entries: List<RemoteEntry>,
    /** By name. A photo that is not here is neither on screen nor next to it. */
    val photos: Map<String, Photo> = emptyMap(),
)

class PhotosViewModel(
    context: Context,
    private val servers: Servers,
    private val file: OpenedFile,
) : ViewModel() {
    private val fetched = File(context.cacheDir, "viewed")
    private val entries = MutableStateFlow(listOf(file.entry))
    private val photos = MutableStateFlow(emptyMap<String, Photo>())
    private val jobs = mutableMapOf<String, Job>()

    val state: StateFlow<PhotosUiState> =
        combine(servers.book.servers, entries, photos) { all, entries, photos ->
            PhotosUiState(all.firstOrNull { it.id == file.serverId }, entries, photos)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, PhotosUiState(entries = entries.value))

    init {
        findNeighbours()
    }

    private fun findNeighbours() {
        viewModelScope.launch {
            val listed =
                try {
                    servers.connect(file.serverId)?.list(file.folder)
                } catch (e: IOException) {
                    // The photo itself then says what is wrong, or opens without its neighbours.
                    null
                }
            val found = listed?.filter { !it.folder && mediaKind(it.name) == MediaKind.Photo }.orEmpty()
            if (found.any { it.name == file.entry.name }) entries.value = found
        }
    }

    /** [next] is fetched as well, once [current] is here. Every other photo is let go: each may take 60 MB. */
    fun look(
        current: RemoteEntry,
        next: RemoteEntry?,
    ) {
        val wanted = setOfNotNull(current.name, next?.name)
        (jobs.keys - wanted).forEach { jobs.remove(it)?.cancel() }
        photos.update { all -> all.filterKeys { it in wanted } }
        val first = jobs.getOrPut(current.name) { viewModelScope.launch { load(current) } }
        if (next != null) {
            jobs.getOrPut(next.name) {
                viewModelScope.launch {
                    first.join()
                    load(next)
                }
            }
        }
    }

    fun retry(entry: RemoteEntry) {
        jobs.remove(entry.name)?.cancel()
        jobs[entry.name] = viewModelScope.launch { load(entry) }
        if (entries.value.size == 1) findNeighbours()
    }

    private suspend fun load(entry: RemoteEntry) {
        show(entry, Photo.Loading(0, entry.size))
        val photo =
            try {
                val api = servers.connect(file.serverId)
                if (api == null) {
                    Photo.Failed(Trouble.Unpaired)
                } else {
                    val image =
                        withContext(Dispatchers.IO) {
                            fetched.mkdirs()
                            val copy = File.createTempFile("photo", null, fetched)
                            try {
                                copy.outputStream().use { out ->
                                    api.download(file.folder + entry.name, out) { done, total ->
                                        show(entry, Photo.Loading(done, total))
                                    }
                                }
                                decodePhoto(copy)
                            } finally {
                                copy.delete()
                            }
                        }
                    if (image == null) Photo.Failed(Trouble.Unsupported) else Photo.Shown(image.asImageBitmap())
                }
            } catch (e: IOException) {
                Photo.Failed(troubleOf(e))
            }
        show(entry, photo)
    }

    private fun show(
        entry: RemoteEntry,
        photo: Photo,
    ) = photos.update { it + (entry.name to photo) }

    companion object {
        fun factory(file: OpenedFile): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as MainApplication
                    PhotosViewModel(app, app.container.servers, file)
                }
            }
    }
}
