package com.maksforge.larder.picker

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.util.LruCache
import androidx.core.content.getSystemService
import com.maksforge.larder.MainApplication
import com.maksforge.larder.R
import com.maksforge.larder.server.OpenServer
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.transfer.mimeTypeOf
import com.maksforge.larder.ui.common.Pane
import com.maksforge.larder.ui.common.read
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Larder's place in Android's file picker. It lends files to read and changes none (ADR-0012). */
class FilesProvider : DocumentsProvider() {
    private val app get() = requireNotNull(context).applicationContext as MainApplication

    /** What was last read of each folder, so that coming back to one shows something at once. */
    private val folders = LruCache<String, Folder>(FOLDERS_KEPT)

    private val copies by lazy { Copies(app.cacheDir, app.applicationScope) }

    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: ROOT_COLUMNS)
        for (server in runBlocking { offered() }) {
            cursor
                .newRow()
                .add(Root.COLUMN_ROOT_ID, server.id)
                .add(Root.COLUMN_DOCUMENT_ID, DocumentId(server.id, emptyList()).toString())
                .add(Root.COLUMN_TITLE, app.getString(R.string.app_name))
                .add(Root.COLUMN_SUMMARY, server.name)
                .add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                .add(Root.COLUMN_FLAGS, 0)
        }
        cursor.setNotificationUri(app.contentResolver, rootsUri(app))
        return cursor
    }

    override fun queryDocument(
        documentId: String,
        projection: Array<out String>?,
    ): Cursor {
        val (server, id) = find(documentId)
        val entry =
            if (id.path.isEmpty()) {
                RemoteEntry(server.name, folder = true, size = 0, modified = 0)
            } else {
                known(id) ?: throw FileNotFoundException(documentId)
            }
        return MatrixCursor(projection ?: DOCUMENT_COLUMNS).apply { add(id, entry) }
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val (server, id) = find(parentDocumentId)
        val cursor = MatrixCursor(projection ?: DOCUMENT_COLUMNS)
        cursor.setNotificationUri(app.contentResolver, childrenUri(parentDocumentId))
        val before = folders[parentDocumentId]
        val folder = if (before?.takeNews() == true) before else readSoon(server, id)
        if (folder?.error != null && Build.VERSION.SDK_INT < SHOWS_ERRORS) throw FileNotFoundException(folder.error)
        val shown = folder ?: before
        shown?.entries?.forEach { cursor.add(id.child(it.name), it) }
        cursor.extras =
            Bundle().apply {
                if (folder == null) {
                    putBoolean(DocumentsContract.EXTRA_LOADING, true)
                    putString(DocumentsContract.EXTRA_INFO, app.getString(R.string.picker_waiting, server.name))
                }
                folder?.error?.let { putString(DocumentsContract.EXTRA_ERROR, it) }
            }
        return cursor
    }

    /** Null when the server takes longer than a moment. The picker is then told once the folder is there. */
    private fun readSoon(
        server: PairedServer,
        id: DocumentId,
    ): Folder? {
        val reading =
            app.applicationScope.launch {
                val folder = read(server, id)
                folders.put(id.toString(), folder)
                // The picker may not be listening yet when the first of these goes out.
                repeat(TELLINGS) {
                    delay(TELL_EVERY_MS)
                    if (!folder.isNews) return@launch
                    app.contentResolver.notifyChange(childrenUri(id.toString()), null)
                }
            }
        return runBlocking {
            withTimeoutOrNull(A_MOMENT_MS) {
                while (reading.isActive) {
                    folders[id.toString()]?.takeIf { it.takeNews() }?.let { return@withTimeoutOrNull it }
                    delay(LOOK_EVERY_MS)
                }
                null
            }
        }
    }

    private suspend fun read(
        server: PairedServer,
        id: DocumentId,
    ): Folder {
        val reading = app.container.servers.read(server.id, id.path)
        return when (val pane = reading.pane) {
            is Pane.Listing if reading.folder == id.path -> Folder(pane.entries)
            is Pane.Listing -> Folder(error = app.getString(R.string.picker_folder_gone))
            Pane.Revoked -> Folder(error = app.getString(R.string.revoked_body, server.name))
            Pane.OtherKey -> Folder(error = app.getString(R.string.revoked_other_key, server.name))
            is Pane.Problem -> Folder(error = app.getString(R.string.files_failed, pane.message))
            Pane.Unreachable, Pane.Loading -> Folder(error = app.getString(R.string.reach_title, server.name))
        }
    }

    private fun known(id: DocumentId): RemoteEntry? {
        val name = id.path.last()
        folders[id.parent.toString()]?.entries?.firstOrNull { it.name == name }?.let { return it }
        return reaching { connect(id).list(id.parent.path) }.firstOrNull { it.name == name }
    }

    override fun openDocument(
        documentId: String,
        mode: String,
        signal: CancellationSignal?,
    ): ParcelFileDescriptor {
        if (mode != "r") throw UnsupportedOperationException("Larder lends files to read only")
        val (_, id) = find(documentId)
        if (id.path.isEmpty()) throw FileNotFoundException(documentId)
        return reaching(signal) {
            val entry = lookAgain(id)
            if (entry.isCopied && copies.hasRoomFor(entry.size)) copy(id, entry) else stream(id)
        }
    }

    /** What the server has now, which may be newer than the list the user picked from. */
    private suspend fun lookAgain(id: DocumentId): RemoteEntry {
        val entries = connect(id).list(id.parent.path)
        folders.put(id.parent.toString(), Folder(entries).apply { takeNews() })
        return entries.firstOrNull { it.name == id.path.last() && !it.folder }
            ?: throw FileNotFoundException(id.toString())
    }

    private suspend fun copy(
        id: DocumentId,
        entry: RemoteEntry,
    ): ParcelFileDescriptor =
        copies.lend(Copies.Key(id.toString(), entry.size, entry.modified)) { destination ->
            connect(id).download(id.path, destination) { _, _ -> }
        }

    private suspend fun stream(id: DocumentId): ParcelFileDescriptor {
        val size = connect(id).open(id.path, 0, count = 1).use { it.size }
        if (size < 0) throw FileNotFoundException(id.toString())
        val reader =
            SeekingReader(size) { from, count ->
                find(id.toString())
                runBlocking { connect(id).open(id.path, from, count) }
            }
        val thread = HandlerThread("lent-file").apply { start() }
        try {
            return requireNotNull(app.getSystemService<StorageManager>()).openProxyFileDescriptor(
                ParcelFileDescriptor.MODE_READ_ONLY,
                LentFile(size, reader) { thread.quitSafely() },
                Handler(thread.looper),
            )
        } catch (e: IOException) {
            reader.close()
            thread.quitSafely()
            throw e
        }
    }

    /** Checked at every call, so that the switch and a removed server also end what was picked before. */
    private fun find(documentId: String): Pair<PairedServer, DocumentId> {
        val id = DocumentId.parse(documentId) ?: throw FileNotFoundException(documentId)
        val server = runBlocking { offered() }.firstOrNull { it.id == id.serverId }
        return (server ?: throw FileNotFoundException(documentId)) to id
    }

    /** Android may ask before the app has finished starting. */
    private suspend fun offered(): List<PairedServer> {
        app.ready.await()
        if (!app.preferences.inFilePicker.first()) return emptyList()
        return app.container.servers.book.servers
            .first()
    }

    private suspend fun connect(id: DocumentId): OpenServer =
        app.container.servers.connect(id.serverId) ?: throw FileNotFoundException(id.toString())

    /** Only this one exception reaches the other app as what it is. */
    private fun <T> reaching(
        signal: CancellationSignal? = null,
        action: suspend () -> T,
    ): T =
        try {
            runBlocking {
                val job = coroutineContext.job
                signal?.setOnCancelListener { job.cancel() }
                action()
            }
        } catch (e: IOException) {
            throw FileNotFoundException(e.message).apply { initCause(e) }
        } catch (e: CancellationException) {
            throw OperationCanceledException(e.message)
        } finally {
            signal?.setOnCancelListener(null)
        }

    /** Players jump about in films and cope with a slow file. Other apps may read long after Android has cut Larder off. */
    private val RemoteEntry.isCopied: Boolean
        get() = size <= Copies.LARGEST && mimeTypeOf(name).substringBefore('/') !in STREAMED

    private fun MatrixCursor.add(
        id: DocumentId,
        entry: RemoteEntry,
    ) {
        newRow()
            .add(Document.COLUMN_DOCUMENT_ID, id.toString())
            .add(Document.COLUMN_DISPLAY_NAME, entry.name)
            .add(Document.COLUMN_MIME_TYPE, if (entry.folder) Document.MIME_TYPE_DIR else mimeTypeOf(entry.name))
            .add(Document.COLUMN_SIZE, entry.size.takeUnless { entry.folder })
            // A streamed file has no date of its own, and Chrome refuses to send a file whose two dates differ.
            .add(Document.COLUMN_LAST_MODIFIED, entry.modified.takeIf { it > 0 && (entry.folder || entry.isCopied) })
            .add(Document.COLUMN_FLAGS, 0)
    }

    private fun childrenUri(documentId: String) = DocumentsContract.buildChildDocumentsUri(authority(app), documentId)

    private class Folder(
        val entries: List<RemoteEntry> = emptyList(),
        val error: String? = null,
    ) {
        private val news = AtomicBoolean(true)
        val isNews get() = news.get()

        /** True once: the next look at the folder asks the server again. */
        fun takeNews() = news.getAndSet(false)
    }

    companion object {
        private const val FOLDERS_KEPT = 30
        private const val A_MOMENT_MS = 4_000L

        /** Before it, the picker scrolls an error over an empty folder out of sight, but shows a failure of its own. */
        private const val SHOWS_ERRORS = Build.VERSION_CODES.Q
        private val STREAMED = setOf("video", "audio")
        private const val LOOK_EVERY_MS = 20L
        private const val TELLINGS = 3
        private const val TELL_EVERY_MS = 500L

        private val ROOT_COLUMNS =
            arrayOf(
                Root.COLUMN_ROOT_ID,
                Root.COLUMN_DOCUMENT_ID,
                Root.COLUMN_TITLE,
                Root.COLUMN_SUMMARY,
                Root.COLUMN_ICON,
                Root.COLUMN_FLAGS,
            )
        private val DOCUMENT_COLUMNS =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_LAST_MODIFIED,
                Document.COLUMN_FLAGS,
            )

        private fun authority(context: Context) = "${context.packageName}.files"

        fun rootsUri(context: Context) = DocumentsContract.buildRootsUri(authority(context))
    }
}
