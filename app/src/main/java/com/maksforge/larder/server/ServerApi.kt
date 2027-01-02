package com.maksforge.larder.server

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import okio.BufferedSink
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit

@Serializable
data class ServerStatus(
    val name: String,
    val freeBytes: Long,
    val totalBytes: Long,
)

@Serializable
data class RemoteEntry(
    val name: String,
    val folder: Boolean,
    val size: Long,
    val modified: Long,
)

enum class PairingState { None, Waiting, Paired }

/** The server answered and said no. [code] is one of the API's error codes (server/README.md). */
class ServerRefusal(
    val code: String,
    message: String,
) : IOException(message)

/** No address of the server answered. [otherKey]: something did, but not with the key this phone paired with. */
class ServerUnreachable(
    cause: IOException?,
    val otherKey: Boolean = false,
) : IOException("The server did not answer", cause)

private fun Throwable.isOtherKey() = generateSequence(this) { it.cause }.any { it is CertificateException }

fun baseUrl(address: String): HttpUrl? =
    "https://$address/".toHttpUrlOrNull()?.takeIf {
        it.pathSegments == listOf("") &&
            it.query == null &&
            it.username.isEmpty()
    }

/**
 * How long an address may be silent before it is checked, how long a check may take, and how long an address
 * that answered is used without a new look.
 */
class Patience(
    val quietMs: Long = 5_000,
    val probeMs: Long = 8_000,
    val trustedMs: Long = 5_000,
)

