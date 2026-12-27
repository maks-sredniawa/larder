package com.maksforge.larder.transfer

import android.system.ErrnoException
import android.system.OsConstants
import com.maksforge.larder.server.ServerApi
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerUnreachable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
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
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

data class Progress(
    val id: String,
    val done: Long,
    val total: Long,
)

data class FolderChange(
    val serverId: String,
    val folder: List<String>,
)

/** Moves files one at a time. [wake] starts the worker that calls [drain]. */
class TransferRunner(
    private val book: TransferBook,
    private val files: PhoneFiles,
    private val connect: suspend (serverId: String) -> ServerApi?,
    private val onFinished: suspend () -> Unit,
    private val wake: () -> Unit,
) {
    val transfers = book.transfers

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _changes = MutableSharedFlow<FolderChange>(extraBufferCapacity = 16)
    val changes: SharedFlow<FolderChange> = _changes.asSharedFlow()

    private val draining = Mutex()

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

    suspend fun download(
        serverId: String,
        path: List<String>,
        size: Long,
        chosen: String?,
    ) = start(listOf(Transfer(newId(), serverId, TransferKind.Download, path, chosen, size)))

    suspend fun startAgain(id: String) {
        book.update(id) { it.copy(state = TransferState.Waiting, reason = null, stoppedAt = 0) }
        wake()
    }

    suspend fun keepBoth(id: String) {
        book.update(id) { it.copy(path = it.folder + nextName(it.name), state = TransferState.Waiting, reason = null) }
        wake()
    }

    suspend fun cancel(id: String) {
        book.edit { all -> all.filterNot { it.id == id } }
        running?.takeIf { it.first == id }?.second?.cancel()
    }

    suspend fun cancelAll() {
        book.edit { all -> all.filterNot { it.isPending } }
        running?.second?.cancel()
    }

    suspend fun clearDone() = book.edit { all -> all.filterNot { it.state == TransferState.Done } }

    suspend fun forgetServer(serverId: String) {
        val current = running
        val wasRunning = book.now().any { it.serverId == serverId && it.id == current?.first }
        book.edit { all -> all.filterNot { it.serverId == serverId } }
        if (wasRunning) current?.second?.cancel()
    }

    suspend fun drain() =
        draining.withLock {
            book.edit { all ->
                all.map { if (it.state == TransferState.Running) it.copy(state = TransferState.Waiting) else it }
            }
            while (true) {
                val next = book.now().firstOrNull { it.state == TransferState.Waiting } ?: break
                runOne(next)
            }
        }

    private suspend fun start(added: List<Transfer>) {
        book.add(added)
        wake()
    }

    private suspend fun runOne(transfer: Transfer) =
        coroutineScope {
            book.update(transfer.id) { it.copy(state = TransferState.Running) }
            _progress.value = Progress(transfer.id, 0, transfer.size)
            val job =
                launch {
                    try {
                        move(transfer)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        stop(transfer, reasonFor(e))
                    } catch (e: SecurityException) {
                        stop(transfer, StopReason.Unreadable)
                    }
                }
            running = transfer.id to job
            job.join()
            running = null
            _progress.value = null
        }

    private suspend fun move(transfer: Transfer) {
        val api = connect(transfer.serverId) ?: return stop(transfer, StopReason.Revoked)
        val local =
            when (transfer.kind) {
                TransferKind.Upload -> upload(api, transfer)
                TransferKind.Download -> download(api, transfer)
            }
        book.update(transfer.id) { it.copy(state = TransferState.Done, localUri = local) }
        onFinished()
        if (transfer.kind == TransferKind.Upload) _changes.tryEmit(FolderChange(transfer.serverId, transfer.folder))
    }

    private suspend fun upload(
        api: ServerApi,
        transfer: Transfer,
    ): String {
        val uri = checkNotNull(transfer.localUri)
        files.open(uri).close()
        api.upload(
            transfer.path,
            transfer.size,
            transfer.modified,
            { files.open(uri) },
        ) { report(transfer, it, transfer.size) }
        return uri
    }

    private suspend fun download(
        api: ServerApi,
        transfer: Transfer,
    ): String {
        val uri = files.createDownload(transfer.name, transfer.localUri)
        try {
            files.write(uri).use { out ->
                api.download(transfer.path, out) { done, total -> report(transfer, done, total) }
            }
            files.finishDownload(uri)
        } catch (e: Throwable) {
            // A place the user picked is kept, so "Start again" can write to it.
            if (transfer.localUri == null) withContext(NonCancellable) { files.discard(uri) }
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
    ) {
        val reached = _progress.value?.takeIf { it.id == transfer.id }?.done ?: 0
        val hopeless = reason == StopReason.LostServer || reason == StopReason.Revoked
        book.edit { all ->
            all.map {
                when {
                    it.id == transfer.id -> it.copy(state = TransferState.Stopped, reason = reason, stoppedAt = reached)
                    hopeless && it.serverId == transfer.serverId && it.state == TransferState.Waiting ->
                        it.copy(state = TransferState.Stopped, reason = reason)
                    else -> it
                }
            }
        }
    }

    companion object {
        private fun newId() = UUID.randomUUID().toString()

        internal fun nextName(name: String): String {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val stem = name.take(dot)
            val numbered = Regex("""^(.*) \((\d{1,6})\)$""").find(stem)
            val (base, number) = numbered?.let { it.groupValues[1] to it.groupValues[2].toInt() } ?: (stem to 1)
            return "$base (${number + 1})${name.drop(dot)}"
        }

        internal fun reasonFor(e: IOException): StopReason =
            when (e) {
                is ServerUnreachable -> StopReason.LostServer
                is ServerRefusal ->
                    when (e.code) {
                        "exists" -> StopReason.NameTaken
                        "not-paired" -> StopReason.Revoked
                        "disk-full" -> StopReason.ServerFull
                        "not-found" -> StopReason.Gone
                        else -> StopReason.Failed
                    }
                is FileNotFoundException -> StopReason.Unreadable
                else -> if (e.isPhoneFull()) StopReason.PhoneFull else StopReason.LostServer
            }

        private fun IOException.isPhoneFull() = (cause as? ErrnoException)?.errno == OsConstants.ENOSPC
    }
}

val Transfer.isPending get() = state == TransferState.Waiting || state == TransferState.Running
