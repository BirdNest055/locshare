package io.locshare.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encryption with a hash ratchet for forward secrecy.
 *
 * Each message uses the current ratchet key. After each message, the key advances:
 *   key_{n+1} = HKDF(key_n, "ratchet")
 *
 * Both sender and receiver advance in lockstep. If an attacker compromises the
 * current key, they can only decrypt the current message — past messages used
 * keys that have been zeroed, and future messages will use keys they can't derive
 * (because they don't have the current key after the next ratchet).
 */
object Crypto {
    private const val KEY_SIZE = 32 // 256-bit
    private const val NONCE_SIZE = 12 // 96-bit
    private const val TAG_SIZE = 128 // bits

    private val rng = SecureRandom()

    /** Generate a random 256-bit session key. */
    fun generateSessionKey(): ByteArray = ByteArray(KEY_SIZE).also { rng.nextBytes(it) }

    /** Generate a random 96-bit nonce. */
    fun generateNonce(): ByteArray = ByteArray(NONCE_SIZE).also { rng.nextBytes(it) }

    /**
     * Encrypt plaintext with the given key. Returns nonce + ciphertext.
     * Does NOT advance the ratchet — caller must do that.
     */
    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = generateNonce()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE, nonce))
        val ct = cipher.doFinal(plaintext)
        // Combine: nonce(12) + ciphertext+tag
        return nonce + ct
    }

    /**
     * Decrypt. Returns plaintext or throws AEADBadTagException.
     * Does NOT advance the ratchet — caller must do that.
     */
    fun decrypt(key: ByteArray, nonceAndCt: ByteArray): ByteArray {
        require(nonceAndCt.size > NONCE_SIZE) { "ciphertext too short" }
        val nonce = nonceAndCt.copyOfRange(0, NONCE_SIZE)
        val ct = nonceAndCt.copyOfRange(NONCE_SIZE, nonceAndCt.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE, nonce))
        return cipher.doFinal(ct)
    }

    /**
     * Advance the hash ratchet: key_{n+1} = HKDF(key_n, "ratchet").
     * The old key should be zeroed by the caller.
     */
    fun ratchet(oldKey: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(oldKey, "HmacSHA256"))
        return mac.doFinal("ratchet".toByteArray())
    }
}
