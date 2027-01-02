package com.maksforge.larder.demo

import com.maksforge.larder.server.FileStream
import com.maksforge.larder.server.OpenServer
import com.maksforge.larder.server.RemoteEntry
import com.maksforge.larder.server.ServerRefusal
import com.maksforge.larder.server.ServerStatus
import com.maksforge.larder.transfer.onPhone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/** Answers as a server would, from a folder in the app's own storage. Keeps to ADR-0009 as well. */
class DemoServer(
    private val home: File,
    private val name: String,
    /** Puts the sample files into the folder it is given. */
    private val seed: (File) -> Unit,
) : OpenServer {
    private val files = File(home, "files")
    private val incoming = File(home, "incoming")
    private val filing = Mutex()

    suspend fun start() =
        withContext(Dispatchers.IO) {
            home.deleteRecursively()
            files.mkdirs()
            seed(files)
        }

    suspend fun wipe() {
        withContext(Dispatchers.IO) { home.deleteRecursively() }
    }

    override suspend fun status() =
        withContext(Dispatchers.IO) { ServerStatus(name, files.usableSpace, files.totalSpace) }

    override suspend fun list(folder: List<String>): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val there = existing(folder)
            val children = there.listFiles() ?: throw ServerRefusal("not-a-folder", "This is a file")
            children.map { it.entry() }.sortedWith(
                compareByDescending<RemoteEntry> { it.folder }.thenBy { it.name.lowercase() },
            )
        }

    override suspend fun makeFolder(path: List<String>) =
        withContext(Dispatchers.IO) {
            val folder = place(path)
            if (folder.exists()) throw ServerRefusal("exists", "Something with this name is already there")
            if (!folder.mkdir()) throw ServerRefusal("failed", "The folder could not be made")
        }

    override suspend fun download(
        path: List<String>,
        destination: OutputStream,
        onProgress: (done: Long, total: Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val file = existing(path)
        val total = file.length()
        file.inputStream().use { source -> source.pour(destination) { onProgress(it, total) } }
        Unit
    }

    override suspend fun open(
        path: List<String>,
        from: Long,
        count: Long?,
    ): FileStream =
        withContext(
            Dispatchers.IO,
        ) {
            val file = existing(path)
            LocalStream(RandomAccessFile(file, "r"), file.lastModified().toString(), from, count ?: Long.MAX_VALUE)
        }

    override suspend fun upload(
        id: String,
        path: List<String>,
        size: Long,
        modified: Long?,
        begun: Boolean,
        open: () -> InputStream,
        onProgress: (done: Long) -> Unit,
    ): RemoteEntry =
        withContext(Dispatchers.IO) {
            val target = place(path)
            if (target.exists()) throw taken()
            val part = File(incoming, id)
            try {
                onPhone { incoming.mkdirs() }
                val copied =
                    open().use { source ->
                        val sink = onPhone { part.outputStream() }
                        sink.use { out -> source.pour(out, onProgress).also { onPhone { out.fd.sync() } } }
                    }
                if (copied != size) throw ServerRefusal("short-upload", "The upload stopped before the end")
                modified?.let { part.setLastModified(it.coerceAtLeast(0)) }
                filing.withLock {
                    if (target.exists()) throw taken()
                    if (!part.renameTo(target)) throw ServerRefusal("failed", "The file could not be put in place")
                }
                target.entry()
            } finally {
                part.delete()
            }
        }

    /** What a killed app left of it. */
    override suspend fun forgetUpload(id: String) {
        withContext(Dispatchers.IO) { File(incoming, id).delete() }
    }

    override fun close() = Unit

    private suspend fun InputStream.pour(
        sink: OutputStream,
        onProgress: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(BUFFER)
        var done = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = read(buffer)
            if (read < 0) return done
            onPhone { sink.write(buffer, 0, read) }
            done += read
            onProgress(done)
        }
    }

    private fun existing(path: List<String>): File =
        place(path, mayBeTop = true).takeIf { it.exists() }
            ?: throw ServerRefusal("not-found", "This is no longer there")

    private fun place(
        path: List<String>,
        mayBeTop: Boolean = false,
    ): File {
        val allowed = path.all { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\u0000' !in it }
        if (!allowed || (path.isEmpty() && !mayBeTop)) throw ServerRefusal("bad-path", "This path is not allowed")
        val file = path.fold(files, ::File)
        val parent = if (path.isEmpty()) files else file.parentFile
        if (parent?.isDirectory != true) throw ServerRefusal("not-found", "This is no longer there")
        return file
    }

    private fun taken() = ServerRefusal("exists", "Something with this name is already there")

    private fun File.entry() = RemoteEntry(name, isDirectory, if (isDirectory) 0 else length(), lastModified())

    private class LocalStream(
        private val file: RandomAccessFile,
        override val version: String,
        from: Long,
        count: Long,
    ) : FileStream {
        override val size = file.length()
        override val length = minOf(size - from, count)
        private var left = length

        init {
            if (length < 0) {
                file.close()
                throw IOException("The file is shorter than that")
            }
            file.seek(from)
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (left <= 0) return -1
            return file.read(buffer, offset, minOf(left, length.toLong()).toInt()).also { left -= it }
        }

        override fun close() = file.close()
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