class ServerApi(
    private val addresses: List<String>,
    serverKeyHash: String,
    identity: PhoneIdentity,
    private val patience: Patience = Patience(),
) : OpenServer {
    private val client =
        OkHttpClient
            .Builder()
            .pinnedTls(serverKeyHash, identity)
            .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(STALL_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(STALL_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .addNetworkInterceptor { chain ->
                chain.request().tag(Delivery::class.java)?.started = true
                chain.proceed(chain.request())
            }.build()

    /** Its reader is a player that asks again by itself, so silence is an error soon and not after a minute. */
    private val streamer =
        client.newBuilder().readTimeout(patience.quietMs + patience.probeMs, TimeUnit.MILLISECONDS).build()
    private val prober = client.newBuilder().callTimeout(patience.probeMs, TimeUnit.MILLISECONDS).build()

    /** Shares no connection with the requests it checks on. */
    private val stranger = prober.newBuilder().connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS)).build()

    @Volatile private var working: Working? = null

    suspend fun askToPair(
        code: String,
        phoneName: String,
    ): String {
        val body = json.encodeToString(PairRequest(code, phoneName)).toRequestBody(JSON_TYPE)
        return call({ url("v1", "pair").post(body) }) { json.decodeFromString<PairAnswer>(it.body.string()).number }
    }

    suspend fun pairingState(): PairingState =
        call({ url("v1", "pair") }) {
            when (json.decodeFromString<StateAnswer>(it.body.string()).state) {
                "paired" -> PairingState.Paired
                "waiting" -> PairingState.Waiting
                else -> PairingState.None
            }
        }

    override suspend fun status(): ServerStatus =
        call({ url("v1", "server") }) { json.decodeFromString(it.body.string()) }

    override suspend fun list(folder: List<String>): List<RemoteEntry> =
        call({ url("v1", "folders", *folder.toTypedArray().ifEmpty { arrayOf("") }) }) {
            json.decodeFromString<Listing>(it.body.string()).entries
        }

    override suspend fun makeFolder(path: List<String>): Unit =
        call({ url("v1", "folders", *path.toTypedArray()).post(ByteArray(0).toRequestBody()) }) { }

    /** Carries on where it stopped when the address goes away and the server answers at another. */
    override suspend fun download(
        path: List<String>,
        destination: OutputStream,
        onProgress: (done: Long, total: Long) -> Unit,
    ) {
        var done = 0L
        var total = -1L
        var version: String? = null
        var writing = false
        while (true) {
            val before = done
            try {
                return call({
                    url("v1", "files", *path.toTypedArray()).header("Accept-Encoding", "identity").apply {
                        version?.let { if (done > 0) header("Range", "bytes=$done-").header("If-Range", it) }
                    }
                }) { response ->
                    if (done == 0L) {
                        total = response.body.contentLength()
                        version = response.header("ETag")
                    } else if (response.code != HTTP_PARTIAL) {
                        throw IOException("The file changed during the download")
                    }
                    val buffer = ByteArray(BUFFER)
                    val source = response.body.byteStream()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        writing = true
                        destination.write(buffer, 0, read)
                        writing = false
                        done += read
                        response.request.tag(Delivery::class.java)?.moved()
                        onProgress(done, total)
                    }
                    if (total >= 0 && done != total) throw IOException("The download stopped before the end")
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (done > 0 && done == total && !writing) return
                val stuck = version == null || done == before
                if (stuck || writing || e is ServerRefusal || e is ServerUnreachable) throw e
            }
        }
    }

    /** After a failed read, open it again from there: another address may answer. */
    override suspend fun open(
        path: List<String>,
        from: Long,
        count: Long?,
    ): RemoteStream =
        withContext(Dispatchers.IO) {
            val sent =
                deliver(streamer) {
                    url("v1", "files", *path.toTypedArray())
                        .header("Accept-Encoding", "identity")
                        .apply {
                            val end = count?.let { from + it - 1 }
                            if (from > 0 || end != null) header("Range", "bytes=$from-${end ?: ""}")
                        }
                }
            val response = sent.response
            if (!response.isSuccessful) response.use { throw refusal(it) }
            if (from > 0 && response.code != HTTP_PARTIAL) {
                response.close()
                throw IOException("The server sent the file from its start")
            }
            working = Working(sent.base)
            RemoteStream(response) { working = null }
        }

    /**
     * Carries on from what the server kept when the connection goes away, for as long as each try gets further.
     * [id] names this upload to the server, and [begun] says that an earlier call with it may have sent something.
     */
    override suspend fun upload(
        id: String,
        path: List<String>,
        size: Long,
        modified: Long?,
        begun: Boolean,
        open: () -> InputStream,
        onProgress: (done: Long) -> Unit,
    ): RemoteEntry {
        var from = 0L
        var failures = 0
        var mayBeThere = begun
        while (true) {
            if (mayBeThere) {
                val kept = keptOf(id, size, open)
                arrived(path, size, modified)?.let { return it }
                if (kept > from) failures = 0
                from = kept
            }
            val body = StreamBody(size, from, open, onProgress)
            try {
                return call({
                    url("v1", "files", *path.toTypedArray())
                        .put(body)
                        .header("Larder-Upload", id)
                        .header("Larder-From", from.toString())
                        .apply { modified?.let { header("Larder-Modified", it.toString()) } }
                }) { json.decodeFromString(it.body.string()) }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                val refused = e is ServerRefusal && e.code !in CUT_SHORT
                if (refused || e is ServerUnreachable || body.onPhone || ++failures > 1) throw e
            }
            mayBeThere = true
        }
    }

    /** How much of an upload the server kept, or 0 when the phone's file no longer begins with it. */
    private suspend fun keptOf(
        id: String,
        size: Long,
        open: () -> InputStream,
    ): Long {
        val kept =
            try {
                call({ url("v1", "uploads", id) }) { json.decodeFromString<Kept>(it.body.string()) }
            } catch (e: ServerRefusal) {
                if (e.code == "not-found" || e.code == "http-404") return 0
                throw e
            }
        if (kept.received !in 1..size) return 0
        val digest = withContext(Dispatchers.IO) { open().use { digestOf(it, kept.received) } }
        return if (digest == kept.sha256) kept.received else 0
    }

    private suspend fun digestOf(
        input: InputStream,
        length: Long,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        var left = length
        while (left > 0) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) break
            digest.update(buffer, 0, read)
            left -= read
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The answer to an upload can be lost after the file is in place. */
    private suspend fun arrived(
        path: List<String>,
        size: Long,
        modified: Long?,
    ): RemoteEntry? {
        val there = list(path.dropLast(1)).firstOrNull { it.name == path.last() } ?: return null
        if (!there.folder && there.size == size && there.modified == modified) return there
        throw ServerRefusal("exists", "Something with this name is already there")
    }

    /** Lets the server delete what it kept of an upload that will not carry on. */
    override suspend fun forgetUpload(id: String): Unit = call({ url("v1", "uploads", id).delete() }) { }

    suspend fun withdraw(): Unit = call({ url("v1", "pair").delete() }) { }

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    /** Off the main thread as a whole: even closing an answer may write to the network. */
    private suspend fun <T> call(
        request: HttpUrl.() -> Request.Builder,
        read: suspend (Response) -> T,
    ): T = withContext(Dispatchers.IO) { exchange(request, read) }

    private suspend fun <T> exchange(
        request: HttpUrl.() -> Request.Builder,
        read: suspend (Response) -> T,
    ): T {
        try {
            val (base, delivery, call, response) = deliver(client, request)
            val answer =
                response.use {
                    call.whileReading {
                        call.watched(base, delivery) {
                            if (!response.isSuccessful) throw refusal(response)
                            read(response)
                        }
                    }
                }
            working = Working(base)
            return answer
        } catch (e: ServerRefusal) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            working = null
            throw e
        }
    }

    /** Sends to the working address, and once more to another when that one is gone and repeating is safe. */
    private suspend fun deliver(
        through: OkHttpClient,
        request: HttpUrl.() -> Request.Builder,
    ): Sent {
        val delivery = Delivery()
        return try {
            send(through, address(), delivery, request)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            working = null
            if (e is ServerUnreachable || !delivery.mayRepeat) throw e
            send(through, address(), Delivery(), request)
        }
    }

    private suspend fun send(
        through: OkHttpClient,
        base: HttpUrl,
        delivery: Delivery,
        request: HttpUrl.() -> Request.Builder,
    ): Sent {
        val built = base.request().tag(Delivery::class.java, delivery).build()
        delivery.reading = built.method == "GET"
        (built.body as? StreamBody)?.delivery = delivery
        val call = through.newCall(built)
        return Sent(base, delivery, call, call.watched(base, delivery) { call.executeAsync() })
    }

    /**
     * Gives up on a request whose address has stopped answering. The server may be busy and the network slow,
     * so silence is not enough: two new connections must fail as well.
     */
    private suspend fun <T> Call.watched(
        base: HttpUrl,
        delivery: Delivery,
        action: suspend () -> T,
    ): T =
        coroutineScope {
            val watch =
                launch {
                    while (true) {
                        delay(patience.quietMs)
                        val movedAt = delivery.movedAt
                        if (sinceMs(movedAt) < patience.quietMs || answers(base) || answers(base)) continue
                        if (delivery.movedAt != movedAt) continue
                        this@watched.cancel()
                        break
                    }
                }
            try {
                action()
            } finally {
                watch.cancel()
            }
        }

    private suspend fun answers(base: HttpUrl): Boolean =
        try {
            stranger.newCall(base.url("v1", "pair").build()).executeAsync().close()
            true
        } catch (e: IOException) {
            false
        }

    /** Closes the connection on cancel, so a read from a stalled server does not hold the queue. */
    private suspend fun <T> Call.whileReading(read: suspend () -> T): T =
        coroutineScope {
            var finished = false
            val watch =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        if (!finished) this@whileReading.cancel()
                    }
                }
            try {
                read()
            } finally {
                finished = true
                watch.cancel()
            }
        }

    private fun refusal(response: Response): ServerRefusal {
        val problem = runCatching { json.decodeFromString<Problem>(response.body.string()) }.getOrNull()
        return ServerRefusal(problem?.error ?: "http-${response.code}", problem?.message ?: "HTTP ${response.code}")
    }

    private suspend fun address(): HttpUrl {
        val known = working ?: return findWorkingAddress()
        if (sinceMs(known.at) < patience.trustedMs) return known.base
        return try {
            findWorkingAddress()
        } catch (e: ServerUnreachable) {
            // The kept connection may be the only dead thing, and it would swallow every later try as well.
            client.connectionPool.evictAll()
            findWorkingAddress()
        }
    }

    /** Asks every address at once and keeps the first that answers: at home one works, outside another. */
    private suspend fun findWorkingAddress(): HttpUrl =
        coroutineScope {
            val answers = Channel<Result<HttpUrl>>(Channel.UNLIMITED)
            val candidates = addresses.mapNotNull(::baseUrl)
            val probes =
                candidates.map { base ->
                    launch {
                        val answer =
                            try {
                                prober.newCall(base.url("v1", "pair").build()).executeAsync().close()
                                Result.success(base)
                            } catch (e: IOException) {
                                Result.failure(e)
                            }
                        answers.send(answer)
                    }
                }
            var lastFailure: IOException? = null
            var otherKey = false
            repeat(candidates.size) {
                val answer = answers.receive()
                answer.getOrNull()?.let { found ->
                    probes.forEach { it.cancel() }
                    working = Working(found)
                    return@coroutineScope found
                }
                lastFailure = answer.exceptionOrNull() as? IOException
                if (lastFailure?.isOtherKey() == true) otherKey = true
            }
            throw ServerUnreachable(lastFailure, otherKey)
        }

    @Serializable private data class PairRequest(
        val code: String,
        val name: String,
    )

    @Serializable private data class PairAnswer(
        val number: String,
    )

    @Serializable private data class StateAnswer(
        val state: String,
    )

    @Serializable private data class Listing(
        val entries: List<RemoteEntry>,
    )

    @Serializable private data class Kept(
        val received: Long,
        val sha256: String,
    )

    @Serializable private data class Problem(
        val error: String,
        val message: String,
    )

    private companion object {
        const val CONNECT_SECONDS = 5L
        const val STALL_SECONDS = 60L
        const val HTTP_PARTIAL = 206

        /** What the server answers when the connection, not the upload, was at fault. */
        val CUT_SHORT = setOf("short-upload", "replaced", "cannot-resume")
        val JSON_TYPE = "application/json".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
    }
}

