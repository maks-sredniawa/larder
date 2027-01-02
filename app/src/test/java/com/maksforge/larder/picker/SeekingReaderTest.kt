package com.maksforge.larder.picker

import com.maksforge.larder.server.FileStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class SeekingReaderTest {
    private var content = Random(1).nextBytes(3_000_000)
    private val opened = mutableListOf<Long>()
    private val streams = mutableListOf<Fake>()

    /** How many bytes the next stream gives before its connection goes away. */
    private var breaksAfter = ArrayDeque<Int>()

    private inner class Fake(
        from: Long,
    ) : FileStream {
        private var at = from.toInt()
        private var left = breaksAfter.removeFirstOrNull() ?: Int.MAX_VALUE
        var closed = false
        override val length = content.size - from

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (at == content.size) return -1
            val count = minOf(length, content.size - at, left, 10_000)
            if (count == 0) throw IOException("gone")
            content.copyInto(buffer, offset, at, at + count)
            at += count
            left -= count
            return count
        }

        override fun close() {
            closed = true
        }
    }

    private fun stream(from: Long) = Fake(from).also { streams += it }

    private fun reader() =
        SeekingReader(content.size.toLong(), stream(0)) { from ->
            opened += from
            stream(from)
        }

    private fun SeekingReader.part(
        from: Int,
        count: Int,
    ): ByteArray {
        val buffer = ByteArray(count)
        return buffer.copyOf(read(from.toLong(), buffer, count))
    }

    private fun expect(
        reader: SeekingReader,
        from: Int,
        count: Int,
    ) = assertArrayEquals(content.copyOfRange(from, minOf(from + count, content.size)), reader.part(from, count))

    @Test
    fun `reading from start to end asks once`() {
        val reader = reader()
        for (from in content.indices step 131_072) expect(reader, from, 131_072)
        assertEquals(0, reader.part(content.size, 100).size)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    fun `a short jump ahead reads on, and a long one or one back asks again`() {
        val reader = reader()
        expect(reader, 0, 1_000)
        expect(reader, 200_000, 1_000)
        assertEquals(emptyList<Long>(), opened)
        expect(reader, 2_900_000, 200_000)
        expect(reader, 50, 1_000)
        assertEquals(listOf(2_900_000L, 50L), opened)
        assertTrue(streams.dropLast(1).all { it.closed })
    }

    @Test
    fun `a lost connection is picked up where it stopped`() {
        breaksAfter += listOf(150_000, 150_000)
        expect(reader(), 0, 400_000)
        assertEquals(listOf(150_000L, 300_000L), opened)
    }

    @Test
    fun `a server that stays away ends the read`() {
        breaksAfter += listOf(1_000, 0, 0, 0)
        assertThrows(IOException::class.java) { reader().part(0, 5_000) }
    }

    @Test
    fun `two versions of a file are never mixed`() {
        val reader = reader()
        expect(reader, 0, 1_000)
        content = Random(2).nextBytes(2_999_999)
        assertThrows(IOException::class.java) { reader.part(2_000_000, 1_000) }
    }
}
