package com.maksforge.larder.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.maksforge.larder.server.RemoteStream
import com.maksforge.larder.server.ServerApi
import kotlinx.coroutines.runBlocking
import java.io.InterruptedIOException

/** Feeds the player from a paired server. The player's own network code would not check the server's key. */
@UnstableApi
class ServerFileSource(
    private val api: ServerApi,
    private val path: List<String>,
    private val size: Long,
) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var stream: RemoteStream? = null
    private var left = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        if (dataSpec.position > size) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        left = size - dataSpec.position
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) left = minOf(left, dataSpec.length)
        if (left > 0) stream = blocking { api.open(path, dataSpec.position) }
        opened = true
        transferStarted(dataSpec)
        return left
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val read = checkNotNull(stream).read(buffer, offset, minOf(left, length.toLong()).toInt())
        if (read < 0) return C.RESULT_END_OF_INPUT
        left -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri() = uri

    override fun close() {
        uri = null
        stream?.close()
        stream = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    /** The player interrupts its loading thread to stop it, and expects that as an [InterruptedIOException]. */
    private fun <T> blocking(action: suspend () -> T): T =
        try {
            runBlocking { action() }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }

    class Factory(
        private val api: ServerApi,
        private val path: List<String>,
        private val size: Long,
    ) : DataSource.Factory {
        override fun createDataSource() = ServerFileSource(api, path, size)
    }
}
