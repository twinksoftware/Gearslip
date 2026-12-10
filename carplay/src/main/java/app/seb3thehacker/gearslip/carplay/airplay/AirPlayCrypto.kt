package app.seb3thehacker.gearslip.carplay.airplay

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The cryptography AirPlay pairing and its encrypted channels use (HomeKit-style pair-setup and
 * pair-verify, then ChaCha20-Poly1305 on the control channel and AES-CTR or ChaCha20 on the
 * streams).
 *
 * Written for Gearslip. The hashes, HKDF and the ciphers are Android's own (javax.crypto, which
 * has ChaCha20-Poly1305 from API 28). Curve25519 keys and Ed25519 signatures come from
 * BouncyCastle's lightweight classes, since Android only gained them later than Gearslip's
 * minimum; no security provider is registered, so Android Auto's TLS is untouched.
 */
object AirPlayCrypto {
    private const val NONCE_SIZE = 12
    private val random = SecureRandom()

    class X25519KeyPair(
        val privateKey: ByteArray,
        val publicKey: ByteArray,
    )

    class Ed25519KeyPair(
        val privateKey: ByteArray,
        val publicKey: ByteArray,
    )

    // --- Curve25519 key agreement ----------------------------------------------------------

    fun x25519Generate(): X25519KeyPair {
        val key = X25519PrivateKeyParameters(random)
        return X25519KeyPair(key.encoded, key.generatePublicKey().encoded)
    }

    /** The shared secret between our private key and the peer's public key (32 raw bytes each). */
    fun x25519Shared(
        privateKeyRaw: ByteArray,
        peerPublicKeyRaw: ByteArray,
    ): ByteArray {
        val secret = ByteArray(X25519PrivateKeyParameters.SECRET_SIZE)
        X25519PrivateKeyParameters(privateKeyRaw, 0)
            .generateSecret(X25519PublicKeyParameters(peerPublicKeyRaw, 0), secret, 0)
        return secret
    }

    // --- Ed25519 signatures ------------------------------------------------------------------

    fun ed25519Generate(): Ed25519KeyPair {
        val key = Ed25519PrivateKeyParameters(random)
        return Ed25519KeyPair(key.encoded, key.generatePublicKey().encoded)
    }

    fun ed25519PublicKey(privateKeyRaw: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(privateKeyRaw, 0).generatePublicKey().encoded

    fun ed25519Sign(
        privateKeyRaw: ByteArray,
        data: ByteArray,
    ): ByteArray =
        Ed25519Signer().run {
            init(true, Ed25519PrivateKeyParameters(privateKeyRaw, 0))
            update(data, 0, data.size)
            generateSignature()
        }

    /** False for a bad signature and for a key or signature that isn't even well formed. */
    fun ed25519Verify(
        publicKeyRaw: ByteArray,
        data: ByteArray,
        signature: ByteArray,
    ): Boolean =
        runCatching {
            Ed25519Signer().run {
                init(false, Ed25519PublicKeyParameters(publicKeyRaw, 0))
                update(data, 0, data.size)
                verifySignature(signature)
            }
        }.getOrDefault(false)

    // --- Hashing and key derivation ----------------------------------------------------------

    fun sha512(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-512")
        for (part in parts) digest.update(part)
        return digest.digest()
    }

    /** RFC 5869 HKDF with HMAC-SHA512: extract with [salt], then expand [info] to [length] bytes. */
    fun hkdfSha512(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = 32,
    ): ByteArray {
        val hashLength = 64
        require(length in 1..255 * hashLength) { "HKDF length $length out of range" }
        val extract = Mac.getInstance("HmacSHA512")
        // An empty salt means a block of zeros (RFC 5869 section 2.2); SecretKeySpec refuses empty keys.
        extract.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(hashLength) else salt, "HmacSHA512"))
        val prk = extract.doFinal(inputKeyMaterial)

        val expand = Mac.getInstance("HmacSHA512")
        expand.init(SecretKeySpec(prk, "HmacSHA512"))
        val out = ByteArray(length)
        var block = ByteArray(0)
        var written = 0
        var counter = 1
        while (written < length) {
            expand.update(block)
            expand.update(info)
            expand.update(counter.toByte())
            block = expand.doFinal()
            val take = minOf(block.size, length - written)
            block.copyInto(out, written, 0, take)
            written += take
            counter++
        }
        return out
    }

    // --- Ciphers -----------------------------------------------------------------------------

    /**
     * AES-128 in counter mode with a big-endian 128-bit counter. One instance per stream: the
     * counter carries on from one frame to the next, so making a new one per frame would repeat
     * the keystream the receiver isn't expecting.
     */
    class Aes128CtrStream(
        key: ByteArray,
        iv: ByteArray,
    ) {
        private val cipher: Cipher =
            Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            }

        /** XORs the next stretch of keystream into [data], in place (encrypting and decrypting alike). */
        @Synchronized
        fun applyKeystream(data: ByteArray) {
            if (data.isEmpty()) return
            val produced = cipher.update(data, 0, data.size, data, 0)
            check(produced == data.size) { "AES-CTR returned $produced of ${data.size} bytes" }
        }
    }

    /** ChaCha20-Poly1305: returns the ciphertext with its 16-byte tag on the end. */
    fun chachaSeal(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray = chacha(Cipher.ENCRYPT_MODE, key, nonce, plaintext, aad)

    /** Opens [chachaSeal]'s output; throws when the tag doesn't match. */
    fun chachaOpen(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray = chacha(Cipher.DECRYPT_MODE, key, nonce, ciphertextAndTag, aad)

    private fun chacha(
        mode: Int,
        key: ByteArray,
        nonce: ByteArray,
        input: ByteArray,
        aad: ByteArray,
    ): ByteArray {
        require(nonce.size == NONCE_SIZE) { "ChaCha20-Poly1305 needs a $NONCE_SIZE-byte nonce" }
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(input)
    }

    /** A counter nonce: four zero bytes, then [counter] as eight little-endian bytes. */
    fun nonce64(counter: Long): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        for (i in 0 until 8) nonce[4 + i] = (counter ushr (8 * i)).toByte()
        return nonce
    }

    /** A pairing-message nonce: four zero bytes, then up to eight ASCII bytes of [label] ("PS-Msg05"). */
    fun nonceLabel(label: String): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        val ascii = label.toByteArray(Charsets.US_ASCII)
        ascii.copyInto(nonce, 4, 0, minOf(ascii.size, 8))
        return nonce
    }
}
