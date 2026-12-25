package com.atvremote.app.adb

import java.io.IOException
import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509KeyManager
import javax.net.ssl.X509TrustManager

/**
 * TLS plumbing for Android 11+ wireless debugging.
 *
 * The TV's adbd acts as a TLS server that demands a client certificate, but
 * decides authorization by comparing the certificate's *public key* against
 * the paired keys — it sends a CertificateRequest whose acceptable-CA list
 * contains fingerprint names ("O=AdbKey-0, CN=<sha256 hex>") that no normal
 * Java key manager would match. AOSP's own client works around this with a
 * BoringSSL callback that always offers its certificate.
 *
 * [AnyCertKeyManager] does the same on the Java side: whatever issuers the
 * server lists, we present our one self-signed certificate (generated from
 * the same RSA key used for legacy ADB auth, see [SelfSignedCert]).
 * The server certificate is likewise accepted unconditionally, matching
 * AOSP's client (`SetCertVerifyCallback` returning 1).
 */
object AdbTls {

    fun sslSocketFactory(key: AndroidKey): SSLSocketFactory {
        val certificate = SelfSignedCert.generate(key)

        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
        keyStore.load(null, null)
        val keyPassword = "atvremote".toCharArray()
        keyStore.setKeyEntry("key", key.rsaPrivateKey, keyPassword, arrayOf(certificate))

        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        factory.init(keyStore, keyPassword)
        val baseKeyManager = factory.keyManagers.firstOrNull { it is X509KeyManager }
            as? X509KeyManager ?: throw IOException("No X509 key manager available")

        val context = SSLContext.getInstance("TLS")
        context.init(
            arrayOf<KeyManager>(AnyCertKeyManager(baseKeyManager)),
            arrayOf<TrustManager>(AcceptAnyTrustManager),
            SecureRandom()
        )
        return context.socketFactory
    }

    /**
     * Exports TLS 1.3 keying material with the label AOSP uses for pairing
     * (`"adb-label"` including the trailing NUL from C's `sizeof`).
     *
     * The NUL means the regular `SSLSocket.exportKeyingMaterial` string API
     * (Java 9 / Android API 28+, where Conscrypt UTF-8 encodes the string)
     * still works, but some Conscrypt builds reject odd labels — so we first
     * try Conscrypt's static helper reflectively (the approach used by other
     * Android ADB libraries), then fall back to the SSLSocket method.
     */
    fun exportKeyingMaterial(socket: SSLSocket, length: Int): ByteArray {
        val label = "adb-label\u0000"
        try {
            val conscrypt = Class.forName("org.conscrypt.Conscrypt")
            val method = conscrypt.getMethod(
                "exportKeyingMaterial",
                SSLSocket::class.java,
                String::class.java,
                ByteArray::class.java,
                Int::class.javaPrimitiveType
            )
            val result = method.invoke(null, socket, label, null, length)
            if (result is ByteArray) return result
        } catch (_: Exception) {
            // Fall through to the standard SSLSocket API.
        }
        try {
            val method = SSLSocket::class.java.getMethod(
                "exportKeyingMaterial",
                String::class.java,
                ByteArray::class.java,
                Int::class.javaPrimitiveType
            )
            val result = method.invoke(socket, label, null, length)
            if (result is ByteArray) return result
        } catch (_: Exception) {
            // Reported below.
        }
        throw IOException(
            "This Android version cannot export TLS keying material, which wireless " +
                "pairing needs (Android 9 or newer is required)."
        )
    }

    /** Pins the socket to TLS 1.3 (adbd requires exactly TLS 1.3). */
    fun requireTls13(socket: SSLSocket) {
        try {
            socket.enabledProtocols = arrayOf("TLSv1.3")
        } catch (_: Exception) {
            // Platform without configurable protocols: negotiate defaults and
            // let the handshake itself decide (the TV will reject non-1.3).
        }
    }

    private const val ALIAS = "key"

    /**
     * Key manager that always offers our certificate for RSA client auth,
     * ignoring the server's (fingerprint-based) acceptable-issuer list.
     */
    private class AnyCertKeyManager(
        private val delegate: X509KeyManager
    ) : X509ExtendedKeyManager() {

        override fun chooseClientAlias(
            keyTypes: Array<out String>,
            issuers: Array<out Principal>?,
            socket: Socket?
        ): String? = if (keyTypes.any { it.contains("RSA", ignoreCase = true) }) ALIAS else null

        override fun getClientAliases(
            keyType: String,
            issuers: Array<out Principal>?
        ): Array<String>? = null

        override fun chooseServerAlias(
            keyType: String,
            issuers: Array<out Principal>?,
            socket: Socket?
        ): String? = null

        override fun getServerAliases(
            keyType: String,
            issuers: Array<out Principal>?
        ): Array<String>? = null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            delegate.getCertificateChain(alias)

        override fun getPrivateKey(alias: String?): PrivateKey? = delegate.getPrivateKey(alias)
    }

    /** Accepts any server certificate (wireless debugging uses self-signed certs). */
    private object AcceptAnyTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
