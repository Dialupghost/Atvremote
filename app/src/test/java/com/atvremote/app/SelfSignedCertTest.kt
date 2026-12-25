package com.atvremote.app

import com.atvremote.app.adb.AndroidKey
import com.atvremote.app.adb.SelfSignedCert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.security.interfaces.RSAPublicKey

class SelfSignedCertTest {

    @Test
    fun generatedCertificateParsesAndVerifies() {
        val dir = Files.createTempDirectory("cert-test").toFile()
        try {
            val key = AndroidKey.loadOrCreate(dir)
            val cert = SelfSignedCert.generate(key)

            // Subject matches AOSP's generator (C=US, O=Android, CN=Adb).
            val subject = cert.subjectX500Principal.name
            assertTrue(subject.contains("CN=Adb"))
            assertTrue(subject.contains("O=Android"))
            assertTrue(subject.contains("C=US"))

            // Self-signed: verifies with its own public key.
            cert.verify(cert.publicKey)

            // The embedded public key is exactly our ADB key.
            val certPub = cert.publicKey as RSAPublicKey
            assertEquals(key.rsaPublicKey.modulus, certPub.modulus)
            assertEquals(key.rsaPublicKey.publicExponent, certPub.publicExponent)

            // SHA256withRSA + 10-year-ish validity.
            assertEquals("SHA256withRSA", cert.sigAlgName)
            val validityMs = cert.notAfter.time - cert.notBefore.time
            val tenYearsMs = 10L * 365 * 24 * 3600 * 1000
            assertTrue(validityMs in (tenYearsMs - 1000)..(tenYearsMs + 1000))
        } finally {
            dir.deleteRecursively()
        }
    }
}
