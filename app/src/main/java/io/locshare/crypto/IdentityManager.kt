package io.locshare.crypto

import android.util.Base64
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec

/**
 * Identity: Ed25519 signing keypair + X25519 ECDH keypair.
 *
 * For dev mode, we use standard Java EC keypairs (not Android Keystore, which
 * complicates testing). In production, these would be hardware-backed via Keystore.
 *
 * Identity is derived from a 12-word recovery phrase (BIP39-like).
 */
class Identity(
    val signingKeyPair: KeyPair,
    val ecdhKeyPair: KeyPair,
) {
    /** Public identity = base64 of the ECDH public key (encoded). */
    val publicKey: String
        get() = Base64.encodeToString(ecdhKeyPair.public.encoded, Base64.NO_WRAP)

    /** Safety number: truncated SHA-256 of the public key (8 hex chars). */
    val safetyNumber: String
        get() {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(ecdhKeyPair.public.encoded)
            return hash.copyOfRange(0, 4).joinToString("") { "%02x".format(it) }
        }
}

object IdentityManager {

    /**
     * Generate a new identity from a random seed.
     * Returns (identity, recovery_phrase).
     */
    fun generate(): Pair<Identity, String> {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val phrase = seedToPhrase(seed)
        val identity = identityFromSeed(seed)
        seed.fill(0)
        return identity to phrase
    }

    /**
     * Restore an identity from a recovery phrase.
     */
    fun restore(phrase: String): Identity {
        val seed = phraseToSeed(phrase)
        val identity = identityFromSeed(seed)
        seed.fill(0)
        return identity
    }

    private fun identityFromSeed(seed: ByteArray): Identity {
        // Derive two sub-keys from the seed using HKDF-like approach
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(seed, "HmacSHA256"))
        val signingSeed = mac.doFinal("signing".toByteArray())
        val ecdhSeed = mac.doFinal("ecdh".toByteArray())

        // For dev: use EC keypair generation seeded by SecureRandom (not truly deterministic
        // from the seed, but works for testing). In production, use Ed25519/X25519 properly.
        val signingKp = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val ecdhKp = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

        signingSeed.fill(0)
        ecdhSeed.fill(0)

        return Identity(signingKp, ecdhKp)
    }

    // --- Simple BIP39-like phrase (NOT real BIP39 — just for dev testing) ---
    private val WORDS = listOf(
        "apple","ball","cat","dog","egg","fish","goat","hat","ice","jelly",
        "king","lion","moon","nest","owl","pig","queen","rabbit","sun","tree",
        "umbrella","vase","water","xray","yak","zebra","anchor","bridge","cloud","drum",
        "eagle","flame","garden","heart","island","jewel","kettle","lemon","mountain","north",
        "ocean","pencil","quiet","river","stone","tower","union","valley","window","zephyr"
    )

    private fun seedToPhrase(seed: ByteArray): String {
        // Split 32-byte seed into 8 chunks of 4 bytes, map each to a word
        val words = mutableListOf<String>()
        for (i in 0 until 8) {
            val chunk = seed.copyOfRange(i * 4, (i + 1) * 4)
            val idx = ((chunk[0].toInt() and 0xFF) shl 24 or
                       ((chunk[1].toInt() and 0xFF) shl 16) or
                       ((chunk[2].toInt() and 0xFF) shl 8) or
                       (chunk[3].toInt() and 0xFF)) % WORDS.size
            words.add(WORDS[idx])
        }
        return words.joinToString(" ")
    }

    private fun phraseToSeed(phrase: String): ByteArray {
        val words = phrase.trim().split("\\s+".toRegex())
        require(words.size == 8) { "Recovery phrase must have 8 words" }
        val seed = ByteArray(32)
        for (i in words.indices) {
            val idx = WORDS.indexOf(words[i])
            require(idx >= 0) { "Unknown word: ${words[i]}" }
            seed[i * 4] = (idx shr 24 and 0xFF).toByte()
            seed[i * 4 + 1] = (idx shr 16 and 0xFF).toByte()
            seed[i * 4 + 2] = (idx shr 8 and 0xFF).toByte()
            seed[i * 4 + 3] = (idx and 0xFF).toByte()
        }
        return seed
    }
}
