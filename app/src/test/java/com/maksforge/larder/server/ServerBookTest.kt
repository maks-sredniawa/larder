package com.maksforge.larder.server

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ServerBookTest {
    @get:Rule val folder = TemporaryFolder()

    private fun server(
        id: String,
        key: String,
    ) = PairedServer(id, "PC", key, listOf("h:1"))

    private fun TestScope.book() =
        ServerBook(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "s.preferences_pb") })

    @Test
    fun `pairing again replaces the old entry`() =
        runTest {
            val book = book()
            assertEquals(emptyList<String>(), book.add(server("one", "key")))
            book.add(server("two", "other"))
            assertEquals(listOf("one"), book.add(server("three", "key")))
            assertEquals(listOf("two", "three"), book.servers.first().map { it.id })
            book.remove("two")
            assertEquals(listOf("three"), book.servers.first().map { it.id })
        }

    @Test
    fun `sharing starts at the server last shared to`() =
        runTest {
            val book = book()
            assertEquals(null, book.shareTarget.first())
            book.add(server("one", "a"))
            book.add(server("two", "b"))
            assertEquals("two", book.shareTarget.first()?.id)
            book.rememberShare("one", listOf("Photos", "2026"))
            assertEquals("one", book.shareTarget.first()?.id)
            assertEquals(listOf("Photos", "2026"), book.shareTarget.first()?.lastShareFolder)
            assertEquals("two", book.current.first()?.id)
        }

    @Test
    fun `sharing falls back to the current server and then to any`() =
        runTest {
            val book = book()
            for (id in listOf("one", "two", "three")) book.add(server(id, id))
            book.rememberShare("three", listOf("Photos"))
            book.choose("two")
            book.remove("three")
            assertEquals("two", book.shareTarget.first()?.id)
            assertEquals(emptyList<String>(), book.shareTarget.first()?.lastShareFolder)
            book.remove("two")
            assertEquals("one", book.shareTarget.first()?.id)
        }

    @Test
    fun `pairing again keeps the folder shared to`() =
        runTest {
            val book = book()
            book.add(server("one", "key"))
            book.rememberShare("one", listOf("Photos"))
            book.add(server("two", "key"))
            assertEquals("two", book.shareTarget.first()?.id)
            assertEquals(listOf("Photos"), book.shareTarget.first()?.lastShareFolder)
        }

    @Test
    fun `one unreadable entry does not lose the rest`() {
        val good = """{"id":"a","name":"PC","keyHash":"k","addresses":["h:1"],"later":true}"""
        assertEquals(listOf("a"), ServerBook.decode("""[{"id":1},$good]""").map { it.id })
        assertEquals(emptyList<PairedServer>(), ServerBook.decode("nonsense"))
    }
}
