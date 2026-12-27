package com.maksforge.larder.server

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServersTest {
    @get:Rule val folder = TemporaryFolder()

    private val identities = FakeIdentities()
    private val replaced = mutableListOf<Pair<List<String>, String>>()

    private fun TestScope.servers(): Servers {
        val file = folder.newFile("servers.preferences_pb").also { it.delete() }
        val book = ServerBook(PreferenceDataStoreFactory.create(scope = backgroundScope) { file })
        return Servers(book, identities, backgroundScope) { old, new -> replaced += old to new }
    }

    private suspend fun Servers.pair(
        id: String,
        key: String,
    ) = finishPairing(
        PairedServer(id, "PC", key, listOf("h:1")),
        startPairing(id, PairingLink("PC", key, "code", listOf("h:1"))),
    )

    @Test
    fun `pairing again hands over what belonged to the old id`() =
        runTest {
            val servers = servers()
            servers.pair("one", "key")
            assertEquals(emptyList<Any>(), replaced)
            servers.pair("two", "key")
            assertEquals(listOf(listOf("one") to "two"), replaced)
            assertEquals(setOf("two"), identities.known.keys)
        }

    @Test
    fun `a newly paired server opens at its top folder`() =
        runTest {
            val servers = servers()
            servers.pair("one", "key")
            servers.openFolder.value = listOf("Photos")
            servers.pair("two", "other")
            assertEquals(emptyList<String>(), servers.openFolder.value)
            assertEquals(
                "two",
                servers.book.current
                    .first()
                    ?.id,
            )
        }
}

class FakeIdentities : PhoneIdentities {
    val known = mutableMapOf<String, PhoneIdentity>()

    override fun create(serverId: String): PhoneIdentity {
        val key = HeldCertificate.Builder().build()
        return PhoneIdentity(key.keyPair.private, key.certificate).also { known[serverId] = it }
    }

    override fun find(serverId: String) = known[serverId]

    override fun forget(serverId: String) {
        known.remove(serverId)
    }
}
