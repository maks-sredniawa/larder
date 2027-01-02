package com.maksforge.larder.picker

import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Whole files for other apps. A copy has no name on the phone from before its first byte, so it is gone once nobody holds
 * it open, also when Android ends Larder. It is held for a while because apps often open a picked file more than once.
 */
internal class Copies(
    private val folder: File,
    private val scope: CoroutineScope,
    private val heldMs: Long = HELD_MS,
) {
    data class Key(
        val document: String,
        val size: Long,
        val modified: Long,
    )

    private val held = LinkedHashMap<Key, ParcelFileDescriptor>()
    private val turns = ConcurrentHashMap<Key, Mutex>()

    fun hasRoomFor(size: Long) = size <= LARGEST && folder.usableSpace > size + ROOM_LEFT

    suspend fun lend(
        key: Key,
        fetch: suspend (OutputStream) -> Unit,
    ): ParcelFileDescriptor =
        turns.getOrPut(key) { Mutex() }.withLock {
            again(key) ?: make(key, fetch).let { copy ->
                try {
                    copy.reopened().also { hold(key, copy) }
                } catch (e: IOException) {
                    copy.close()
                    throw e
                }
            }
        }

    private fun again(key: Key) = synchronized(held) { held[key]?.reopened() }

    private suspend fun make(
        key: Key,
        fetch: suspend (OutputStream) -> Unit,
    ): ParcelFileDescriptor {
        val file = File.createTempFile("lent", null, folder)
        val copy =
            try {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
            } finally {
                file.delete()
            }
        var whole = false
        try {
            FileOutputStream(copy.fileDescriptor).let { fetch(it) }
            if (copy.statSize != key.size) throw IOException("The file changed while it was read")
            if (key.modified > 0) copy.path().setLastModified(key.modified)
            whole = true
            return copy
        } finally {
            if (!whole) copy.close()
        }
    }

    private fun hold(
        key: Key,
        copy: ParcelFileDescriptor,
    ) {
        synchronized(held) {
            held[key] = copy
            while (held.size > 1 && held.keys.sumOf { it.size } > LARGEST) letGo(held.keys.first())
        }
        scope.launch {
            delay(heldMs)
            synchronized(held) { if (held[key] === copy) letGo(key) }
        }
    }

    private fun letGo(key: Key) {
        held.remove(key)?.close()
        turns.remove(key)
    }

    /** Each reader needs a place of its own in the file, which a duplicate would share. */
    private fun ParcelFileDescriptor.reopened() = ParcelFileDescriptor.open(path(), ParcelFileDescriptor.MODE_READ_ONLY)

    private fun ParcelFileDescriptor.path() = File("/proc/self/fd/$fd")

    companion object {
        const val LARGEST = 200L * 1024 * 1024
        private const val ROOM_LEFT = 100L * 1024 * 1024
        private const val HELD_MS = 10 * 60 * 1000L
    }
}