private fun HttpUrl.url(vararg segments: String): Request.Builder {
    val builder = newBuilder()
    segments.forEach(builder::addPathSegment)
    return Request.Builder().url(builder.build())
}

private data class Sent(
    val base: HttpUrl,
    val delivery: Delivery,
    val call: Call,
    val response: Response,
)

class RemoteStream internal constructor(
    private val response: Response,
    private val onLost: () -> Unit,
) : FileStream {
    override val length = response.body.contentLength()
    override val size =
        response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: length
    override val version = response.header("ETag")

    private val source = response.body.byteStream()

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        try {
            source.read(buffer, offset, length)
        } catch (e: IOException) {
            onLost()
            throw e
        }

    override fun close() = response.close()
}

private class Working(
    val base: HttpUrl,
) {
    val at = System.nanoTime()
}

private fun sinceMs(nanos: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - nanos)

/** Whether a request may already have reached the server, and when its bytes last moved. */
private class Delivery {
    @Volatile var started = false
    var reading = false
    val mayRepeat get() = reading || !started

    @Volatile var movedAt = System.nanoTime()
        private set

    fun moved() {
        movedAt = System.nanoTime()
    }
}

private class StreamBody(
    private val size: Long,
    private val from: Long,
    private val open: () -> InputStream,
    private val onProgress: (Long) -> Unit,
) : RequestBody() {
    var delivery: Delivery? = null

    /** True while the phone's own file is being read, so a failure then is not the server's. */
    @Volatile var onPhone = false
        private set

    override fun contentType() = "application/octet-stream".toMediaType()

    override fun contentLength() = size - from

    override fun isOneShot() = true

    override fun writeTo(sink: BufferedSink) {
        onPhone = true
        open().use { input ->
            input.skipFully(from)
            val buffer = ByteArray(BUFFER)
            var done = from
            onProgress(done)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                onPhone = false
                sink.write(buffer, 0, read)
                onPhone = true
                done += read
                delivery?.moved()
                onProgress(done)
            }
        }
        onPhone = false
    }
}

private fun InputStream.skipFully(count: Long) {
    var left = count
    while (left > 0) {
        val skipped = skip(left)
        if (skipped <= 0 && read() < 0) throw EOFException()
        left -= skipped.coerceAtLeast(1)
    }
}

private const val BUFFER = 64 * 1024
