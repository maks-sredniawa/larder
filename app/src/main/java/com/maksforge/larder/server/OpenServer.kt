package com.maksforge.larder.server

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/** What the app asks of a server once it is paired. [ServerApi] asks a real one, and the demo answers from this phone. */
interface OpenServer {
    suspend fun status(): ServerStatus

    suspend fun list(folder: List<String>): List<RemoteEntry>

    suspend fun makeFolder(path: List<String>)

    suspend fun download(
        path: List<String>,
        destination: OutputStream,
        onProgress: (done: Long, total: Long) -> Unit,
    )

    /** The file from byte [from] on, and no more than [count] bytes of it. */
    suspend fun open(
        path: List<String>,
        from: Long,
        count: Long? = null,
    ): FileStream

    /** Never replaces a file. [id] names this upload, and [begun] says that an earlier call may have sent some of it. */
    suspend fun upload(
        id: String,
        path: List<String>,
        size: Long,
        modified: Long?,
        begun: Boolean,
        open: () -> InputStream,
        onProgress: (done: Long) -> Unit,
    ): RemoteEntry

    suspend fun forgetUpload(id: String)

    fun close()
}

/** The rest of a file. Reading and closing may use the network, so not on the main thread. */
interface FileStream : Closeable {
    val length: Long

    /** Of the whole file. */
    val size: Long

    /** Another one means that the file was changed. Null from a server that does not say. */
    val version: String?

    fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int
}
