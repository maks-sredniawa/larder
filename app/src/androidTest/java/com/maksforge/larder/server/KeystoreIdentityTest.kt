package com.maksforge.larder.server

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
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
    fun aForgottenKeyIsGone() {
        identities.create("test")
        identities.forget("test")
        assertNull(identities.find("test"))
    }

    /** MockWebServer cannot do client certificates on Android 8, where its own handshake code fails. */
    private class PlainServer(
        key: HeldCertificate,
    ) : AutoCloseable {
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
                val request = it.inputStream.bufferedReader()
                while (request.readLine().orEmpty().isNotEmpty()) Unit
                val body = """{"state":"waiting"}"""
                it.outputStream.write(
                    "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
                )
                it.outputStream.flush()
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
