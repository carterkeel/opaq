package app.opaq.core.crypto

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/**
 * ML-KEM-768 from CryptoKit (iOS 26+). CryptoKit is Swift-only, so the app sets [MlKemPlatform.bridge]
 * at launch (`CryptoKitMlKem` in iosApp); on older iOS nothing is set and [available] stays false.
 */
actual object MlKem {
    private fun bridge(): MlKemBridge = checkNotNull(MlKemPlatform.bridge) { "ML-KEM isn't available on this phone" }

    actual val available: Boolean get() = MlKemPlatform.bridge != null

    actual fun publicKey(seed: ByteArray): ByteArray {
        require(seed.size == MlKemSizes.SEED) { "ML-KEM seed must be ${MlKemSizes.SEED} bytes" }
        val out = checkNotNull(bridge().publicKey(seed.toNSData())) { "ML-KEM key generation failed" }.toByteArray()
        check(out.size == MlKemSizes.PUBLIC_KEY) { "ML-KEM key generation failed" }
        return out
    }

    actual fun encapsulate(publicKey: ByteArray): KemOutput {
        require(publicKey.size == MlKemSizes.PUBLIC_KEY) { "ML-KEM public key must be ${MlKemSizes.PUBLIC_KEY} bytes" }
        val out = requireNotNull(bridge().encapsulate(publicKey.toNSData())) { "Invalid ML-KEM public key" }.toByteArray()
        check(out.size == MlKemSizes.CIPHERTEXT + MlKemSizes.SHARED_SECRET) { "ML-KEM encapsulation failed" }
        return KemOutput(out.copyOfRange(0, MlKemSizes.CIPHERTEXT), out.copyOfRange(MlKemSizes.CIPHERTEXT, out.size))
    }

    actual fun decapsulate(seed: ByteArray, ciphertext: ByteArray): ByteArray {
        require(seed.size == MlKemSizes.SEED) { "ML-KEM seed must be ${MlKemSizes.SEED} bytes" }
        require(ciphertext.size == MlKemSizes.CIPHERTEXT) { "ML-KEM ciphertext must be ${MlKemSizes.CIPHERTEXT} bytes" }
        val out = checkNotNull(bridge().decapsulate(seed.toNSData(), ciphertext.toNSData())) { "ML-KEM decapsulation failed" }.toByteArray()
        check(out.size == MlKemSizes.SHARED_SECRET) { "ML-KEM decapsulation failed" }
        return out
    }
}

/**
 * What the app's Swift code provides (CryptoKit's `MLKEM768`). Keys are 64-byte seeds (d || z) and
 * 1,184-byte encapsulation keys; [encapsulate] returns the 1,088-byte ciphertext followed by the
 * 32-byte shared secret. Each returns null if CryptoKit refuses the input.
 */
interface MlKemBridge {
    fun publicKey(seed: NSData): NSData?
    fun encapsulate(publicKey: NSData): NSData?
    fun decapsulate(seed: NSData, ciphertext: NSData): NSData?
}

/** Set once at launch by the iOS app, on iOS 26 and later. */
object MlKemPlatform {
    var bridge: MlKemBridge? = null
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
