package com.maksforge.larder.server

import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/** Opens and forgets servers: the book, their keys and their connections, kept in step. */
class Servers(
    val book: ServerBook,
    private val identities: PhoneIdentities,
) {
    private val connections = ConcurrentHashMap<String, ServerApi>()

    fun startPairing(
        id: String,
        link: PairingLink,
    ) = ServerApi(link.addresses, link.serverKeyHash, identities.create(id))

    suspend fun finishPairing(
        server: PairedServer,
        api: ServerApi,
    ) {
        connections[server.id] = api
        val replaced = book.add(server)
        book.choose(server.id)
        replaced.forEach(::drop)
    }

    fun abandonPairing(
        id: String,
        api: ServerApi,
    ) {
        api.close()
        identities.forget(id)
    }

    suspend fun connect(id: String): ServerApi? {
        connections[id]?.let { return it }
        val server = book.servers.first().firstOrNull { it.id == id } ?: return null
        val identity = identities.find(id) ?: return null
        return connections.getOrPut(id) { ServerApi(server.addresses, server.keyHash, identity) }
    }

    suspend fun remove(id: String) {
        book.remove(id)
        drop(id)
    }

    private fun drop(id: String) {
        connections.remove(id)?.close()
        identities.forget(id)
    }
}
