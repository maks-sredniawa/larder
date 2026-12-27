package com.maksforge.larder.transfer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.maksforge.larder.server.PhoneIdentity
import com.maksforge.larder.server.ServerApi
import com.maksforge.larder.server.keyHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

class TransferRunnerTest {
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverKey = HeldCertificate.Builder().build()
    private val phoneKey = HeldCertificate.Builder().build()
    private val server = MockWebServer()
    private val phone = FakePhone()
    private var answer: (RecordedRequest) -> MockResponse = { response(200) }
    private lateinit var book: TransferBook
    private lateinit var runner: TransferRunner
    private var finished = 0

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
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.url.encodedPath == "/v1/pair") response(200) else answer(request)
            }
        server.start()
        val file = temporary.newFile("transfers.preferences_pb").also { it.delete() }
        book = TransferBook(PreferenceDataStoreFactory.create(scope = scope) { file })
        val identity = PhoneIdentity(phoneKey.keyPair.private, phoneKey.certificate)
        val api = ServerApi(listOf("127.0.0.1:${server.port}"), serverKey.certificate.keyHash(), identity)
        runner = TransferRunner(book, phone, { api }, { finished++ }, wake = {})
    }

    @After
    fun stop() {
        server.close()
        scope.cancel()
    }

    private fun response(
        code: Int,
        body: String = "",
    ) = MockResponse
        .Builder()
        .code(code)
        .body(body)
        .build()

    private val saved = """{"name":"x","folder":false,"size":5,"modified":1}"""

    @Test
    fun `uploads what was picked`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources["a"] = "hello"
            runner.upload("s", listOf("Photos"), listOf("a"))
            runner.drain()
            assertEquals(TransferState.Done, book.now().single().state)
            assertEquals(1, finished)
        }

    @Test
    fun `a taken name stops only that file and Keep both renames it`() =
        runBlocking {
            answer = {
                if (it.url.encodedPath.endsWith(
                        "/a.txt",
                    )
                ) {
                    response(409, """{"error":"exists","message":""}""")
                } else {
                    response(201, saved)
                }
            }
            phone.sources += mapOf("a.txt" to "1", "b.txt" to "2")
            runner.upload("s", emptyList(), listOf("a.txt", "b.txt"))
            runner.drain()
            val (first, second) = book.now()
            assertEquals(TransferState.Stopped to StopReason.NameTaken, first.state to first.reason)
            assertEquals(TransferState.Done, second.state)
            runner.keepBoth(first.id)
            runner.drain()
            assertEquals("a (2).txt" to TransferState.Done, book.now().first().let { it.name to it.state })
        }

    @Test
    fun `a revoked phone stops everything waiting for that server`() =
        runBlocking {
            answer = { response(401, """{"error":"not-paired","message":""}""") }
            phone.sources += mapOf("a" to "1", "b" to "2")
            runner.upload("s", emptyList(), listOf("a", "b"))
            runner.drain()
            assertEquals(listOf(StopReason.Revoked, StopReason.Revoked), book.now().map { it.reason })
        }

    @Test
    fun `a lost server is reported and can be started again`() =
        runBlocking {
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a"))
            answer = { response(500, "") }
            runner.drain()
            assertEquals(TransferState.Stopped, book.now().single().state)
            answer = { response(201, saved) }
            runner.startAgain(book.now().single().id)
            runner.drain()
            assertEquals(TransferState.Done, book.now().single().state)
        }

    @Test
    fun `a transfer cut off by the system is picked up again`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a"))
            book.edit { all -> all.map { it.copy(state = TransferState.Running) } }
            runner.drain()
            assertEquals(TransferState.Done, book.now().single().state)
        }

    @Test
    fun `a file that cannot be read never reaches the server`() =
        runBlocking {
            runner.upload("s", emptyList(), listOf("missing"))
            runner.drain()
            assertEquals(StopReason.Unreadable, book.now().single().reason)
            assertEquals(0, server.requestCount)
        }

    @Test
    fun `a failed download leaves no file`() =
        runBlocking {
            answer = { response(404, """{"error":"not-found","message":""}""") }
            runner.download("s", listOf("a.txt"), 5, null)
            runner.drain()
            assertEquals(StopReason.Gone, book.now().single().reason)
            assertTrue(phone.written.isEmpty())
        }

    @Test
    fun `cancelling the running transfer lets the next one through`() =
        runBlocking {
            answer = {
                if (it.url.encodedPath.endsWith("/slow")) {
                    response(201, saved).newBuilder().headersDelay(30, java.util.concurrent.TimeUnit.SECONDS).build()
                } else {
                    response(201, saved)
                }
            }
            phone.sources += mapOf("slow" to "1", "next" to "2")
            runner.upload("s", emptyList(), listOf("slow", "next"))
            val draining = async(Dispatchers.IO) { runner.drain() }
            val slow = book.transfers.first { it.first().state == TransferState.Running }.first()
            runner.progress.first { it?.done == 1L }
            runner.cancel(slow.id)
            draining.await()
            assertEquals(listOf("next" to TransferState.Done), book.now().map { it.name to it.state })
        }

    @Test
    fun `numbers the second copy before the extension`() {
        assertEquals("a (2).txt", TransferRunner.nextName("a.txt"))
        assertEquals("a (3).txt", TransferRunner.nextName("a (2).txt"))
        assertEquals("notes (2)", TransferRunner.nextName("notes"))
        assertEquals(".env (2)", TransferRunner.nextName(".env"))
    }

    private class FakePhone : PhoneFiles {
        val sources = mutableMapOf<String, String>()
        val written = mutableMapOf<String, ByteArrayOutputStream>()

        override fun describe(uri: String) = PickedFile(uri, open(uri).readBytes().size.toLong(), 1)

        override fun open(uri: String): InputStream =
            sources[uri]?.byteInputStream() ?: throw FileNotFoundException(uri)

        override fun createDownload(
            name: String,
            chosen: String?,
        ) = chosen ?: name

        override fun write(uri: String): OutputStream = ByteArrayOutputStream().also { written[uri] = it }

        override fun finishDownload(uri: String) = Unit

        override fun discard(uri: String) {
            written.remove(uri)
        }
    }
}
