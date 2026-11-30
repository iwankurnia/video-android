package com.iwankurnia.video.feature.network.nas

import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * sshj asks the JCA for provider "BC"; on Android that is the platform's stripped BouncyCastle (no
 * X25519, Ed25519), so modern servers fail key exchange. Swaps in the app's full one, once.
 */
object Crypto {
    @Volatile private var done = false

    fun ensure() {
        if (done) return
        synchronized(this) {
            if (done) return
            val existing = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
            if (existing == null || existing.javaClass != BouncyCastleProvider::class.java) {
                val position = Security.getProviders().indexOfFirst { it.name == BouncyCastleProvider.PROVIDER_NAME }
                Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                val full = BouncyCastleProvider()
                if (position >= 0) Security.insertProviderAt(full, position + 1) else Security.addProvider(full)
            }
            done = true
        }
    }
}

/** SSH host keys: the first key is pinned (by Files, or by Video when Files has none yet), after that only that key. */
object HostKeyDecision {
    sealed interface Result {
        data class FirstUse(val fingerprint: String) : Result
        data object Match : Result
        data class Mismatch(val expected: String, val presented: String) : Result
    }

    fun decide(pinned: String?, presented: String): Result = when {
        pinned.isNullOrBlank() -> Result.FirstUse(presented)
        same(pinned, presented) -> Result.Match
        else -> Result.Mismatch(pinned, presented)
    }

    /** "SHA256:abc…" compare exactly (base64 is case-sensitive); prefix and padding optional. */
    fun same(a: String, b: String): Boolean = normalise(a) == normalise(b)

    private fun normalise(fp: String): String = fp.trim().removePrefix("SHA256:").trimEnd('=')

    fun fingerprint(keyBlob: ByteArray): String =
        "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(keyBlob))

    fun fingerprint(key: PublicKey): String = fingerprint(Buffer.PlainBuffer().putPublicKey(key).compactData)
}

/** sshj's hook into [HostKeyDecision]. */
class PinnedHostKeyVerifier(private val pinned: String?) : HostKeyVerifier {
    @Volatile var presented: String? = null
        private set

    @Volatile var mismatch: Boolean = false
        private set

    override fun verify(hostname: String?, port: Int, key: PublicKey): Boolean {
        val fp = HostKeyDecision.fingerprint(key)
        presented = fp
        return when (HostKeyDecision.decide(pinned, fp)) {
            is HostKeyDecision.Result.Mismatch -> {
                mismatch = true
                false
            }
            else -> true
        }
    }

    override fun findExistingAlgorithms(hostname: String?, port: Int): List<String> = emptyList()
}

/** Certificate pins for WebDAV servers with their own certificate (Files hands them over lower-case hex). */
object CertPins {
    fun sha256Hex(der: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02X".format(it) }

    /** Accepts "7c:41:9e…", "7C 41 9E…" or plain hex. */
    fun normalise(pin: String): String = pin.filter { it.isLetterOrDigit() }.uppercase()

    fun matches(der: ByteArray, pin: String): Boolean {
        val p = normalise(pin)
        return p.length == 64 && MessageDigest.isEqual(sha256Hex(der).toByteArray(), p.toByteArray())
    }
}

/** Trusts exactly one certificate, by its SHA-256, and nothing else. */
class PinnedTrustManager(private val pin: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No certificate.")
        if (!CertPins.matches(leaf.encoded, pin)) throw PinMismatchException(CertPins.sha256Hex(leaf.encoded))
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException("Not a server.")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    fun sslContext(): SSLContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@PinnedTrustManager), SecureRandom()) }

    /** The pin already proves who the server is, so the name in the certificate need not match. */
    fun hostnameVerifier(fallback: HostnameVerifier): HostnameVerifier = HostnameVerifier { host, session ->
        val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
        if (leaf != null && CertPins.matches(leaf.encoded, pin)) true else fallback.verify(host, session)
    }
}
