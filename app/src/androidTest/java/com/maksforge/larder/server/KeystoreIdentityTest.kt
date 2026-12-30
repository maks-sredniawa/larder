package com.maksforge.larder.server

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maksforge.larder.demo.DemoServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** The one thing the JVM cannot show: a key that never leaves the Keystore can sign a TLS handshake. */
@RunWith(AndroidJUnit4::class)
class KeystoreIdentityTest {
    private val identities = KeystoreIdentities()

    @After
    fun clean() = identities.forget("test")

    @Test
    fun aKeystoreKeyProvesThePhoneToTheServer() {
        val identity = identities.create("test")
        val serverKey = HeldCertificate.Builder().build()
        PlainServer(serverKey).use { server ->
            val api = ServerApi(listOf("127.0.0.1:${server.port}"), serverKey.certificate.keyHash(), identity)
            assertEquals(PairingState.Waiting, runBlocking { api.pairingState() })
            assertEquals(setOf(identity.certificate.keyHash()), server.shownKeys.toSet())
        }
    }

    @Test
    fun anAnswerStillArrivingIsClosedOffTheMainThread() {
        val identity = identities.create("test")
        val serverKey = HeldCertificate.Builder().build()
        PlainServer(serverKey, slowBody = true).use { server ->
            val api = ServerApi(listOf("127.0.0.1:${server.port}"), serverKey.certificate.keyHash(), identity)
            val state = runBlocking(Dispatchers.Main) { api.pairingState() }
            assertEquals(PairingState.Waiting, state)
        }
    }

    @Test
    fun aPairingWithAnOpenConnectionIsAbandonedFromTheMainThread() {
        val serverKey = HeldCertificate.Builder().build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "abandoned-${System.nanoTime()}.preferences_pb")
        val book = ServerBook(PreferenceDataStoreFactory.create(scope = scope) { file })
        val servers =
            Servers(book, identities, scope, { _, _ -> }, DemoServer(File("unused"), "Demo") { }, endDemo = { })
        PlainServer(serverKey, keepOpen = true).use { server ->
            val link =
                PairingLink("PC", serverKey.certificate.keyHash(), "code", listOf("127.0.0.1:${server.port}"))
            val api = servers.startPairing("test", link)
            runBlocking { api.pairingState() }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { servers.abandonPairing("test", api) }
            runBlocking {
                withTimeout(5_000) { while (identities.find("test") != null || server.connected.get()) delay(20) }
            }
        }
        scope.cancel()
    }

    @Test
    fun aForgottenKeyIsGone() {
        identities.create("test")
        identities.forget("test")
        assertNull(identities.find("test"))
    }

    /** MockWebServer cannot do client certificates on Android 8, where its own handshake code fails. */
    private class PlainServer(
        key: HeldCertificate,
        private val keepOpen: Boolean = false,
        private val slowBody: Boolean = false,
    ) : AutoCloseable {
        val connected = AtomicBoolean()
        val shownKeys = CopyOnWriteArrayList<String>()
        private val socket =
            acceptAnyPhone(
                key,
            ).serverSocketFactory.createServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val port get() = socket.localPort

        init {
            socket.needClientAuth = true
            thread(isDaemon = true) {
                runCatching { while (true) answer(socket.accept() as SSLSocket) }
            }
        }

        private fun answer(connection: SSLSocket) =
            connection.use {
                shownKeys += (it.session.peerCertificates.first() as X509Certificate).keyHash()
                connected.set(true)
                val request = it.inputStream.bufferedReader()
                val body = """{"state":"waiting"}"""
                val ending = if (keepOpen) "" else "Connection: close\r\n"
                runCatching {
                    do {
                        if (request.readLine() == null) break
                        while (request.readLine().orEmpty().isNotEmpty()) Unit
                        it.outputStream.write(
                            "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\n$ending\r\n".toByteArray(),
                        )
                        it.outputStream.flush()
                        if (slowBody) Thread.sleep(200)
                        it.outputStream.write(body.toByteArray())
                        it.outputStream.flush()
                    } while (keepOpen)
                }
                connected.set(false)
            }

        override fun close() = socket.close()

        private fun acceptAnyPhone(key: HeldCertificate): SSLContext {
            val password = "x".toCharArray()
            val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
            store.setKeyEntry("server", key.keyPair.private, password, arrayOf(key.certificate))
            val keys =
                KeyManagerFactory
                    .getInstance(
                        KeyManagerFactory.getDefaultAlgorithm(),
                    ).apply { init(store, password) }
            return SSLContext.getInstance("TLS").apply { init(keys.keyManagers, arrayOf(TrustAll), null) }
        }
    }

    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(
            chain: Array<out X509Certificate>,
            authType: String,
        ) = Unit

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>,
            authType: String,
        ) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
