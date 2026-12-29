package com.maksforge.larder.transfer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.maksforge.larder.server.PhoneIdentity
import com.maksforge.larder.server.ServerApi
import com.maksforge.larder.server.keyHash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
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
import java.util.concurrent.TimeUnit

class TransferRunnerTest {
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverKey = HeldCertificate.Builder().build()
    private val phoneKey = HeldCertificate.Builder().build()
    private val server = MockWebServer()
    private val phone = FakePhone()
    private var answer: (RecordedRequest) -> MockResponse = { response(200) }
    private lateinit var store: HookedStore
    private lateinit var book: TransferBook
    private lateinit var runner: TransferRunner
    private var finished = 0
    private var queued = 0
    private val copiesDiscarded = mutableListOf<String>()
    private val abandoned = mutableListOf<String>()
    private var listed = ""
    private var woken = 0
    private var stillHeldUp = -1
    private var away = true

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
                    when (request.url.pathSegments[1]) {
                        "pair" -> response(200)
                        "uploads" -> response(404, """{"error":"not-found","message":""}""")
                        "folders" -> response(200, """{"entries":[$listed]}""")
                        else -> answer(request)
                    }
            }
        server.start()
        val file = temporary.newFile("transfers.preferences_pb").also { it.delete() }
        store = HookedStore(PreferenceDataStoreFactory.create(scope = scope) { file })
        book = TransferBook(store)
        val identity = PhoneIdentity(phoneKey.keyPair.private, phoneKey.certificate)
        val address = listOf("127.0.0.1:${server.port}")
        val api = ServerApi(address, serverKey.certificate.keyHash(), identity)
        runner =
            TransferRunner(
                book,
                phone,
                { id ->
                    check(id != "broken")
                    when {
                        id == "away" && away ->
                            ServerApi(
                                listOf("127.0.0.1:1"),
                                serverKey.certificate.keyHash(),
                                identity,
                            )
                        id == "imposter" -> ServerApi(address, phoneKey.certificate.keyHash(), identity)
                        else -> api
                    }
                },
                { finished++ },
                { copiesDiscarded += it },
                { abandoned += it.name },
                wake = { queued++ },
                wakeAfresh = { woken++ },
                onFewerHeldUp = { stillHeldUp = it.size },
            )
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
    fun `a shared file's copy stays while its upload can start again, and goes when it ends`() =
        runBlocking {
            phone.sources += mapOf("copy1" to "hello", "copy2" to "world")
            answer = { response(409, """{"error":"exists","message":""}""") }
            runner.uploadCopies("s", listOf("Shared"), listOf(PickedFile("a.txt", 5, 1) to "copy1"))
            runner.drain()
            assertEquals(StopReason.NameTaken, book.now().single().reason)
            assertEquals(emptyList<String>(), copiesDiscarded)
            answer = { response(201, saved) }
            runner.keepBoth(book.now().single().id)
            runner.drain()
            assertEquals(listOf("Shared", "a (2).txt"), book.now().single().path)
            assertEquals(listOf("copy1"), copiesDiscarded)
            runner.uploadCopies("s", emptyList(), listOf(PickedFile("b.txt", 5, 1) to "copy2"))
            runner.cancelAll()
            assertEquals(listOf("copy1", "copy2"), copiesDiscarded)
        }

    @Test
    fun `opening the app picks up a transfer that a force-stop left behind`() =
        runBlocking {
            runner.resume()
            assertEquals(0, woken)
            answer = { response(201, saved) }
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a"))
            book.edit { all -> all.map { it.copy(state = TransferState.Running) } }
            runner.resume()
            assertEquals(1, woken)
            runner.drain()
            runner.resume()
            assertEquals(1, woken)
            assertEquals(TransferState.Done, book.now().single().state)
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
            assertEquals(0L, book.now().first().stoppedAt)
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
    fun `uploads wait for a server out of reach, once each pass, and downloads stop`() =
        runBlocking {
            phone.sources += mapOf("a" to "hello", "b" to "world")
            runner.upload("away", emptyList(), listOf("a", "b"))
            runner.download("away", listOf("c.txt"), 5, null)
            runner.upload("s", emptyList(), listOf("a"))
            answer = { response(201, saved) }
            withTimeout(30_000) { runner.drain() }
            assertEquals(
                listOf(TransferState.Waiting, TransferState.Waiting, TransferState.Stopped, TransferState.Done),
                book.now().map { it.state },
            )
            assertEquals(listOf("a", "b"), runner.heldUp().map { it.name })
            runner.serverReached("s")
            assertEquals(0, woken)
            runner.serverReached("away")
            assertEquals(1, woken)
            runner.cancel(runner.heldUp().first().id)
            assertEquals(1, stillHeldUp)
            away = false
            runner.drain()
            assertEquals(emptyList<Transfer>(), runner.heldUp())
            assertEquals(TransferState.Done, book.now().first().state)
        }

    @Test
    fun `an upload no longer counts as waiting for the server while others go through`() =
        runBlocking {
            phone.sources += mapOf("a" to "hello", "b" to "world")
            runner.upload("away", emptyList(), listOf("a", "b"))
            runner.drain()
            assertEquals(2, runner.heldUp().size)
            away = false
            var waitingMeanwhile = -1
            answer = {
                if (it.url.encodedPath.endsWith("/a")) {
                    waitingMeanwhile = runBlocking { runner.heldUp().size }
                }
                response(201, saved)
            }
            runner.drain()
            assertEquals(0, waitingMeanwhile)
        }

    @Test
    fun `a download cut off in the background runs again only once the app is open`() =
        runBlocking {
            var triesOfBig = 0
            answer = {
                val big = it.url.encodedPath.endsWith("/big")
                if (big) triesOfBig++
                if (big) response(200, "hello") else response(201, saved)
            }
            phone.sources["small"] = "1"
            runner.download("s", listOf("big"), 5, null)
            runner.upload("s", emptyList(), listOf("small"))
            val big = book.now().first().id
            book.update(big) { it.copy(state = TransferState.Running) }
            runner.drain { false }
            assertEquals(listOf(TransferState.Waiting, TransferState.Done), book.now().map { it.state })
            runner.drain { false }
            assertEquals(listOf(big), runner.heldUp().map { it.id })
            assertEquals(0, triesOfBig)
            runner.drain()
            assertEquals(TransferState.Done, book.now().first().state)
        }

    @Test
    fun `an upload cut off in the background carries on there`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a"))
            book.edit { all -> all.map { it.copy(state = TransferState.Running) } }
            runner.drain { false }
            assertEquals(TransferState.Done, book.now().single().state)
        }

    @Test
    fun `an upload that arrived before the app died is not a taken name`() =
        runBlocking {
            var puts = 0
            answer = { response(409, """{"error":"exists","message":""}""").also { puts++ } }
            listed = """{"name":"a","folder":false,"size":5,"modified":1}"""
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a", "a"))
            book.update(book.now().first().id) { it.copy(state = TransferState.Running, begun = true) }
            runner.drain()
            assertEquals(listOf(null, StopReason.NameTaken), book.now().map { it.reason })
            assertEquals(1, puts)
        }

    @Test
    fun `an upload that loses the server halfway waits for it`() =
        runBlocking {
            answer = { response(201, saved).also { server.close() } }
            phone.sources += mapOf("a" to "hello", "b" to "world")
            runner.upload("s", emptyList(), listOf("a", "b"))
            withTimeout(30_000) { runner.drain() }
            assertEquals(listOf("a", "b"), runner.heldUp().map { it.name })
            assertEquals(listOf(5L, 0L), book.now().map { it.stoppedAt })
        }

    @Test
    fun `an open app notices that the server is back`() =
        runBlocking {
            phone.sources["a"] = "hello"
            runner.upload("away", emptyList(), listOf("a"))
            runner.drain()
            runner.askWaitedFor()
            assertEquals(0, woken)
            away = false
            answer = { response(200, """{"name":"PC","freeBytes":1,"totalBytes":1}""") }
            runner.askWaitedFor()
            assertEquals(1, woken)
        }

    @Test
    fun `the server is told of an upload that began and is given up`() =
        runBlocking {
            phone.sources += mapOf("a" to "1", "b" to "2", "c" to "3")
            answer = { response(if (it.url.encodedPath.endsWith("/c")) 201 else 500, saved) }
            runner.upload("s", emptyList(), listOf("a", "c"))
            runner.drain()
            runner.upload("s", emptyList(), listOf("b"))
            runner.forgetServer("s")
            assertEquals(listOf("a"), abandoned)
        }

    @Test
    fun `opening the app during a background pass runs what the pass leaves held up`() =
        runBlocking {
            var opening: Job? = null
            answer = {
                opening = scope.launch(start = CoroutineStart.UNDISPATCHED) { runner.resume() }
                response(201, saved)
            }
            phone.sources["small"] = "1"
            runner.download("s", listOf("big"), 5, null)
            runner.upload("s", emptyList(), listOf("small"))
            book.update(book.now().first().id) { it.copy(state = TransferState.Running) }
            val before = queued
            runner.drain { false }
            checkNotNull(opening).join()
            assertEquals(before + 1, queued)
        }

    @Test
    fun `a server that answers again is used in the pass that gave it up`() =
        runBlocking {
            phone.sources += mapOf("a" to "hello", "b" to "world")
            runner.upload("away", emptyList(), listOf("a"))
            runner.upload("s", emptyList(), listOf("b"))
            answer = {
                if (it.url.encodedPath.endsWith("/b")) {
                    away = false
                    runBlocking { runner.serverReached("away") }
                }
                response(201, saved)
            }
            runner.drain()
            assertEquals(listOf(TransferState.Done, TransferState.Done), book.now().map { it.state })
        }

    @Test
    fun `another server at the address stops an upload instead of leaving it waiting`() =
        runBlocking {
            phone.sources["a"] = "hello"
            runner.upload("imposter", emptyList(), listOf("a"))
            runner.drain()
            assertEquals(
                TransferState.Stopped to StopReason.LostServer,
                book.now().single().let { it.state to it.reason },
            )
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
            assertTrue(phone.shown.isEmpty())
        }

    @Test
    fun `a file left by a process that died goes when its download runs again or is dropped`() =
        runBlocking {
            answer = { response(200, "hello") }
            runner.download("s", listOf("a.txt"), 5, null)
            book.edit { all -> all.map { it.copy(state = TransferState.Running, unfinished = "left") } }
            runner.drain()
            assertEquals(setOf("left"), phone.discarded)
            assertEquals(mapOf("a.txt" to "hello"), phone.shown)
            assertEquals(null, book.now().single().unfinished)
            runner.download("s", listOf("b.txt"), 5, null)
            book.edit { all -> all.map { if (it.name == "b.txt") it.copy(unfinished = "also left") else it } }
            runner.cancelAll()
            assertEquals(setOf("left", "also left"), phone.discarded)
        }

    @Test
    fun `cancelling the running transfer lets the next one through`() =
        runBlocking {
            answer = {
                if (it.url.encodedPath.endsWith("/slow")) {
                    response(201, saved).newBuilder().headersDelay(30, TimeUnit.SECONDS).build()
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
    fun `a transfer cancelled just before it starts never runs`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources["a"] = "hello"
            runner.upload("s", emptyList(), listOf("a"))
            val id = book.now().single().id
            store.afterNextRead = { runner.cancel(id) }
            runner.drain()
            assertTrue(book.now().isEmpty())
            assertEquals(0, server.requestCount)
        }

    @Test
    fun `an unexpected error stops only that file`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources += mapOf("bad" to "1", "good" to "2")
            runner.upload("s", emptyList(), listOf("bad", "good"))
            phone.broken["bad"] = IllegalStateException("provider died")
            runner.drain()
            assertEquals(listOf(StopReason.Unreadable, null), book.now().map { it.reason })
            assertEquals(TransferState.Done, book.now().last().state)
        }

    @Test
    fun `an unexpected error outside the file stops only that transfer`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources += mapOf("a" to "1", "b" to "2")
            runner.upload("broken", emptyList(), listOf("a"))
            runner.upload("s", emptyList(), listOf("b"))
            runner.drain()
            assertEquals(StopReason.Failed, book.now().first().reason)
            assertEquals(TransferState.Done, book.now().last().state)
        }

    @Test
    fun `a file that changed since it was picked does not count as a lost server`() =
        runBlocking {
            answer = { response(201, saved) }
            phone.sources += mapOf("a" to "hello", "b" to "1")
            runner.upload("s", emptyList(), listOf("a", "b"))
            phone.sources["a"] = "hell"
            runner.drain()
            assertEquals(StopReason.Unreadable, book.now().first().reason)
            assertEquals(TransferState.Done, book.now().last().state)
        }

    private val cutOff
        get() =
            response(200, "hello world")
                .newBuilder()
                .onResponseBody(SocketEffect.CloseSocket())
                .build()

    @Test
    fun `a download cut off gives up the chosen place and asks for another`() =
        runBlocking {
            answer = { cutOff }
            runner.download("s", listOf("a.txt"), 11, "chosen")
            runner.download("s", listOf("b.txt"), 11, "waiting")
            runner.drain()
            assertEquals(listOf(StopReason.LostServer, StopReason.LostServer), book.now().map { it.reason })
            assertEquals(listOf(null, null), book.now().map { it.localUri })
            assertEquals(setOf("chosen", "waiting"), phone.discarded)
            assertTrue(phone.shown.isEmpty())
            answer = { response(200, "hello world") }
            runner.startAgain(book.now().first().id, "elsewhere")
            runner.drain()
            assertEquals(mapOf("elsewhere" to "hello world"), phone.shown)
        }

    @Test
    fun `cancelling a download in progress leaves nothing at the chosen place`() =
        runBlocking {
            answer = {
                response(200, "hello world")
                    .newBuilder()
                    .throttleBody(5, 30, TimeUnit.SECONDS)
                    .build()
            }
            runner.download("s", listOf("a.txt"), 11, "chosen")
            val draining = async(Dispatchers.IO) { runner.drain() }
            runner.progress.first { it?.done == 5L }
            withTimeout(5_000) {
                runner.cancel(book.now().single().id)
                draining.await()
            }
            assertEquals(setOf("chosen"), phone.discarded)
            assertTrue(phone.shown.isEmpty() && book.now().isEmpty())
        }

    @Test
    fun `cancelling a waiting download removes its chosen place`() =
        runBlocking {
            runner.download("s", listOf("a.txt"), 11, "chosen")
            runner.cancelAll()
            assertEquals(setOf("chosen"), phone.discarded)
        }

    @Test
    fun `the system stopping the worker keeps the chosen place for the next run`() =
        runBlocking {
            answer = { response(200, "hello").newBuilder().headersDelay(30, TimeUnit.SECONDS).build() }
            runner.download("s", listOf("a.txt"), 5, "chosen")
            val draining = async(Dispatchers.IO) { runner.drain() }
            book.transfers.first { it.first().state == TransferState.Running }
            draining.cancelAndJoin()
            assertTrue(phone.discarded.isEmpty())
            answer = { response(200, "hello") }
            runner.drain()
            assertEquals(mapOf("chosen" to "hello"), phone.shown)
        }

    @Test
    fun `forgetting a server keeps what was already downloaded`() =
        runBlocking {
            answer = { response(200, "hello") }
            runner.download("s", listOf("a.txt"), 5, "chosen")
            runner.drain()
            runner.forgetServer("s")
            assertEquals(mapOf("chosen" to "hello"), phone.shown)
        }

    @Test
    fun `transfers follow a server that was paired again`() =
        runBlocking {
            phone.sources["a"] = "1"
            runner.upload("old", emptyList(), listOf("a"))
            runner.upload("other", emptyList(), listOf("a"))
            runner.moveToServer(listOf("old"), "new")
            assertEquals(listOf("new", "other"), book.now().map { it.serverId })
        }

    @Test
    fun `numbers the second copy before the extension`() {
        assertEquals("a (2).txt", TransferRunner.nextName("a.txt"))
        assertEquals("a (3).txt", TransferRunner.nextName("a (2).txt"))
        assertEquals("notes (2)", TransferRunner.nextName("notes"))
        assertEquals(".env (2)", TransferRunner.nextName(".env"))
    }

    /** Lets a test act right after the queue was read, where a cancel from the screen can land. */
    private class HookedStore(
        private val real: DataStore<Preferences>,
    ) : DataStore<Preferences> by real {
        var afterNextRead: (suspend () -> Unit)? = null

        override val data =
            real.data.onEach {
                val action = afterNextRead
                afterNextRead = null
                action?.invoke()
            }
    }

    private class FakePhone : PhoneFiles {
        val sources = mutableMapOf<String, String>()
        val broken = mutableMapOf<String, Exception>()
        val shown = mutableMapOf<String, String>()
        val discarded = mutableSetOf<String>()
        private var part = ByteArrayOutputStream()

        override fun describe(uri: String) = PickedFile(uri, open(uri).readBytes().size.toLong(), 1)

        override fun open(uri: String): InputStream {
            broken[uri]?.let { throw it }
            return sources[uri]?.byteInputStream() ?: throw FileNotFoundException(uri)
        }

        override fun createDownload(name: String) = name

        override fun write(uri: String): OutputStream = ByteArrayOutputStream().also { part = it }

        override fun finishDownload(uri: String) {
            shown[uri] = part.toString()
        }

        override fun discard(uri: String) {
            shown.remove(uri)
            discarded += uri
        }
    }
}
