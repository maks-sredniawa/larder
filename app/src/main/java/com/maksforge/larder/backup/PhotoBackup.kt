package com.maksforge.larder.backup

import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.demo.fitInDemo
import com.maksforge.larder.server.OpenServer
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerUnreachable
import com.maksforge.larder.transfer.PhoneFileException
import com.maksforge.larder.transfer.PhoneInput
import com.maksforge.larder.transfer.TransferRunner
import com.maksforge.larder.transfer.onPhone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** [current] is null between two photos, and [giveWay] says that the user's own transfers go first. */
data class BackupProgress(
    val current: Photo? = null,
    val done: Long = 0,
    val giveWay: Boolean = false,
)

/** What a server does not have yet of the photos already on this phone. */
data class OlderPhotos(
    val count: Int,
    val bytes: Long,
)

/** Uploads what the chosen albums hold and the server does not have yet, one photo at a time. */
class PhotoBackup(
    val book: BackupBook,
    private val library: PhotoLibrary,
    private val backedUp: suspend (serverId: String) -> BackedUp?,
    private val connect: suspend (serverId: String) -> OpenServer?,
    private val transfersRunning: () -> Boolean,
    private val abandon: (serverId: String, uploadId: String) -> Unit,
    private val network: Flow<NetworkKind>,
    private val schedule: suspend () -> Unit,
    private val unschedule: () -> Unit,
    private val nudge: suspend () -> Unit,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _progress = MutableStateFlow<BackupProgress?>(null)

    /** Null while no pass runs. */
    val progress: StateFlow<BackupProgress?> = _progress.asStateFlow()

    private val seen = MutableStateFlow<Seen?>(null)

    /** Null until the first [look] at the library. */
    val status: Flow<BackupStatus?> =
        combine(book.setup, _progress, seen, network) { setup, progress, seen, network ->
            seen?.let {
                val needed = if (setup.serverId == DEMO_ID) NetworkKind.Unmetered else network
                BackupStatus(backupState(setup, progress, it, needed), setup, it.total, it.left, progress)
            }
        }.distinctUntilChanged()

    private val running = Mutex()
    val isRunning get() = running.isLocked

    /** Null when there is nothing to ask about before it is switched on. */
    suspend fun olderFor(server: PairedServer): OlderPhotos? =
        withContext(Dispatchers.IO) {
            val setup = book.now()
            if (setup.since != null || server.id == DEMO_ID) return@withContext null
            val had = backedUp(server.id)
            val missing =
                try {
                    library.photos(setup.albums ?: library.cameraAlbums()).filter { had == null || it !in had }
                } catch (e: SecurityException) {
                    emptyList()
                }
            if (missing.isEmpty()) null else OlderPhotos(missing.size, missing.sumOf { it.size })
        }

    /** Switches it on, or moves it to another server. */
    suspend fun turnOn(
        server: PairedServer,
        onlyNew: Boolean = false,
    ) {
        val before = book.now()
        val albums = before.albums ?: withContext(Dispatchers.IO) { library.cameraAlbums() }
        val elsewhere = before.serverId != server.id
        book.update {
            it.copy(
                on = true,
                serverId = server.id,
                folder = folderOn(server, it),
                albums = albums,
                since = it.since ?: if (onlyNew) now() else null,
                begun = it.begun.takeUnless { elsewhere },
                trouble = null,
                leftOut = 0,
                completedAt = if (elsewhere) 0 else it.completedAt,
            )
        }
        if (elsewhere) before.begun?.let { abandon(before.serverId, it) }
        look()
        schedule()
    }

    suspend fun turnOff() {
        val before = book.now()
        book.update { it.copy(on = false, begun = null, trouble = null, told = null, leftOut = 0) }
        unschedule()
        before.begun?.let { abandon(before.serverId, it) }
    }

    suspend fun setAlbum(
        id: String,
        on: Boolean,
    ) {
        book.update { it.copy(albums = if (on) it.albums.orEmpty() + id else it.albums.orEmpty() - id) }
        look()
        nudge()
    }

    suspend fun setOlder(included: Boolean) {
        val before = book.now()
        if (included == (before.since == null)) return
        book.update { if (included) it.copy(since = null) else it.copy(since = now(), begun = null) }
        look()
        schedule()
        if (!included) before.begun?.let { abandon(before.serverId, it) }
    }

    /**
     * For what is uploaded from now on. The rest stays where it is on the computer, and a photo on its way still arrives
     * in the old folder.
     */
    suspend fun setFolder(
        server: PairedServer,
        folder: List<String>,
    ) {
        book.update {
            val elsewhere = it.serverId != server.id
            it.copy(serverId = server.id, folder = folder, completedAt = if (elsewhere) 0 else it.completedAt)
        }
        look()
        nudge()
    }

    suspend fun setMobileData(allowed: Boolean) {
        book.update { it.copy(onMobileData = allowed) }
        schedule()
    }

    suspend fun tryNow() = schedule()

    /** For while the app is open, as with transfers: a server that is back need not wait for the next try. */
    suspend fun askWaitedFor() {
        val setup = book.now()
        if (!setup.on || setup.trouble != BackupTrouble.LostServer || isRunning) return
        if (!setup.onMobileData && network.first() != NetworkKind.Unmetered) return
        try {
            connect(setup.serverId)?.status() ?: return
        } catch (e: ServerRefusal) {
            // It answered, and the next pass finds out what is wrong.
        } catch (e: IOException) {
            return
        }
        nudge()
    }

    /** Before the server itself is removed, whose entry leads to its list. */
    suspend fun forgetServer(serverId: String) {
        if (book.now().serverId != serverId) return forgetList(serverId)
        if (book.now().on) turnOff()
        // The pass that was just cancelled may still write to the list once.
        running.withLock { forgetList(serverId) }
        book.update { it.copy(serverId = "", folder = emptyList(), since = null, completedAt = 0) }
    }

    private suspend fun forgetList(serverId: String) {
        withContext(Dispatchers.IO) { backedUp(serverId)?.forget() }
    }

    /** Pairing again gave the server a new id. */
    suspend fun moveToServer(
        old: List<String>,
        new: String,
    ) {
        if (book.now().serverId !in old) return
        book.update { it.copy(serverId = new, begun = null, trouble = null, told = null) }
        nudge()
    }

    /** Counts again what is there, and what Android lets the app see. */
    suspend fun look() =
        withContext(Dispatchers.IO) {
            val setup = book.now()
            val had = backedUp(setup.serverId)
            seen.value =
                try {
                    val access = library.access()
                    val visible = access != LibraryAccess.None
                    val photos = if (visible) photos(setup, had) else emptyList()
                    Seen(access, photos.size, photos.count { had == null || it !in had })
                } catch (e: SecurityException) {
                    Seen(LibraryAccess.None, 0, 0)
                }
        }

    private fun photos(
        setup: BackupSetup,
        had: BackedUp?,
    ): List<Photo> {
        val since = setup.since?.let(TimeUnit.MILLISECONDS::toSeconds) ?: 0
        val all = library.photos(setup.albums.orEmpty()).filter { maxOf(it.added, it.modified) >= since }
        return if (setup.serverId == DEMO_ID && had != null) fitInDemo(all, had::contains, had.bytes()) else all
    }

    /** Null when all is done, or nothing is to do. Waits for a pass that is just being cancelled. */
    suspend fun run(): BackupTrouble? =
        running.withLock {
            try {
                withContext(Dispatchers.IO) { pass() }.also { look() }
            } finally {
                _progress.value = null
            }
        }

    private suspend fun pass(): BackupTrouble? {
        val started = book.now()
        if (!started.on || started.albums.isNullOrEmpty()) return null
        val skipped = mutableSetOf<String>()
        val trouble =
            try {
                if (library.access() == LibraryAccess.None) {
                    BackupTrouble.NoAccess
                } else {
                    uploadAll(started, skipped)
                }
            } catch (e: ServerRefusal) {
                when (e.code) {
                    "not-paired" -> BackupTrouble.Revoked
                    "disk-full" -> BackupTrouble.ServerFull
                    else -> BackupTrouble.Refused
                }
            } catch (e: SecurityException) {
                BackupTrouble.NoAccess
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                val otherKey = e is ServerUnreachable && e.otherKey
                if (otherKey) BackupTrouble.OtherKey else BackupTrouble.LostServer
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackupTrouble.Refused
            }
        book.update {
            when {
                !it.on || it.serverId != started.serverId -> it
                trouble != null -> it.copy(trouble = trouble, leftOut = skipped.size)
                else -> it.copy(trouble = null, leftOut = skipped.size, completedAt = now())
            }
        }
        return trouble
    }

    private suspend fun uploadAll(
        started: BackupSetup,
        skipped: MutableSet<String>,
    ): BackupTrouble? {
        val had = backedUp(started.serverId) ?: return BackupTrouble.Revoked
        val api = connect(started.serverId) ?: return BackupTrouble.Revoked
        val folders = Folders(api)
        var refusedInARow = 0
        var refused = 0
        while (true) {
            val setup = book.now()
            if (!setup.on || setup.serverId != started.serverId) return null
            val photos = photos(setup, had)
            val left = photos.filter { it !in had && it.key !in skipped }
            if (left.isEmpty()) return BackupTrouble.Refused.takeIf { refused > 0 && photos.none { it in had } }
            // What was cut off goes first: the server keeps its part for only so long.
            val next = left.sortedByDescending { uploadId(it) == setup.begun }.take(LOOK_AGAIN_AFTER)
            for ((index, photo) in next.withIndex()) {
                val state = BackupProgress()
                seen.update { it?.copy(total = photos.size, left = left.size - index + skipped.size) }
                waitForTransfers(state)
                if (book.now().chosen() != setup.chosen()) break
                _progress.value = state.copy(current = photo)
                try {
                    upload(api, folders, setup.folder, photo)
                    had.add(photo)
                    refusedInARow = 0
                } catch (e: PhoneFileException) {
                    skipped += photo.key
                } catch (e: ServerRefusal) {
                    if (e.code in ENDS_A_PASS || ++refusedInARow >= REFUSALS_IN_A_ROW) throw e
                    refused++
                    skipped += photo.key
                }
            }
        }
    }

    private suspend fun waitForTransfers(state: BackupProgress) {
        while (transfersRunning()) {
            _progress.value = state.copy(giveWay = true)
            delay(GIVE_WAY_MS)
        }
    }

    private suspend fun upload(
        api: OpenServer,
        folders: Folders,
        top: List<String>,
        photo: Photo,
    ) {
        val month = Instant.ofEpochMilli(photo.taken).atZone(zone())
        val folder = top + "%04d".format(Locale.ROOT, month.year) + "%02d".format(Locale.ROOT, month.monthValue)
        var tries = 0
        while (true) {
            val name = freeName(folders.entries(folder), photo)
            if (book.now().trouble !in listOf(null, BackupTrouble.ServerFull)) book.update { it.copy(trouble = null) }
            if (name == null) return
            onPhone { library.open(photo.uri).close() }
            val id = uploadId(photo)
            val setup = book.now()
            val begun = setup.begun == id
            if (begun && setup.begunIn != folder && arrivedIn(api, setup.begunIn, photo)) {
                book.update { it.copy(begun = null) }
                return
            }
            book.update { it.copy(begun = id, begunIn = folder) }
            try {
                val saved =
                    api.upload(
                        id,
                        folder + name,
                        photo.size,
                        photo.taken,
                        begun,
                        { onPhone { PhoneInput(library.open(photo.uri), photo.size) } },
                    ) { done -> _progress.value = _progress.value?.copy(done = done) }
                folders.added(folder, saved)
                book.update { it.copy(begun = null, trouble = null) }
                return
            } catch (e: ServerRefusal) {
                // Somebody else changed the folder since it was read.
                if (e.code !in FOLDER_CHANGED || ++tries >= FOLDER_TRIES) throw e
                folders.forget()
            }
        }
    }

    /** The server may have stored it without the phone hearing so, before the user named another folder. */
    private suspend fun arrivedIn(
        api: OpenServer,
        folder: List<String>,
        photo: Photo,
    ): Boolean {
        val entries =
            try {
                api.list(folder)
            } catch (e: ServerRefusal) {
                if (e.code != "not-found") throw e
                return false
            }
        return freeName(entries.associateBy { it.name.lowercase() }, photo) == null
    }

    /** What each folder on the server holds, read once in a pass. */
    private class Folders(
        private val api: OpenServer,
    ) {
        private val known = mutableMapOf<List<String>, MutableMap<String, RemoteEntry>>()

        suspend fun entries(folder: List<String>): Map<String, RemoteEntry> =
            known.getOrPut(folder) {
                listOrMake(folder).associateByTo(mutableMapOf()) { it.name.lowercase() }
            }

        fun added(
            folder: List<String>,
            entry: RemoteEntry,
        ) {
            known[folder]?.put(entry.name.lowercase(), entry)
        }

        fun forget() = known.clear()

        private suspend fun listOrMake(folder: List<String>): List<RemoteEntry> {
            try {
                return api.list(folder)
            } catch (e: ServerRefusal) {
                if (e.code != "not-found") throw e
            }
            for (depth in 1..folder.size) {
                try {
                    api.makeFolder(folder.take(depth))
                } catch (e: ServerRefusal) {
                    if (e.code != "exists") throw e
                }
            }
            return api.list(folder)
        }
    }

    companion object {
        private const val TOP = "Photos"

        /** The server keeps its own files under names like this. */
        const val RESERVED = ".larder-"

        fun folderOn(
            server: PairedServer,
            setup: BackupSetup,
        ): List<String> = setup.folder.ifEmpty { listOf(TOP, safeName(server.phoneName)) }

        private const val LOOK_AGAIN_AFTER = 50
        private const val REFUSALS_IN_A_ROW = 5
        private const val FOLDER_TRIES = 3
        private const val GIVE_WAY_MS = 1_000L

        /** Drives formatted for Windows round a file's time to two seconds. */
        private const val SAME_TIME_MS = 2_000L

        private val ENDS_A_PASS = setOf("not-paired", "disk-full")
        private val FOLDER_CHANGED = setOf("exists", "not-found")

        private fun BackupSetup.chosen() = listOf(on, serverId, albums, since, folder)

        /** Null when some computer could not store it under this name. */
        fun folderNamed(path: String): List<String>? =
            path
                .trim()
                .trim('/')
                .split('/')
                .map { it.trim() }
                .takeIf { parts -> parts.all { it == safeName(it) && !it.startsWith(RESERVED, ignoreCase = true) } }

        internal fun uploadId(photo: Photo) = UUID.nameUUIDFromBytes("backup ${photo.key}".toByteArray()).toString()

        /** The first name nobody has, or null when the photo itself is already there. */
        internal fun freeName(
            entries: Map<String, RemoteEntry>,
            photo: Photo,
        ): String? {
            var name = safeName(photo.name)
            while (true) {
                val there = entries[name.lowercase()] ?: return name
                val sameTime = abs(there.modified - photo.taken) <= SAME_TIME_MS
                if (!there.folder && there.size == photo.size && sameTime) return null
                name = TransferRunner.nextName(name)
            }
        }

        /** A name that every kind of computer can store. */
        internal fun safeName(name: String): String =
            name
                .map { if (it < ' ' || it in "\\/:*?\"<>|") '_' else it }
                .joinToString("")
                .trim()
                .trimEnd('.', ' ')
                .ifEmpty { "_" }
    }
}
