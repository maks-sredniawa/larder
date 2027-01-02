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
    private var content = Random(1).nextBytes(20_000_000)
    private var version = "1"
    private val opened = mutableListOf<Long>()
    private val streams = mutableListOf<Fake>()

    /** How many bytes each of the next streams gives before its connection goes away. */
    private val breaksAfter = ArrayDeque<Int>()

    private inner class Fake(
        from: Long,
        override val length: Long,
    ) : FileStream {
        private var at = from.toInt()
        private val end = at + length.toInt()
        private var left = breaksAfter.removeFirstOrNull() ?: Int.MAX_VALUE
        var closed = false
        override val size = content.size.toLong()
        override val version = this@SeekingReaderTest.version

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (at == end) return -1
            val count = minOf(length, end - at, left, 10_000)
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

    private fun reader() =
        SeekingReader(content.size.toLong(), version) { from, count ->
            opened += from
            Fake(from, minOf(count, content.size - from)).also { streams += it }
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

    private fun asked() = streams.sumOf { it.length }

    @Test
    fun `reading from start to end asks for every byte once, in a few parts`() {
        val reader = reader()
        for (from in content.indices step 100_000) expect(reader, from, 100_000)
        assertEquals(0, reader.part(content.size, 100).size)
        assertEquals(content.size.toLong(), asked())
        assertTrue("${opened.size} parts", opened.size <= 8)
    }

    @Test
    fun `an empty file asks for nothing`() {
        content = ByteArray(0)
        assertEquals(0, reader().part(0, 100).size)
        assertEquals(emptyList<Long>(), opened)
    }

    @Test
    fun `jumping about asks for little more than it reads`() {
        val reader = reader()
        val places = Random(3).let { random -> List(200) { random.nextInt(8_000_000) } }
        for (place in places) expect(reader, place, 4_000)
        assertTrue("${asked()} bytes", asked() <= 200 * 2 * SeekingReader.FIRST_PART)
    }

    @Test
    fun `what was just read is not asked for again`() {
        val reader = reader()
        expect(reader, 0, 1_000_000)
        val before = opened.size
        repeat(50) { expect(reader, 10_000 * it, 20_000) }
        assertEquals(before, opened.size)
    }

    @Test
    fun `a lost connection is picked up at the block it broke in`() {
        breaksAfter += listOf(150_000, 150_000)
        expect(reader(), 0, 400_000)
        assertEquals(listOf(0L, 131_072L, 262_144L), opened)
        assertTrue(streams.dropLast(1).all { it.closed })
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
        content = Random(2).nextBytes(19_999_999)
        assertThrows(IOException::class.java) { reader.part(10_000_000, 1_000) }
    }

    @Test
    fun `a new version of the same length is noticed too`() {
        val reader = reader()
        expect(reader, 0, 1_000)
        content = Random(2).nextBytes(content.size)
        version = "2"
        assertThrows(IOException::class.java) { reader.part(10_000_000, 1_000) }
    }
}
