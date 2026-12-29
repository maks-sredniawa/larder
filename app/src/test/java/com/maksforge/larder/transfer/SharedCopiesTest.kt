package com.maksforge.larder.transfer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI

class SharedCopiesTest {
    @get:Rule val temp = TemporaryFolder()

    private val folder by lazy { File(temp.root, "shared files") }

    private fun copies(wanted: List<String> = emptyList()) =
        SharedCopies(folder, CoroutineScope(Dispatchers.IO)) { wanted }

    @Test
    fun `keeps a whole copy until it is discarded`() =
        runBlocking {
            val copies = copies()
            var copied = 0
            val uri = copies.keep({ "jam".byteInputStream() }) { copied += it }
            assertEquals("jam", File(URI(uri)).readText())
            assertEquals(3, copied)
            copies.discard(uri)
            assertEquals(0, folder.list()!!.size)
        }

    @Test
    fun `a copy cut short leaves nothing`() =
        runBlocking {
            val torn =
                object : InputStream() {
                    var left = 5

                    override fun read() = if (left-- > 0) 1 else throw IOException("gone")
                }
            assertTrue(runCatching { copies().keep({ torn }) {} }.isFailure)
            assertEquals(0, folder.list()!!.size)
        }

    @Test
    fun `leaving at the very end of a copy leaves nothing`() =
        runBlocking {
            val sharing = Job()
            val content =
                object : ByteArrayInputStream("jam".toByteArray()) {
                    override fun close() = sharing.cancel()
                }
            val copies = copies()
            launch(sharing) { copies.keep({ content }) {} }.join()
            assertEquals(0, folder.list()!!.size)
        }

    @Test
    fun `starting again removes only what no transfer waits for`() =
        runBlocking {
            val first = copies()
            val wanted = first.keep({ "wanted".byteInputStream() }) {}
            first.keep({ "left behind".byteInputStream() }) {}
            val fresh = copies(listOf(wanted)).keep({ "new".byteInputStream() }) {}
            assertEquals(setOf(wanted, fresh).map { File(URI(it)) }.toSet(), folder.listFiles()!!.toSet())
        }

    @Test
    fun `never deletes a file that is not its own`() =
        runBlocking {
            val photo = temp.newFile("photo.jpg")
            copies().discard(photo.toURI().toString())
            copies().discard("content://media/1")
            assertTrue(photo.exists())
        }
}
