package io.github.meldgrove.health.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Encryption of what leaves the phone. docs/sync.md, "Encryption". [key] is 32 bytes as base64url. */
class Box(key: String) {
    // HKDF-SHA256 with an empty salt; one round gives the 32 bytes.
    private val secret = hmac(ByteArray(32), Base64.getUrlDecoder().decode(key).also { require(it.size == 32) { "Not a key" } })
    private fun derive(purpose: String) = hmac(secret, "meldgrove-health $purpose".toByteArray() + 1)

    private val packages = SecretKeySpec(derive("packages $FORMAT"), "AES")

    /** Lets the phone put packages into the mailbox. The mailbox itself only knows its hash. */
    val writeToken: String = Base64.getUrlEncoder().withoutPadding().encodeToString(derive("write"))

    fun seal(text: String): ByteArray {
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
        return encrypt(pad(zipped), null)
    }

    /** Null if it was not made with this key or has another format. */
    fun open(sealed: ByteArray): String? = try {
        require(sealed.firstOrNull() == FORMAT.toByte())
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.DECRYPT_MODE, packages, GCMParameterSpec(128, sealed, 1, 12))
        cipher.updateAAD(LABEL)
        val padded = cipher.doFinal(sealed, 13, sealed.size - 13)
        GZIPInputStream(ByteArrayInputStream(padded, 4, ByteBuffer.wrap(padded).int)).readBytes().decodeToString()
    } catch (_: java.security.GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** [nonce] is random unless a test gives one. */
    internal fun encrypt(plain: ByteArray, nonce: ByteArray?): ByteArray {
        val cipher = Cipher.getInstance(AES)
        if (nonce == null) cipher.init(Cipher.ENCRYPT_MODE, packages) else cipher.init(Cipher.ENCRYPT_MODE, packages, GCMParameterSpec(128, nonce))
        cipher.updateAAD(LABEL)
        return byteArrayOf(FORMAT.toByte()) + cipher.iv + cipher.doFinal(plain)
    }

    companion object {
        /** The first byte of a package. It stands for one algorithm with a key of its own. */
        const val FORMAT = 2
        private const val AES = "AES/GCM/NoPadding"
        private const val BLOCK = 4096
        private val LABEL = "meldgrove-health package $FORMAT".toByteArray()

        /** The length, the content, and zeros up to a multiple of [BLOCK], so the size says little. */
        internal fun pad(content: ByteArray): ByteArray =
            ByteBuffer.allocate((4 + content.size + BLOCK - 1) / BLOCK * BLOCK).putInt(content.size).put(content).array()

        private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }
    }
}
