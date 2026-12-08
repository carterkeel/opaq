package app.opaq.core.crypto

/**
 * ML-KEM-768 (FIPS 203), the post-quantum half of the hybrid sealed DMs.
 *
 * Android: BouncyCastle. iOS 26 and later: CryptoKit, through a small Swift bridge the app hands
 * the shared code at launch ([MlKem.available] is false before that, and on older iOS). Nothing is
 * implemented by hand.
 *
 * A private key is kept as its 64-byte seed (d || z, FIPS 203's ML-KEM.KeyGen_internal input), which
 * both libraries take, so a backup restores the same key on either platform.
 */
expect object MlKem {
    /** Whether this phone can use ML-KEM. False on iOS before 26: those phones use the classical seal only. */
    val available: Boolean

    /** The encapsulation key (1,184 bytes) for a 64-byte seed. */
    fun publicKey(seed: ByteArray): ByteArray

    /** A fresh shared secret and its ciphertext for [publicKey]. Throws on a malformed key. */
    fun encapsulate(publicKey: ByteArray): KemOutput

    /** The shared secret in [ciphertext], for the key with [seed]. */
    fun decapsulate(seed: ByteArray, ciphertext: ByteArray): ByteArray
}

class KemOutput(val ciphertext: ByteArray, val sharedSecret: ByteArray)

object MlKemSizes {
    const val SEED = 64
    const val PUBLIC_KEY = 1184
    const val CIPHERTEXT = 1088
    const val SHARED_SECRET = 32
}
