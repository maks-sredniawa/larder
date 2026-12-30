package com.maksforge.larder.transfer

import android.system.ErrnoException
import android.system.OsConstants
import com.maksforge.larder.server.OpenServer
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerUnreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class Progress(
    val id: String,
    val done: Long,
    val total: Long,
)

data class FolderChange(
    val serverId: String,
    val folder: List<String>,
)

/** Moves files one at a time. [wake] starts the worker that calls [drain], [wakeAfresh] in place of any before it. */
class TransferRunner(
    private val book: TransferBook,
    private val files: PhoneFiles,
    private val connect: suspend (serverId: String) -> OpenServer?,
    private val onFinished: suspend (serverId: String) -> Unit,
    private val discardCopy: (uri: String) -> Unit,
    private val abandon: (upload: Transfer) -> Unit,
    private val wake: () -> Unit,
    private val wakeAfresh: () -> Unit,
    private val onFewerHeldUp: suspend (stillHeldUp: List<Transfer>) -> Unit,
) {
    val transfers = book.transfers

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _changes = MutableSharedFlow<FolderChange>(extraBufferCapacity = 16)
    val changes: SharedFlow<FolderChange> = _changes.asSharedFlow()

    private val draining = Mutex()
    val isDraining get() = draining.isLocked

    /** Not tried again until the next [drain]. */
    private val outOfReach = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var running: Pair<String, Job>? = null

    suspend fun upload(
        serverId: String,
        folder: List<String>,
        uris: List<String>,
    ) = start(
        uris.map { uri ->
            val picked = runCatching { files.describe(uri) }.getOrNull()
            Transfer(
                id = newId(),
                serverId = serverId,
                kind = TransferKind.Upload,
                path = folder + (picked?.name ?: uri.substringAfterLast('/')),
                localUri = uri,
                size = picked?.size ?: 0,
                modified = picked?.modified,
                state = if (picked == null) TransferState.Stopped else TransferState.Waiting,
                reason = if (picked == null) StopReason.Unreadable else null,
            )
        },
    )

    /** Files already copied into Larder, with the address of each copy. */
    suspend fun uploadCopies(
        serverId: String,
        folder: List<String>,
        copies: List<Pair<PickedFile, String>>,
    ) = start(
        copies.map { (file, copy) ->
            Transfer(newId(), serverId, TransferKind.Upload, folder + file.name, copy, file.size, file.modified)
        },
    )

    suspend fun download(
        serverId: String,
        path: List<String>,
        size: Long,
        chosen: String?,
    ) = start(listOf(Transfer(newId(), serverId, TransferKind.Download, path, chosen, size)))

    /** [chosen] is a new place for a download: the one picked before went away when it stopped. */
    suspend fun startAgain(
        id: String,
        chosen: String? = null,
    ) {
        book.update(id) {
            it.copy(
                state = TransferState.Waiting,
                reason = null,
                stoppedAt = it.carriesOnFrom,
                needsOpenApp = false,
                localUri = chosen ?: it.localUri,
            )
        }
        wake()
    }

    suspend fun keepBoth(id: String) {
        book.update(id) {
            it.copy(
                path = it.folder + nextName(it.name),
                state = TransferState.Waiting,
                reason = null,
                stoppedAt = 0,
            )
        }
        wake()
    }

    suspend fun cancel(id: String) = drop { it.id == id }

    suspend fun cancelAll() = drop { it.isPending }

    suspend fun clearDone() = book.edit { all -> all.filterNot { it.state == TransferState.Done } }

    suspend fun forgetServer(serverId: String) = drop { it.serverId == serverId }

    /** Pairing again gave the server a new id, and its transfers follow it. */
    suspend fun moveToServer(
        old: List<String>,
        new: String,
    ) = book.edit { all -> all.map { if (it.serverId in old) it.copy(serverId = new) else it } }

    /** The screen that cancels may close at once, and the files it leaves behind must still go. */
    private suspend fun drop(which: (Transfer) -> Boolean) =
        withContext(NonCancellable + Dispatchers.IO) {
            var dropped = emptyList<Transfer>()
            book.edit { all ->
                val (gone, kept) = all.partition(which)
                dropped = gone
                kept
            }
            running?.takeIf { (id, _) -> dropped.any { it.id == id } }?.second?.cancelAndJoin()
            dropped.flatMap { listOfNotNull(it.unfinishedPlace, it.unfinished) }.forEach(files::discard)
            val uploads = dropped.filter { it.kind == TransferKind.Upload }
            uploads.mapNotNull { it.localUri }.forEach(discardCopy)
            uploads.filter { it.begun && it.state != TransferState.Done }.forEach(abandon)
            if (dropped.any { it.isHeldUp } && !draining.isLocked) onFewerHeldUp(heldUp())
        }

    /** A force-stop cancels the worker for good, so opening the app is what picks its transfers up. */
    suspend fun resume() {
        if (!draining.isLocked) {
            if (book.now().any { it.isPending }) wakeAfresh()
            return
        }
        // A background pass can end before it notices that the app is open.
        draining.withLock { }
        if (book.now().any { it.state == TransferState.Waiting && it.needsOpenApp }) wake()
    }

    /** The server answered, so what waits for it need not wait for the next try. */
    suspend fun serverReached(serverId: String) {
        outOfReach -= serverId
        if (!draining.isLocked && book.now().any { it.serverId == serverId && it.waitsForServer }) wakeAfresh()
    }

    /** For while the app is open, where the user would otherwise watch an upload wait for a server that is back. */
    suspend fun askWaitedFor() {
        if (draining.isLocked) return
        for (serverId in heldUp().filter { it.waitsForServer }.map { it.serverId }.distinct()) {
            val answered =
                try {
                    connect(serverId)?.status() != null
                } catch (e: ServerRefusal) {
                    true
                } catch (e: IOException) {
                    false
                }
            if (answered) serverReached(serverId)
        }
    }

    suspend fun heldUp() = book.now().filter { it.isHeldUp }

    /** Leaves behind what is [heldUp]. Without [inForeground], Android may end this at any moment. */
    suspend fun drain(inForeground: () -> Boolean = { true }) =
        draining.withLock {
            outOfReach.clear()
            book.edit { all ->
                all.map {
                    val cutOff = it.state == TransferState.Running && it.kind == TransferKind.Download
                    if (!it.isPending) return@map it
                    it.copy(
                        state = TransferState.Waiting,
                        reason = null,
                        needsOpenApp = !inForeground() && (cutOff || it.needsOpenApp),
                    )
                }
            }
            while (true) {
                val next =
                    book.now().firstOrNull {
                        it.state == TransferState.Waiting &&
                            it.serverId !in outOfReach &&
                            (!it.needsOpenApp || inForeground())
                    } ?: break
                runOne(next)
            }
        }

    private suspend fun start(added: List<Transfer>) {
        book.add(added)
        wake()
    }

    private suspend fun runOne(transfer: Transfer) =
        coroutineScope {
            val job =
                launch(start = CoroutineStart.LAZY) {
                    try {
                        move(transfer)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        stop(transfer, reasonFor(e, transfer.kind), outOfReach = e is ServerUnreachable && !e.otherKey)
                    }
                }
            // Before the claim, so a cancel finds either the transfer still in the book or its job here.
            running = transfer.id to job
            try {
                if (book.claim(transfer.id)) {
                    _progress.value = Progress(transfer.id, transfer.carriesOnFrom, transfer.size)
                    job.join()
                } else {
                    job.cancel()
                }
            } finally {
                running = null
                _progress.value = null
            }
        }

    private suspend fun move(transfer: Transfer) {
        val api = connect(transfer.serverId) ?: return stop(transfer, StopReason.Revoked)
        val local =
            when (transfer.kind) {
                TransferKind.Upload -> upload(api, transfer)
                TransferKind.Download -> download(api, transfer)
            }
        book.update(transfer.id) { it.copy(state = TransferState.Done, localUri = local, unfinished = null) }
        if (transfer.kind == TransferKind.Upload) discardCopy(local)
        onFinished(transfer.serverId)
        if (transfer.kind == TransferKind.Upload) _changes.tryEmit(FolderChange(transfer.serverId, transfer.folder))
    }

    private suspend fun upload(
        api: OpenServer,
        transfer: Transfer,
    ): String {
        val uri = checkNotNull(transfer.localUri)
        onPhone { files.open(uri).close() }
        api.upload(
            transfer.id,
            transfer.path,
            transfer.size,
            transfer.modified,
            transfer.begun,
            { onPhone { PhoneInput(files.open(uri), transfer.size) } },
        ) { report(transfer, it, transfer.size) }
        return uri
    }

    private suspend fun download(
        api: OpenServer,
        transfer: Transfer,
    ): String {
        transfer.unfinished?.let(files::discard)
        val uri = transfer.localUri ?: onPhone { files.createDownload(transfer.name) }
        try {
            if (transfer.localUri == null) book.update(transfer.id) { it.copy(unfinished = uri) }
            onPhone { PhoneOutput(files.write(uri)) }.use { out ->
                api.download(transfer.path, out) { done, total -> report(transfer, done, total) }
            }
            onPhone { files.finishDownload(uri) }
        } catch (e: Throwable) {
            // A chosen place is needed again when the system only interrupted this; stop and drop discard it.
            if (transfer.localUri == null) {
                withContext(NonCancellable) {
                    files.discard(uri)
                    book.update(transfer.id) { it.copy(unfinished = null) }
                }
            }
            throw e
        }
        return uri
    }

    private fun report(
        transfer: Transfer,
        done: Long,
        total: Long,
    ) {
        _progress.value = Progress(transfer.id, done, total)
    }

    private suspend fun stop(
        transfer: Transfer,
        reason: StopReason,
        outOfReach: Boolean = false,
    ) {
        val reached = _progress.value?.takeIf { it.id == transfer.id }?.done ?: 0
        val hopeless = reason == StopReason.LostServer || reason == StopReason.Revoked
        if (outOfReach) this.outOfReach += transfer.serverId
        val places = mutableListOf<String>()
        book.edit { all ->
            all.map {
                val waitsInVain =
                    hopeless && it.serverId == transfer.serverId && it.state == TransferState.Waiting
                if (it.id != transfer.id && !waitsInVain) return@map it
                if (outOfReach && it.kind == TransferKind.Upload) {
                    val at = if (it.id == transfer.id) reached else it.stoppedAt
                    return@map it.copy(state = TransferState.Waiting, reason = reason, stoppedAt = at)
                }
                it.unfinishedPlace?.let(places::add)
                it.copy(
                    state = TransferState.Stopped,
                    reason = reason,
                    stoppedAt = if (it.id == transfer.id) reached else it.carriesOnFrom,
                    localUri = it.localUri.takeIf { _ -> it.kind == TransferKind.Upload },
                )
            }
        }
        withContext(NonCancellable) { places.forEach(files::discard) }
    }

    companion object {
        private fun newId() = UUID.randomUUID().toString()

        /** A name taken by an earlier one gets the next number. */
        internal fun distinctNames(names: List<String>): List<String> {
            val taken = mutableSetOf<String>()
            return names.map { name -> generateSequence(name, ::nextName).first { taken.add(it.lowercase()) } }
        }

        internal fun nextName(name: String): String {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val stem = name.take(dot)
            val numbered = Regex("""^(.*) \((\d{1,6})\)$""").find(stem)
            val (base, number) = numbered?.let { it.groupValues[1] to it.groupValues[2].toInt() } ?: (stem to 1)
            return "$base (${number + 1})${name.drop(dot)}"
        }

        internal fun reasonFor(
            e: Exception,
            kind: TransferKind,
        ): StopReason =
            when (e) {
                is PhoneFileException ->
                    when {
                        e.isPhoneFull() -> StopReason.PhoneFull
                        kind == TransferKind.Upload -> StopReason.Unreadable
                        else -> StopReason.Failed
                    }
                is ServerUnreachable -> StopReason.LostServer
                is ServerRefusal ->
                    when (e.code) {
                        "exists" -> StopReason.NameTaken
                        "not-paired" -> StopReason.Revoked
                        "disk-full" -> StopReason.ServerFull
                        "not-found" -> StopReason.Gone
                        else -> StopReason.Failed
                    }
                is IOException -> StopReason.LostServer
                else -> StopReason.Failed
            }
    }
}

/** The place the user chose for a download that did not get there, where at most a placeholder is. */
private val Transfer.unfinishedPlace
    get() = localUri.takeIf { kind == TransferKind.Download && state != TransferState.Done }

private val Transfer.carriesOnFrom get() = if (kind == TransferKind.Upload) stoppedAt else 0

/** How far it had got when it stopped, or null when that is nowhere yet. */
val Transfer.stoppedPercent get() = Progress(id, stoppedAt, size).percent.takeIf { it > 0 }

/** An upload that found its server out of reach, or lost it halfway. */
val Transfer.waitsForServer get() = state == TransferState.Waiting && reason == StopReason.LostServer

val Transfer.isHeldUp get() = waitsForServer || (state == TransferState.Waiting && needsOpenApp)

val Transfer.isPending get() = state == TransferState.Waiting || state == TransferState.Running

internal fun Throwable.isPhoneFull() =
    generateSequence(this) { it.cause }.any { (it as? ErrnoException)?.errno == OsConstants.ENOSPC }
