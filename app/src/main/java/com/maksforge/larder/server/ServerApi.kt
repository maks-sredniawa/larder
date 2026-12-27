package com.maksforge.larder.server

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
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
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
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

class ServerApi(
    private val addresses: List<String>,
    serverKeyHash: String,
    identity: PhoneIdentity,
) {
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
    private val prober = client.newBuilder().callTimeout(PROBE_SECONDS, TimeUnit.SECONDS).build()

    @Volatile private var working: HttpUrl? = null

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

    suspend fun status(): ServerStatus = call({ url("v1", "server") }) { json.decodeFromString(it.body.string()) }

    suspend fun list(folder: List<String>): List<RemoteEntry> =
        call({ url("v1", "folders", *folder.toTypedArray().ifEmpty { arrayOf("") }) }) {
            json.decodeFromString<Listing>(it.body.string()).entries
        }

    suspend fun makeFolder(path: List<String>): Unit =
        call({ url("v1", "folders", *path.toTypedArray()).post(ByteArray(0).toRequestBody()) }) { }

    suspend fun download(
        path: List<String>,
        destination: OutputStream,
        onProgress: (done: Long, total: Long) -> Unit,
    ): Unit =
        call({ url("v1", "files", *path.toTypedArray()).header("Accept-Encoding", "identity") }) { response ->
            val total = response.body.contentLength()
            val copied = copy(response.body.byteStream(), destination) { onProgress(it, total) }
            if (total >= 0 && copied != total) throw IOException("The download stopped before the end")
        }

    suspend fun upload(
        path: List<String>,
        size: Long,
        modified: Long?,
        open: () -> InputStream,
        onProgress: (done: Long) -> Unit,
    ): RemoteEntry {
        val body = StreamBody(size, open, onProgress)
        return call({
            url("v1", "files", *path.toTypedArray())
                .put(body)
                .apply { modified?.let { header("Larder-Modified", it.toString()) } }
        }) { json.decodeFromString(it.body.string()) }
    }

    fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private suspend fun <T> call(
        request: HttpUrl.() -> Request.Builder,
        read: suspend (Response) -> T,
    ): T {
        val remembered = working
        val delivery = Delivery()
        try {
            val (call, response) =
                try {
                    send(remembered ?: findWorkingAddress(), delivery, request)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (remembered == null || !delivery.mayRepeat) throw e
                    send(findWorkingAddress(), Delivery(), request)
                }
            return response.use {
                call.whileReading {
                    if (!response.isSuccessful) throw refusal(response)
                    read(response)
                }
            }
        } catch (e: ServerRefusal) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            working = null
            throw e
        }
    }

    private suspend fun send(
        base: HttpUrl,
        delivery: Delivery,
        request: HttpUrl.() -> Request.Builder,
    ): Pair<Call, Response> {
        val built = base.request().tag(Delivery::class.java, delivery).build()
        delivery.reading = built.method == "GET"
        val call = client.newCall(built)
        return call to call.executeAsync()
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
                withContext(Dispatchers.IO) { read() }
            } finally {
                finished = true
                watch.cancel()
            }
        }

    private fun refusal(response: Response): ServerRefusal {
        val problem = runCatching { json.decodeFromString<Problem>(response.body.string()) }.getOrNull()
        return ServerRefusal(problem?.error ?: "http-${response.code}", problem?.message ?: "HTTP ${response.code}")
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
                    working = found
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

    @Serializable private data class Problem(
        val error: String,
        val message: String,
    )

    private companion object {
        const val CONNECT_SECONDS = 5L
        const val PROBE_SECONDS = 8L
        const val STALL_SECONDS = 60L
        val JSON_TYPE = "application/json".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
    }
}

private fun HttpUrl.url(vararg segments: String): Request.Builder {
    val builder = newBuilder()
    segments.forEach(builder::addPathSegment)
    return Request.Builder().url(builder.build())
}

/** Whether a request may already have reached the server. Repeating an upload that did would send it twice. */
private class Delivery {
    @Volatile var started = false
    var reading = false
    val mayRepeat get() = reading || !started
}

private class StreamBody(
    private val size: Long,
    private val open: () -> InputStream,
    private val onProgress: (Long) -> Unit,
) : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()

    override fun contentLength() = size

    override fun isOneShot() = true

    override fun writeTo(sink: BufferedSink) {
        open().use { input ->
            val buffer = ByteArray(BUFFER)
            var done = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                sink.write(buffer, 0, read)
                done += read
                onProgress(done)
            }
        }
    }
}

private suspend fun copy(
    from: InputStream,
    to: OutputStream,
    onProgress: (Long) -> Unit,
): Long {
    val buffer = ByteArray(BUFFER)
    var done = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = from.read(buffer)
        if (read < 0) return done
        to.write(buffer, 0, read)
        done += read
        onProgress(done)
    }
}

private const val BUFFER = 64 * 1024
