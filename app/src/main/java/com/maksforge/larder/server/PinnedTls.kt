package com.maksforge.larder.server

import android.annotation.SuppressLint
import okhttp3.OkHttpClient
import java.net.Socket
import java.security.Principal
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** Trusts the one key the QR code named. The host name proves nothing here, so it is not checked. */
fun OkHttpClient.Builder.pinnedTls(
    serverKeyHash: String,
    identity: PhoneIdentity,
): OkHttpClient.Builder {
    val trust = OneKeyTrustManager(serverKeyHash)
    val context = SSLContext.getInstance("TLS")
    context.init(arrayOf(OneKeyManager(identity)), arrayOf(trust), null)
    return sslSocketFactory(context.socketFactory, trust).hostnameVerifier { _, session ->
        (session.peerCertificates.firstOrNull() as? X509Certificate)?.keyHash() == serverKeyHash
    }
}

@SuppressLint("CustomX509TrustManager")
private class OneKeyTrustManager(
    private val keyHash: String,
) : X509TrustManager {
    override fun checkServerTrusted(
        chain: Array<out X509Certificate>,
        authType: String,
    ) {
        if (chain.firstOrNull()?.keyHash() != keyHash) throw CertificateException("Not the paired server's key")
    }

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>,
        authType: String,
    ): Unit = throw CertificateException("This app is never a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private class OneKeyManager(
    private val identity: PhoneIdentity,
) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(
        keyTypes: Array<out String>?,
        issuers: Array<out Principal>?,
        socket: Socket?,
    ) = ALIAS

    override fun chooseEngineClientAlias(
        keyTypes: Array<out String>?,
        issuers: Array<out Principal>?,
        engine: SSLEngine?,
    ) = ALIAS

    override fun getClientAliases(
        keyType: String?,
        issuers: Array<out Principal>?,
    ) = arrayOf(ALIAS)

    override fun getCertificateChain(alias: String?) = arrayOf(identity.certificate)

    override fun getPrivateKey(alias: String?) = identity.privateKey

    override fun chooseServerAlias(
        keyType: String?,
        issuers: Array<out Principal>?,
        socket: Socket?,
    ): String? = null

    override fun getServerAliases(
        keyType: String?,
        issuers: Array<out Principal>?,
    ): Array<String>? = null

    private companion object {
        const val ALIAS = "phone"
    }
}
