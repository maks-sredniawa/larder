package com.maksforge.larder.server

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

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
        patience: Patience = Patience(),
    ) = ServerApi(addresses, keyHash, phone, patience)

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

    /** One address in front of the server that can be switched off, as home Wi-Fi is on the way out. */
    private inner class Doorway : AutoCloseable {
        private val door = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        private val open = CopyOnWriteArrayList<Socket>()

        @Volatile private var silent = false

        @Volatile private var bytesLeft = Long.MAX_VALUE
        val address = "127.0.0.1:${door.localPort}"

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val phone = door.accept()
                        val inside = Socket("127.0.0.1", server.port)
                        open += listOf(phone, inside)
                        thread(isDaemon = true) { runCatching { pass(phone, inside) } }
                        thread(isDaemon = true) { runCatching { pass(inside, phone) } }
                    }
                }
            }
        }

        private fun pass(
            from: Socket,
            to: Socket,
        ) {
            val buffer = ByteArray(1024)
            while (true) {
                val read = from.inputStream.read(buffer)
                if (read < 0) return
                bytesLeft -= read
                if (bytesLeft < 0) silent = true
                if (!silent) to.outputStream.write(buffer, 0, read)
            }
        }

        /** Keeps every connection open and answers nothing, as an address does once its network is gone. */
        fun fallSilent(after: Long = 0) {
            bytesLeft = after
        }

        override fun close() {
            door.close()
            open.forEach { it.close() }
        }
    }

    private val status = """{"name":"Home PC","freeBytes":1,"totalBytes":2}"""
    private val saved = """{"name":"a","folder":false,"size":1,"modified":1}"""

    @Test
    fun `a dead remembered address does not fail the request when another works`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address))
        server.dispatcher = onlyThrough(doorway)
        assertEquals("Home PC", runBlocking { api.status() }.name)
        doorway.close()
        server.dispatcher = everyWay
        assertEquals("Home PC", runBlocking { api.status() }.name)
        assertEquals("a", runBlocking { api.upload(listOf("a"), 1, null, { "x".byteInputStream() }) { } }.name)
    }

    @Test
    fun `an upload whose address died before it began goes to the one that works`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address))
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        doorway.close()
        server.dispatcher = everyWay
        runBlocking { api.upload(listOf("a"), 1, null, { "x".byteInputStream() }) { } }
        assertEquals(1, uploads.get())
    }

    @Test
    fun `an upload that may have arrived is not sent again`() {
        server.protocols = listOf(Protocol.HTTP_1_1)
        val api = api()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if ("folders" in request.url.pathSegments) return reply("""{"entries":[$saved]}""")
                    if ("uploads" in request.url.pathSegments) return nothingKept
                    if (request.method != "PUT") return reply(status)
                    uploads.incrementAndGet()
                    return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                }
            }
        runBlocking { api.status() }
        val arrived = runBlocking { api.upload(listOf("a"), 1, 1, { "x".byteInputStream() }) { } }
        assertEquals("a", arrived.name)
        assertEquals(1, uploads.get())
        val taken =
            assertThrows(ServerRefusal::class.java) {
                runBlocking { api.upload(listOf("a"), 1, 2, { "x".byteInputStream() }) { } }
            }
        assertEquals("exists", taken.code)
    }

    private val hasty = Patience(quietMs = 200, probeMs = 500, trustedMs = 60_000)

    @Test
    fun `a remembered address that falls silent is left for one that answers`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address), patience = hasty)
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        doorway.fallSilent()
        server.dispatcher = everyWay
        assertEquals("Home PC", runBlocking { withTimeout(5_000) { api.status() } }.name)
    }

    @Test
    fun `an address not heard from lately is checked before an upload starts`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address), patience = Patience(trustedMs = 0))
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        doorway.fallSilent()
        server.dispatcher = everyWay
        runBlocking { withTimeout(3_000) { api.upload(listOf("a"), 1, 1, { "x".byteInputStream() }) { } } }
        assertEquals(1, uploads.get())
    }

    @Test
    fun `an upload caught halfway by a silent address is sent through the other`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address), patience = hasty)
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        doorway.fallSilent(after = 20_000)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if ("folders" in
                        request.url.pathSegments
                    ) {
                        reply("""{"entries":[]}""")
                    } else {
                        everyWay.dispatch(request)
                    }
            }
        val content = ByteArray(8 shl 20)
        runBlocking {
            withTimeout(10_000) { api.upload(listOf("a"), content.size.toLong(), 1, { content.inputStream() }) { } }
        }
        assertEquals(1, uploads.get())
    }

    @Test
    fun `a download caught halfway carries on through the other address`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address), patience = hasty)
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        val content = "0123456789".repeat(100_000)
        val ranges = CopyOnWriteArrayList<String?>()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if ("files" !in request.url.pathSegments) return reply(status)
                    val from = request.headers["Range"]?.removeSurrounding("bytes=", "-")?.toInt() ?: 0
                    ranges += request.headers["If-Range"]
                    return reply(content.drop(from))
                        .newBuilder()
                        .code(if (from > 0) 206 else 200)
                        .setHeader("ETag", "\"one\"")
                        .build()
                }
            }
        doorway.fallSilent(after = 200_000)
        val fetched = ByteArrayOutputStream()
        runBlocking { withTimeout(10_000) { api.download(listOf("a"), fetched) { _, _ -> } } }
        assertEquals(content, fetched.toString())
        assertEquals(listOf(null, "\"one\""), ranges)
    }

    @Test
    fun `a file opens from any point`() =
        runBlocking {
            answer()
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(206)
                    .body("llo")
                    .build(),
            )
            api().open(listOf("Films", "a.mp4"), from = 2).use {
                assertEquals(3, it.length)
                val buffer = ByteArray(8)
                assertEquals("llo", String(buffer, 0, it.read(buffer, 0, 8)))
            }
            server.takeRequest()
            assertEquals("bytes=2-", server.takeRequest().headers["Range"])
        }

    @Test
    fun `a part of a file is asked for by its first and last byte, and tells the size of the whole`() =
        runBlocking {
            answer()
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(206)
                    .addHeader("Content-Range", "bytes 0-1/5")
                    .body("he")
                    .build(),
            )
            api().open(listOf("a"), from = 0, count = 2).use {
                assertEquals(2, it.length)
                assertEquals(5, it.size)
            }
            server.takeRequest()
            assertEquals("bytes=0-1", server.takeRequest().headers["Range"])
        }

    @Test
    fun `a server that ignores the range is not read as if it had not`() {
        answer()
        answer("hello")
        assertThrows(IOException::class.java) { runBlocking { api().open(listOf("a"), from = 2) } }
    }

    @Test
    fun `a file that stops on a silent address opens again through the other`() {
        val doorway = Doorway()
        val api = api(listOf(doorway.address, address), patience = hasty)
        server.dispatcher = onlyThrough(doorway)
        runBlocking { api.status() }
        val content = "0123456789".repeat(100_000)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if ("files" !in request.url.pathSegments) return reply(status)
                    val from = request.headers["Range"]?.removeSurrounding("bytes=", "-")?.toInt() ?: 0
                    return reply(content.drop(from)).newBuilder().code(if (from > 0) 206 else 200).build()
                }
            }
        doorway.fallSilent(after = 200_000)
        val fetched = ByteArrayOutputStream()

        fun RemoteStream.readAll() =
            use {
                val buffer = ByteArray(10_000)
                while (true) {
                    val read = it.read(buffer, 0, buffer.size)
                    if (read < 0) break
                    fetched.write(buffer, 0, read)
                }
            }
        runBlocking {
            withTimeout(10_000) {
                assertThrows(IOException::class.java) { runBlocking { api.open(listOf("a"), 0) }.readAll() }
                api.open(listOf("a"), fetched.size().toLong()).readAll()
            }
        }
        assertEquals(content, fetched.toString())
    }

    @Test
    fun `a slow server is not mistaken for a silent address`() {
        val api = api(patience = hasty)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method != "PUT") return reply(status)
                    uploads.incrementAndGet()
                    return reply(saved).newBuilder().headersDelay(2, TimeUnit.SECONDS).build()
                }
            }
        runBlocking { api.upload(listOf("a"), 1, 1, { "x".byteInputStream() }) { } }
        assertEquals(1, uploads.get())
    }

    private val uploads = AtomicInteger()

    private val nothingKept =
        MockResponse
            .Builder()
            .code(404)
            .body("""{"error":"not-found","message":""}""")
            .build()

    private suspend fun ServerApi.upload(
        path: List<String>,
        size: Long,
        modified: Long?,
        open: () -> InputStream,
        onProgress: (Long) -> Unit,
    ) = upload("id", path, size, modified, false, open, onProgress)

    /** Answers an upload that began earlier, of which the server kept [kept], and returns the request that sends it. */
    private fun carryOn(
        content: String,
        kept: String,
    ): RecordedRequest {
        val digest = kept.encodeUtf8().sha256().hex()
        var sent: RecordedRequest? = null
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    when {
                        "uploads" in request.url.pathSegments ->
                            reply("""{"received":${kept.length},"sha256":"$digest"}""")
                        "folders" in request.url.pathSegments -> reply("""{"entries":[]}""")
                        request.method == "PUT" -> reply(saved).also { sent = request }
                        else -> reply(status)
                    }
            }
        val progress = mutableListOf<Long>()
        runBlocking {
            api().upload("id", listOf("a"), content.length.toLong(), 1, true, { content.byteInputStream() }) {
                progress += it
            }
        }
        val request = checkNotNull(sent)
        assertEquals("id", request.headers["Larder-Upload"])
        assertEquals(request.headers["Larder-From"]?.toLong(), progress.first())
        assertEquals(content.length.toLong(), progress.last())
        return request
    }

    @Test
    fun `an upload cut off earlier sends only what the server does not have`() {
        val request = carryOn("hello larder", kept = "hello ")
        assertEquals("6" to "larder", request.headers["Larder-From"] to request.body?.utf8())
        assertEquals("", carryOn("hello", kept = "hello").body?.utf8().orEmpty())
    }

    @Test
    fun `a file that changed since the upload was cut is sent from its start`() {
        val request = carryOn("jello larder", kept = "hello ")
        assertEquals("0" to "jello larder", request.headers["Larder-From"] to request.body?.utf8())
        assertEquals("0", carryOn("he", kept = "hello").headers["Larder-From"])
    }

    private val sentFrom = CopyOnWriteArrayList<String?>()

    /** Cuts the first [cuts] tries. [keptAfter] says how many bytes the server has once that many tries were made. */
    private fun uploadThroughCuts(
        cuts: Int,
        keptAfter: (tries: Int) -> Int,
    ) = runBlocking {
        val content = "hello larder"
        server.protocols = listOf(Protocol.HTTP_1_1)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if ("folders" in request.url.pathSegments) return reply("""{"entries":[]}""")
                    if ("uploads" in request.url.pathSegments) {
                        val kept = content.take(keptAfter(sentFrom.size))
                        return reply("""{"received":${kept.length},"sha256":"${kept.encodeUtf8().sha256().hex()}"}""")
                    }
                    if (request.method != "PUT") return reply(status)
                    sentFrom += request.headers["Larder-From"]
                    if (sentFrom.size > cuts) return reply(saved)
                    return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                }
            }
        api().upload(listOf("a"), content.length.toLong(), 1, { content.byteInputStream() }) { }
    }

    @Test
    fun `an upload cut again and again carries on for as long as it gets further`() {
        assertEquals("a", uploadThroughCuts(cuts = 3) { tries -> tries * 3 }.name)
        assertEquals(listOf("0", "3", "6", "9"), sentFrom)
    }

    @Test
    fun `an upload that gets no further is given up at the second cut`() {
        assertThrows(IOException::class.java) { uploadThroughCuts(cuts = 9) { 0 } }
        assertEquals(listOf("0", "0"), sentFrom)
    }

    private fun reply(body: String) =
        MockResponse
            .Builder()
            .code(200)
            .body(body)
            .build()

    private val everyWay =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("uploads" in request.url.pathSegments) return nothingKept
                if (request.method == "PUT") uploads.incrementAndGet()
                return reply(if (request.method == "PUT") saved else status)
            }
        }

    /** Holds back the direct address, so the first answer comes through [doorway] and is remembered. */
    private fun onlyThrough(doorway: Doorway) =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("${request.url.host}:${request.url.port}" != doorway.address) Thread.sleep(500)
                return reply(status)
            }
        }
}
