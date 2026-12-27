package com.maksforge.larder.server

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** The key this phone proves itself with. Each server gets its own, so two servers cannot compare phones. */
class PhoneIdentity(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
)

interface PhoneIdentities {
    fun create(serverId: String): PhoneIdentity

    fun find(serverId: String): PhoneIdentity?

    fun forget(serverId: String)
}

class KeystoreIdentities : PhoneIdentities {
    private val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    override fun create(serverId: String): PhoneIdentity {
        // TLS hashes the handshake itself and hands the key a finished digest, hence DIGEST_NONE.
        val spec =
            KeyGenParameterSpec
                .Builder(alias(serverId), KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
                .build()
        KeyPairGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            .apply { initialize(spec) }
            .generateKeyPair()
        return checkNotNull(find(serverId))
    }

    override fun find(serverId: String): PhoneIdentity? {
        val key = keyStore.getKey(alias(serverId), null) as? PrivateKey ?: return null
        val certificate = keyStore.getCertificate(alias(serverId)) as? X509Certificate ?: return null
        return PhoneIdentity(key, certificate)
    }

    override fun forget(serverId: String) = keyStore.deleteEntry(alias(serverId))

    private fun alias(serverId: String) = "server-$serverId"

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
    }
}

fun X509Certificate.keyHash(): String =
    Base64
        .getUrlEncoder()
        .withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKey.encoded))
