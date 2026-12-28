package com.maksforge.larder.transfer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.util.UUID

/**
 * Copies of the files other apps shared, each kept until its upload ends. Android lets Larder read a shared file only
 * while the screen that received it is open, and the upload may run long after.
 */
class SharedCopies(
    private val folder: File,
    scope: CoroutineScope,
    stillWanted: suspend () -> Collection<String>,
) {
    /** What is left when Android ends the app during a copy. */
    private val cleaned =
        scope.launch(Dispatchers.IO) {
            val wanted = stillWanted().mapNotNull(::copyAt).toSet()
            folder
                .listFiles()
                .orEmpty()
                .filterNot { it in wanted }
                .forEach(File::delete)
        }

    val freeSpace: Long get() = (folder.parentFile ?: folder).usableSpace

    /** The address of the copy. One that is cut short is deleted. */
    suspend fun keep(
        content: () -> InputStream,
        onCopied: (bytes: Int) -> Unit,
    ): String =
        withContext(Dispatchers.IO) {
            cleaned.join()
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("No place for the copy")
            val copy = File(folder, UUID.randomUUID().toString())
            try {
                content().use { from -> copy.outputStream().use { to -> copy(from, to, onCopied) } }
            } catch (e: Throwable) {
                copy.delete()
                throw e
            }
            copy.toURI().toString()
        }

    private suspend fun copy(
        from: InputStream,
        to: OutputStream,
        onCopied: (bytes: Int) -> Unit,
    ) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = from.read(buffer)
            if (read < 0) return
            to.write(buffer, 0, read)
            onCopied(read)
        }
    }

    /** Leaves alone any file that is not one of these copies. */
    fun discard(uri: String) {
        copyAt(uri)?.delete()
    }

    private fun copyAt(uri: String): File? {
        if (!uri.startsWith("file:")) return null
        val path = runCatching { URI(uri).path }.getOrNull() ?: return null
        return File(path).takeIf { it.parentFile == folder }
    }

    private companion object {
        const val BUFFER = 256 * 1024
    }
}
