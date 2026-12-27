package com.maksforge.larder.server

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream

class ServerApiTest {
    private val serverKey = HeldCertificate.Builder().commonName("larder-server").build()
    private val phoneKey = HeldCertificate.Builder().commonName("phone").build()
    private val phone = PhoneIdentity(phoneKey.keyPair.private, phoneKey.certificate)
    private val server = MockWebServer()
    private val address get() = "127.0.0.1:${server.port}"

    @Before
    fun start() {
        val tls =
            HandshakeCertificates
                .Builder()
                .heldCertificate(serverKey)
                .addTrustedCertificate(phoneKey.certificate)
                .build()
        server.useHttps(tls.sslSocketFactory())
        server.requireClientAuth()
        server.start()
    }

    @After
    fun stop() = server.close()

    private fun api(
        addresses: List<String> = listOf(address),
        keyHash: String = serverKey.certificate.keyHash(),
    ) = ServerApi(addresses, keyHash, phone)

    private fun answer(
        body: String = "",
        code: Int = 200,
    ) = server.enqueue(
        MockResponse
            .Builder()
            .code(code)
            .body(body)
            .build(),
    )

    @Test
    fun `shows its own key and names files exactly`() =
        runBlocking {
            answer()
            answer("""{"entries":[{"name":"a","folder":false,"size":3,"modified":5,"later":1}]}""")
            assertEquals(listOf(RemoteEntry("a", false, 3, 5)), api().list(listOf("Zdjęcia #1", "50%/x")))
            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("/v1/folders/Zdj%C4%99cia%20%231/50%25%2Fx", request.url.encodedPath)
            val shown = request.handshake!!.peerCertificates.single() as java.security.cert.X509Certificate
            assertEquals(phoneKey.certificate.keyHash(), shown.keyHash())
        }

    @Test
    fun `lists the top folder`() =
        runBlocking {
            answer()
            answer("""{"entries":[]}""")
            api().list(emptyList())
            server.takeRequest()
            assertEquals("/v1/folders/", server.takeRequest().url.encodedPath)
        }

    @Test
    fun `refuses a server with another key`() {
        val stranger =
            HeldCertificate
                .Builder()
                .build()
                .certificate
                .keyHash()
        assertThrows(ServerUnreachable::class.java) { runBlocking { api(keyHash = stranger).status() } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `finds the address that works`() =
        runBlocking {
            answer()
            answer("""{"name":"Home PC","freeBytes":1,"totalBytes":2}""")
            assertEquals("Home PC", api(listOf("127.0.0.1:1", address)).status().name)
        }

    @Test
    fun `says why the server refused`() {
        answer()
        answer("""{"error":"exists","message":"taken"}""", 409)
        val refusal =
            assertThrows(ServerRefusal::class.java) {
                runBlocking { api().upload(listOf("a"), 1, null, { "x".byteInputStream() }) { } }
            }
        assertEquals("exists", refusal.code)
    }

    @Test
    fun `sends and fetches the bytes`() =
        runBlocking {
            val api = api()
            answer()
            answer("""{"name":"a.txt","folder":false,"size":5,"modified":7}""", 201)
            answer("hello")
            var sent = 0L
            api.upload(listOf("a.txt"), 5, 7, { "hello".byteInputStream() }) { sent = it }
            server.takeRequest()
            val request = server.takeRequest()
            assertEquals("hello", request.body!!.utf8())
            assertEquals("7", request.headers["Larder-Modified"])
            assertEquals(5L, sent)
            val fetched = ByteArrayOutputStream()
            api.download(listOf("a.txt"), fetched) { _, _ -> }
            assertEquals("hello", fetched.toString())
        }
}
