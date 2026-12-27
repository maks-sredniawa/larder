package com.maksforge.larder.server

import java.net.URI
import java.net.URLDecoder

/** What the QR code at the server says (ADR-0008). */
data class PairingLink(
    val serverName: String,
    val serverKeyHash: String,
    val code: String,
    val addresses: List<String>,
) {
    companion object {
        private const val VERSION = "1"
        private val KEY_HASH = Regex("[A-Za-z0-9_-]{43}")

        fun parse(text: String): PairingLink? {
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("larder", ignoreCase = true) || uri.host != "pair") return null
            val values =
                uri.rawQuery.orEmpty().split('&').mapNotNull { pair ->
                    val key = pair.substringBefore('=')
                    runCatching { key to URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrNull()
                }

            fun first(key: String) = values.firstOrNull { it.first == key }?.second.orEmpty()

            val addresses = values.filter { it.first == "a" }.map { it.second }.filter { baseUrl(it) != null }
            val keyHash = first("k")
            val code = first("c")
            if (first("v") != VERSION ||
                !KEY_HASH.matches(keyHash) ||
                code.isEmpty() ||
                addresses.isEmpty()
            ) {
                return null
            }
            return PairingLink(
                serverName = first("n").ifBlank { addresses.first().substringBeforeLast(':') },
                serverKeyHash = keyHash,
                code = code,
                addresses = addresses.distinct(),
            )
        }
    }
}
