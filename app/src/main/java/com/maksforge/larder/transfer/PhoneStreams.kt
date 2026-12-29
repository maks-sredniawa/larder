package com.maksforge.larder.transfer

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The phone's side of a transfer failed, not the server. */
class PhoneFileException(
    cause: Exception,
) : IOException(cause)

/** A document provider may throw anything, and OkHttp lets only an [IOException] fail one request. */
internal inline fun <T> onPhone(action: () -> T): T =
    try {
        action()
    } catch (e: PhoneFileException) {
        throw e
    } catch (e: Exception) {
        throw PhoneFileException(e)
    }

internal class PhoneInput(
    private val source: InputStream,
    private val size: Long,
) : InputStream() {
    private var done = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        onPhone {
            val read = source.read(buffer, offset, length)
            if (read > 0) done += read
            if (done > size || (read < 0 && done < size)) throw IOException("The file changed since it was picked")
            read
        }

    override fun skip(count: Long): Long = onPhone { source.skip(count).also { done += it } }

    override fun close() = onPhone { source.close() }
}

internal class PhoneOutput(
    private val target: OutputStream,
) : OutputStream() {
    override fun write(byte: Int) = onPhone { target.write(byte) }

    override fun write(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ) = onPhone { target.write(buffer, offset, length) }

    override fun flush() = onPhone { target.flush() }

    override fun close() = onPhone { target.close() }
}
