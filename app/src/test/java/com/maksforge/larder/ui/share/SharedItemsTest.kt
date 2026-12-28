package com.maksforge.larder.ui.share

import com.maksforge.larder.transfer.TransferRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedItemsTest {
    @Test
    fun `reads only files that other apps offer`() {
        val own = "com.maksforge.larder"
        assertTrue(mayRead("content", "media", own))
        assertTrue(mayRead("content", "10@media", own))
        assertFalse(mayRead("file", null, own))
        assertFalse(mayRead("content", null, own))
        assertFalse(mayRead("content", "com.maksforge.larder.files", own))
        assertFalse(mayRead("content", "0@com.maksforge.larder.files", own))
    }

    @Test
    fun `a shared text gets a name every server can store`() {
        assertEquals("a b c d.txt", textFileName("a/b:c?\nd", "Shared text"))
        assertEquals("Shared text.txt", textFileName(null, "Shared text"))
        assertEquals("Shared text.txt", textFileName(" ../.. ", "Shared text"))
        assertEquals(84, textFileName("x".repeat(500), "Shared text").length)
    }

    @Test
    fun `files with one name do not collide`() {
        assertEquals(
            listOf("a.jpg", "A (2).jpg", "a (3).jpg", "b.jpg"),
            TransferRunner.distinctNames(listOf("a.jpg", "A.jpg", "a.jpg", "b.jpg")),
        )
    }

    @Test
    fun `keeps spare room on the phone`() {
        assertEquals(0L, missingRoom(1_000, 200_001_000))
        assertEquals(1L, missingRoom(1_001, 200_001_000))
        assertEquals(200_000_000L, missingRoom(0, 0))
    }

    @Test
    fun `rounds the space to free up to two digits and never down`() {
        assertEquals(31_000_000L, roundedUp(30_053_000))
        assertEquals(1_400_000_000L, roundedUp(1_310_000_000))
        assertEquals(1_300_000_000L, roundedUp(1_300_000_000))
        assertEquals(100L, roundedUp(100))
        assertEquals(7L, roundedUp(7))
    }

    @Test
    fun `one unknown size makes the total unknown`() {
        assertEquals(3L, totalSize(listOf(1, 2)))
        assertEquals(null, totalSize(listOf(1, -1)))
    }
}
