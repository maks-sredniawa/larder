package com.maksforge.larder.picker

import android.os.ProxyFileDescriptorCallback
import android.system.ErrnoException
import android.system.OsConstants
import com.maksforge.larder.server.FileStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException

/** Reads a server's file at any place, over one connection for as long as the reader goes forward. */
internal class SeekingReader(
    private val size: Long,
    first: FileStream,
    private val open: (from: Long) -> FileStream,
) : Closeable {
    private var stream: FileStream? = first
    private var at = 0L

    /** Fewer bytes than asked for only at the end of the file. */
    fun read(
        from: Long,
        buffer: ByteArray,
        count: Int,
    ): Int {
        val wanted = minOf(count.toLong(), size - from).coerceAtLeast(0).toInt()
        var done = 0
        var failed = false
        while (done < wanted) {
            try {
                val read = streamAt(from + done).read(buffer, done, wanted - done)
                if (read < 0) throw EOFException()
                at += read
                done += read
                failed = false
            } catch (e: IOException) {
                close()
                if (failed) throw e
                failed = true
            }
        }
        return done
    }

    private fun streamAt(place: Long): FileStream {
        stream?.let { current ->
            if (place - at in 0..WORTH_SKIPPING) {
                skip(current, place - at)
                return current
            }
        }
        close()
        val opened = open(place)
        if (opened.length != size - place) {
            opened.close()
            throw IOException("The file changed while it was read")
        }
        stream = opened
        at = place
        return opened
    }

    private fun skip(
        stream: FileStream,
        count: Long,
    ) {
        val unwanted = ByteArray(minOf(count, BUFFER).toInt())
        var left = count
        while (left > 0) {
            val read = stream.read(unwanted, 0, minOf(left, BUFFER).toInt())
            if (read < 0) throw EOFException()
            at += read
            left -= read
        }
    }

    override fun close() {
        stream?.close()
        stream = null
    }

    private companion object {
        const val BUFFER = 64 * 1024L
        const val WORTH_SKIPPING = 512 * 1024L
    }
}

internal class LentFile(
    private val size: Long,
    private val reader: SeekingReader,
    private val onReturned: () -> Unit,
) : ProxyFileDescriptorCallback() {
    override fun onGetSize() = size

    override fun onRead(
        offset: Long,
        size: Int,
        data: ByteArray,
    ): Int =
        try {
            reader.read(offset, data, size)
        } catch (e: IOException) {
            throw ErrnoException("read", OsConstants.EIO, e)
        }

    override fun onRelease() {
        reader.close()
        onReturned()
    }
}
