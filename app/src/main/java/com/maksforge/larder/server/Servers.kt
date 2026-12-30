package com.maksforge.larder.server

import com.maksforge.larder.demo.DEMO_ID
import com.maksforge.larder.demo.DemoServer
import com.maksforge.larder.demo.isDemo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Opens and forgets servers: the book, their keys, their connections and the open folder, kept in step. */
class Servers(
    val book: ServerBook,
    private val identities: PhoneIdentities,
    private val scope: CoroutineScope,
    private val onReplaced: suspend (old: List<String>, new: String) -> Unit,
    private val demo: DemoServer,
    private val endDemo: suspend () -> Unit,
) {
    private val connections = ConcurrentHashMap<String, OpenServer>()
    private val forgetting = ConcurrentHashMap.newKeySet<Pair<String, Job>>()

    /** Held here because leaving the Files tab drops that screen's ViewModel. */
    val openFolder = MutableStateFlow<List<String>>(emptyList())

    fun startPairing(
        id: String,
        link: PairingLink,
    ) = ServerApi(link.addresses, link.serverKeyHash, identities.create(id))

    suspend fun finishPairing(
        server: PairedServer,
        api: ServerApi,
    ) = withContext(NonCancellable) {
        connections[server.id] = api
        openFolder.value = emptyList()
        val replaced = book.add(server)
        if (replaced.isNotEmpty()) onReplaced(replaced, server.id)
        replaced.forEach { drop(it) }
        // Last, so that the first screen does not show in between.
        if (book.servers.first().any { it.isDemo }) endDemo()
    }

    /** Runs in [scope]: the screen that asks is closing, and its thread may not touch the network. */
    fun abandonPairing(
        id: String,
        api: ServerApi,
    ) {
        scope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(WITHDRAW_MS) { api.withdraw() }
            } catch (e: IOException) {
                // The request then ends by itself, five minutes after it was made.
            }
            api.close()
            identities.forget(id)
        }
    }

    /** A server out of reach forgets the upload by itself after a week. */
    fun forgetUpload(
        serverId: String,
        uploadId: String,
    ) {
        val job =
            scope.launch(Dispatchers.IO) {
                try {
                    withTimeoutOrNull(WITHDRAW_MS) { connect(serverId)?.forgetUpload(uploadId) }
                } catch (e: IOException) {
                    // Then the week it is.
                }
            }
        val pending = serverId to job
        forgetting += pending
        job.invokeOnCompletion { forgetting -= pending }
    }

    suspend fun choose(id: String) {
        openFolder.value = emptyList()
        book.choose(id)
    }

    suspend fun startDemo(entry: PairedServer) {
        demo.start()
        openFolder.value = emptyList()
        book.add(entry)
    }

    suspend fun connect(id: String): OpenServer? {
        if (id == DEMO_ID) return demo
        connections[id]?.let { return it }
        val server = book.servers.first().firstOrNull { it.id == id } ?: return null
        val identity = identities.find(id) ?: return null
        return connections.getOrPut(id) { ServerApi(server.addresses, server.keyHash, identity) }
    }

    /** Waits a moment for [forgetUpload], which needs the server's entry and key. */
    suspend fun remove(id: String) {
        withTimeoutOrNull(LAST_WORDS_MS) { forgetting.filter { it.first == id }.map { it.second }.joinAll() }
        openFolder.value = emptyList()
        book.remove(id)
        drop(id)
    }

    private suspend fun drop(id: String) =
        withContext(Dispatchers.IO) {
            if (id == DEMO_ID) return@withContext demo.wipe()
            connections.remove(id)?.close()
            identities.forget(id)
        }

    private companion object {
        const val WITHDRAW_MS = 10_000L
        const val LAST_WORDS_MS = 3_000L
    }
}
