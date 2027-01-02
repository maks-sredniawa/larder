package com.maksforge.larder.picker

import android.os.ProxyFileDescriptorCallback
import android.system.ErrnoException
import android.system.OsConstants
import com.maksforge.larder.server.FileStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException

/**
 * Reads a server's file at any place. Other apps jump about in a file, and a server asked for the rest of it sends far
 * more than is read before it hears that nobody wants it. So a jump asks for a small part, each part that follows on is
 * twice as long, and the last few megabytes read stay in memory.
 */
internal class SeekingReader(
    private val size: Long,
    private val open: (from: Long, count: Long) -> FileStream,
) : Closeable {
    private var stream: FileStream? = null
    private var at = 0L
    private var end = 0L
    private var part = 0L

    private val blocks =
        object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<Long, ByteArray>) = size > BLOCKS_KEPT
        }

    /** Fewer bytes than asked for only at the end of the file. */
    fun read(
        from: Long,
        buffer: ByteArray,
        count: Int,
    ): Int {
        val wanted = minOf(count.toLong(), size - from).coerceAtLeast(0).toInt()
        var done = 0
        while (done < wanted) {
            val place = from + done
            val block = block(place / BLOCK)
            val start = (place % BLOCK).toInt()
            val copied = minOf(wanted - done, block.size - start)
            block.copyInto(buffer, done, start, start + copied)
            done += copied
        }
        return done
    }

    private fun block(number: Long): ByteArray {
        blocks[number]?.let { return it }
        return try {
            fetch(number)
        } catch (e: IOException) {
            close()
            fetch(number)
        }
    }

    private fun fetch(number: Long): ByteArray {
        val place = number * BLOCK
        val onTheWay = stream != null && place in at..<minOf(end, at + WORTH_READING_ON)
        if (!onTheWay) openAt(place)
        while (at < place) next()
        return next()
    }

    private fun openAt(place: Long) {
        part = if (place == at && at == end && part > 0) minOf(part * 2, LONGEST_PART) else FIRST_PART
        close()
        val count = minOf(part, size - place)
        val opened = open(place, count)
        if (opened.size != size || opened.length != count) {
            opened.close()
            throw IOException("The file changed while it was read")
        }
        stream = opened
        at = place
        end = place + count
    }

    private fun next(): ByteArray {
        val current = checkNotNull(stream)
        val block = ByteArray(minOf(BLOCK, size - at).toInt())
        var read = 0
        while (read < block.size) {
            val more = current.read(block, read, block.size - read)
            if (more < 0) throw EOFException()
            read += more
        }
        blocks[at / BLOCK] = block
        at += read
        return block
    }

    override fun close() {
        stream?.close()
        stream = null
    }

    companion object {
        private const val BLOCK = 128 * 1024L
        private const val BLOCKS_KEPT = 64
        private const val WORTH_READING_ON = 4 * BLOCK
        const val FIRST_PART = 2 * BLOCK
        private const val LONGEST_PART = 128 * BLOCK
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
