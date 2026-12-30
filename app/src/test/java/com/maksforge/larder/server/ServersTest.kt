package com.maksforge.larder.server

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.demo.DemoServer
import com.maksforge.larder.demo.demoEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

class ServersTest {
    @get:Rule val folder = TemporaryFolder()

    private val identities = FakeIdentities()
    private val replaced = mutableListOf<Pair<List<String>, String>>()

    private fun servers(scope: CoroutineScope): Servers {
        val file = folder.newFile("servers.preferences_pb").also { it.delete() }
        val book = ServerBook(PreferenceDataStoreFactory.create(scope = scope) { file })
        val demo = DemoServer(folder.newFolder(), "Demo") { }
        lateinit var servers: Servers
        servers =
            Servers(
                book,
                identities,
                scope,
                onReplaced = { old, new -> replaced += old to new },
                demo = demo,
                endDemo = { servers.remove(DEMO_ID) },
            )
        return servers
    }

    private suspend fun Servers.pair(
        id: String,
        key: String,
        address: String = "h:1",
    ) = finishPairing(
        PairedServer(id, "PC", key, listOf(address)),
        startPairing(id, PairingLink("PC", key, "code", listOf(address))),
    )

    @Test
    fun `pairing again hands over what belonged to the old id`() =
        runTest {
            val servers = servers(backgroundScope)
            servers.pair("one", "key")
            assertEquals(emptyList<Any>(), replaced)
            servers.pair("two", "key")
            assertEquals(listOf(listOf("one") to "two"), replaced)
            assertEquals(setOf("two"), identities.known.keys)
        }

    @Test
    fun `a newly paired server opens at its top folder`() =
        runTest {
            val servers = servers(backgroundScope)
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

    @Test
    fun `the demo ends when a server is paired, and not before`() =
        runTest {
            val servers = servers(backgroundScope)
            servers.startDemo(demoEntry("Demo", "Phone"))
            val abandoned = servers.startPairing("one", PairingLink("PC", "key", "code", listOf("h:1")))
            servers.abandonPairing("one", abandoned)
            assertEquals(
                listOf(DEMO_ID),
                servers.book.servers
                    .first()
                    .map { it.id },
            )
            servers.pair("two", "key")
            assertEquals(
                listOf("two"),
                servers.book.servers
                    .first()
                    .map { it.id },
            )
            assertEquals(emptyList<Any>(), replaced)
        }

    private val realTime = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun stop() = realTime.cancel()

    @Test
    fun `a removed server first hears which uploads to forget`() {
        val key = HeldCertificate.Builder().build()
        val forgotten = CopyOnWriteArrayList<String>()
        MockWebServer().use { server ->
            server.useHttps(
                HandshakeCertificates
                    .Builder()
                    .heldCertificate(key)
                    .build()
                    .sslSocketFactory(),
            )
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.method == "DELETE") {
                            Thread.sleep(300)
                            forgotten += request.url.pathSegments.last()
                        }
                        return MockResponse()
                    }
                }
            server.start()
            runBlocking {
                val servers = servers(realTime)
                servers.pair("one", key.certificate.keyHash(), "127.0.0.1:${server.port}")
                listOf("a", "b").forEach { servers.forgetUpload("one", it) }
                servers.remove("one")
                assertEquals(setOf("a", "b"), forgotten.toSet())
                assertEquals(emptyList<PairedServer>(), servers.book.servers.first())
            }
        }
    }

    @Test
    fun `a silent server does not hold up its removal`() {
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { silent ->
            runBlocking {
                val servers = servers(realTime)
                servers.pair("one", "key", "127.0.0.1:${silent.localPort}")
                servers.forgetUpload("one", "a")
                withTimeout(6_000) { servers.remove("one") }
                assertEquals(emptyList<PairedServer>(), servers.book.servers.first())
            }
        }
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
