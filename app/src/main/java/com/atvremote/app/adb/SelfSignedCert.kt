package com.atvremote.app.adb

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds the self-signed X.509 certificate the phone presents during ADB
 * wireless-debugging TLS connections.
 *
 * This mirrors AOSP's `GenerateX509Certificate` (crypto/x509_generator.cpp):
 * version 3, serial 1, issuer == subject == C=US / O=Android / CN=Adb,
 * 10-year validity, SHA-256 with RSA, and the basicConstraints / keyUsage /
 * subjectKeyIdentifier extensions. The TV only extracts the public key from
 * the certificate and compares it with the paired key, but producing the same
 * shape as AOSP keeps every implementation happy.
 *
 * The DER encoding is assembled by hand (no BouncyCastle dependency) and the
 * TBS bytes are signed with [AndroidKey.signSha256]. Pure JVM so it can be
 * unit-tested off-device.
 */
object SelfSignedCert {

    fun generate(
        key: AndroidKey,
        notBefore: Date = Date(),
        lifetimeMs: Long = 10L * 365L * 24L * 3600L * 1000L
    ): X509Certificate {
        val publicKey = key.rsaPublicKey
        val rsaPublicKeyDer = rsaPublicKeyDer(publicKey)

        val subject = distinguishedName()
        val validity = sequence(utcTime(notBefore), utcTime(Date(notBefore.time + lifetimeMs)))
        val spki = sequence(
            algorithmIdentifier(OID_RSA_ENCRYPTION),
            bitString(rsaPublicKeyDer)
        )
        val extensions = sequence(
            extension(OID_BASIC_CONSTRAINTS, critical = true, value = sequence(booleanTrue())),
            extension(
                OID_KEY_USAGE,
                critical = true,
                // digitalSignature (bit 0) + keyCertSign (bit 5) + cRLSign (bit 6),
                // 7 meaningful bits -> 1 unused bit.
                value = bitString(byteArrayOf(0x01, 0x86.toByte()), includeUnusedByte = false)
            ),
            extension(
                OID_SUBJECT_KEY_IDENTIFIER,
                critical = false,
                value = octetString(MessageDigest.getInstance("SHA-1").digest(rsaPublicKeyDer))
            )
        )

        val tbs = sequence(
            tlv(0xA0, integer(BigInteger.TWO)),          // [0] EXPLICIT version: v3
            integer(BigInteger.ONE),                      // serialNumber = 1
            algorithmIdentifier(OID_SHA256_WITH_RSA),     // signature algorithm
            subject,                                      // issuer
            validity,
            subject,                                      // subject
            spki,
            tlv(0xA3, extensions)                         // [3] EXPLICIT extensions
        )

        val signature = key.signSha256(tbs)
        val certificate = sequence(
            tbs,
            algorithmIdentifier(OID_SHA256_WITH_RSA),
            bitString(signature)
        )

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(certificate)) as X509Certificate
    }

    // -- Building blocks -------------------------------------------------------

    private fun distinguishedName(): ByteArray = sequence(
        setOf(sequence(oid(OID_C), printableString("US"))),
        setOf(sequence(oid(OID_O), printableString("Android"))),
        setOf(sequence(oid(OID_CN), printableString("Adb")))
    )

    private fun rsaPublicKeyDer(publicKey: RSAPublicKey): ByteArray = sequence(
        integer(publicKey.modulus),
        integer(publicKey.publicExponent)
    )

    private fun algorithmIdentifier(oidContent: ByteArray): ByteArray =
        sequence(oid(oidContent), tlv(0x05, ByteArray(0))) // OID + NULL parameters

    private fun extension(oidContent: ByteArray, critical: Boolean, value: ByteArray): ByteArray {
        val parts = mutableListOf(oid(oidContent))
        if (critical) parts.add(booleanTrue())
        parts.add(octetString(value))
        return sequence(*parts.toTypedArray())
    }

    // -- DER primitives --------------------------------------------------------

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArray(1 + derLength(content.size).size + content.size)
        out[0] = tag.toByte()
        derLength(content.size).copyInto(out, 1)
        content.copyInto(out, 1 + derLength(content.size).size)
        return out
    }

    private fun derLength(length: Int): ByteArray {
        if (length < 128) return byteArrayOf(length.toByte())
        val bytes = mutableListOf<Byte>()
        var remaining = length
        while (remaining > 0) {
            bytes.add(0, (remaining and 0xFF).toByte())
            remaining = remaining ushr 8
        }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun sequence(vararg parts: ByteArray): ByteArray =
        tlv(0x30, concat(parts))

    private fun setOf(content: ByteArray): ByteArray = tlv(0x31, content)

    private fun oid(content: ByteArray): ByteArray = tlv(0x06, content)

    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())

    private fun booleanTrue(): ByteArray = tlv(0x01, byteArrayOf(0xFF.toByte()))

    private fun printableString(text: String): ByteArray =
        tlv(0x13, text.toByteArray(Charsets.US_ASCII))

    private fun octetString(content: ByteArray): ByteArray = tlv(0x04, content)

    /**
     * BIT STRING. By default a 0x00 "unused bits" prefix is added before
     * [content]. When [includeUnusedByte] is false, [content] must already
     * start with the unused-bits count byte (used for the keyUsage value).
     */
    private fun bitString(content: ByteArray, includeUnusedByte: Boolean = true): ByteArray =
        if (includeUnusedByte) tlv(0x03, byteArrayOf(0) + content) else tlv(0x03, content)

    private fun utcTime(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return tlv(0x17, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            part.copyInto(out, offset)
            offset += part.size
        }
        return out
    }

    // OID content bytes (without tag/length).
    private val OID_RSA_ENCRYPTION = byteArrayOf(
        0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01
    )
    private val OID_SHA256_WITH_RSA = byteArrayOf(
        0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B
    )
    private val OID_C = byteArrayOf(0x55, 0x04, 0x06)
    private val OID_O = byteArrayOf(0x55, 0x04, 0x0A)
    private val OID_CN = byteArrayOf(0x55, 0x04, 0x03)
    private val OID_BASIC_CONSTRAINTS = byteArrayOf(0x55, 0x1D, 0x13)
    private val OID_KEY_USAGE = byteArrayOf(0x55, 0x1D, 0x0F)
    private val OID_SUBJECT_KEY_IDENTIFIER = byteArrayOf(0x55, 0x1D, 0x0E)
}
