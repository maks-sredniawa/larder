package com.maksforge.larder.demo

import com.maksforge.larder.backup.Photo
import com.maksforge.larder.server.ServerRefusal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

class DemoServerTest {
    @get:Rule val temporary = TemporaryFolder()

    private lateinit var home: File
    private lateinit var demo: DemoServer

    @Before
    fun start() {
        home = File(temporary.root, "demo")
        demo =
            DemoServer(home, "Demo") { files ->
                File(files, "Photos").mkdir()
                File(files, "b.txt").writeText("sample")
                File(files, "A.txt").writeText("first")
            }
        runBlocking { demo.start() }
    }

    private fun send(
        path: List<String>,
        text: String,
        size: Long = text.length.toLong(),
        source: () -> InputStream = { text.byteInputStream() },
    ) = runBlocking { demo.upload("id", path, size, 5_000, begun = false, source) { } }

    private fun refusal(action: suspend () -> Unit) =
        assertThrows(ServerRefusal::class.java) { runBlocking { action() } }.code

    private fun names(vararg folder: String) = runBlocking { demo.list(folder.toList()).map { it.name } }

    private fun incoming() = File(home, "incoming").list().orEmpty().toList()

    @Test
    fun `folders come first, then files whatever the case of their names`() =
        assertEquals(listOf("Photos", "A.txt", "b.txt"), names())

    @Test
    fun `an upload lands with its time and content`() {
        val saved = send(listOf("Photos", "new.txt"), "hello")
        assertEquals(5L to 5_000L, saved.size to saved.modified)
        val out = ByteArrayOutputStream()
        runBlocking { demo.download(listOf("Photos", "new.txt"), out) { _, _ -> } }
        assertEquals("hello", out.toString())
    }

    @Test
    fun `an upload never replaces a file`() {
        assertEquals("exists", refusal { send(listOf("b.txt"), "other") })
        assertEquals("sample", File(home, "files/b.txt").readText())
    }

    @Test
    fun `a name taken while the upload runs is not replaced either`() {
        val racing = {
            File(home, "files/new.txt").writeText("theirs")
            "mine".byteInputStream()
        }
        assertEquals("exists", refusal { send(listOf("new.txt"), "mine", source = racing) })
        assertEquals("theirs", File(home, "files/new.txt").readText())
        assertEquals(emptyList<String>(), incoming())
    }

    @Test
    fun `an upload that breaks leaves nothing behind`() {
        val broken =
            object : InputStream() {
                override fun read(): Int = throw IOException("gone")
            }
        assertThrows(IOException::class.java) { send(listOf("new.txt"), "hello", source = { broken }) }
        assertEquals("short-upload", refusal { send(listOf("new.txt"), "hello", size = 9) })
        assertEquals(listOf("Photos", "A.txt", "b.txt"), names())
        assertEquals(emptyList<String>(), incoming())
    }

    @Test
    fun `cancelling deletes what a killed app left of an upload`() {
        val part = File(home, "incoming/id").apply { parentFile?.mkdirs() }.apply { writeText("half") }
        runBlocking { demo.forgetUpload("id") }
        assertFalse(part.exists())
    }

    @Test
    fun `nothing outside the demo can be reached`() {
        File(temporary.root, "secret").writeText("x")
        for (path in listOf(listOf("..", "secret"), listOf("../secret"), listOf(""), listOf("."))) {
            assertEquals("bad-path", refusal { demo.open(path, 0) })
        }
    }

    @Test
    fun `a file opens from the middle`() {
        val rest =
            runBlocking { demo.open(listOf("b.txt"), 2) }.use { stream ->
                assertEquals(4L, stream.length)
                ByteArray(8).let { String(it, 0, stream.read(it, 0, 8)) }
            }
        assertEquals("mple", rest)
    }

    @Test
    fun `a part of a file ends where it was asked to`() {
        runBlocking { demo.open(listOf("b.txt"), 2, count = 3) }.use { stream ->
            assertEquals(3L, stream.length)
            assertEquals(6L, stream.size)
            val buffer = ByteArray(8)
            assertEquals("mpl", String(buffer, 0, stream.read(buffer, 0, 8)))
            assertEquals(-1, stream.read(buffer, 0, 8))
        }
    }

    @Test
    fun `leaving deletes everything, and the next demo starts afresh`() {
        send(listOf("new.txt"), "hello")
        runBlocking { demo.wipe() }
        assertFalse(home.exists())
        runBlocking { demo.start() }
        assertEquals(listOf("Photos", "A.txt", "b.txt"), names())
    }

    private fun photo(
        name: String,
        size: Long,
    ) = Photo(uri = name, name = name, size = size, modified = 0, taken = 0)

    @Test
    fun `backup takes the newest that fit, and stops there`() {
        val photos = listOf(photo("new", 40), photo("huge", 90), photo("mid", 30), photo("old", 30), photo("tiny", 5))
        val first = fitInDemo(photos, had = { false }, spent = 0, limit = 100)
        assertEquals(listOf("new", "mid", "old"), first.map { it.name })
        val had = first.toSet()
        assertEquals(first, fitInDemo(photos, had::contains, spent = 100, limit = 100))
        val elsewhere = listOf(photo("other album", 20))
        assertEquals(emptyList<Photo>(), fitInDemo(elsewhere, had::contains, spent = 100, limit = 100))
    }
}
