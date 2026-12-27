package com.maksforge.larder.server

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerBookTest {
    @get:Rule val folder = TemporaryFolder()

    private fun server(
        id: String,
        key: String,
    ) = PairedServer(id, "PC", key, listOf("h:1"))

    @Test
    fun `pairing again replaces the old entry`() =
        runTest {
            val file = folder.newFile("servers.preferences_pb").also { it.delete() }
            val book = ServerBook(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
            assertEquals(emptyList<String>(), book.add(server("one", "key")))
            book.add(server("two", "other"))
            assertEquals(listOf("one"), book.add(server("three", "key")))
            assertEquals(listOf("two", "three"), book.servers.first().map { it.id })
            book.remove("two")
            assertEquals(listOf("three"), book.servers.first().map { it.id })
        }

    @Test
    fun `one unreadable entry does not lose the rest`() {
        val good = """{"id":"a","name":"PC","keyHash":"k","addresses":["h:1"],"later":true}"""
        assertEquals(listOf("a"), ServerBook.decode("""[{"id":1},$good]""").map { it.id })
        assertEquals(emptyList<PairedServer>(), ServerBook.decode("nonsense"))
    }
}
