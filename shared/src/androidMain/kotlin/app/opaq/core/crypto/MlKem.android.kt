package app.opaq.core.crypto

import org.bouncycastle.pqc.crypto.mlkem.MLKEMExtractor
import org.bouncycastle.pqc.crypto.mlkem.MLKEMGenerator
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters
import java.security.SecureRandom

/** ML-KEM-768 from BouncyCastle's low-level API (FIPS 203 final, checked in CryptoTest). */
actual object MlKem {
    private val random = SecureRandom()

    actual val available: Boolean = true

    private fun privateKey(seed: ByteArray): MLKEMPrivateKeyParameters {
        require(seed.size == MlKemSizes.SEED) { "ML-KEM seed must be ${MlKemSizes.SEED} bytes" }
        return MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, seed)
    }

    actual fun publicKey(seed: ByteArray): ByteArray = privateKey(seed).publicKey

    actual fun encapsulate(publicKey: ByteArray): KemOutput {
        require(publicKey.size == MlKemSizes.PUBLIC_KEY) { "ML-KEM public key must be ${MlKemSizes.PUBLIC_KEY} bytes" }
        val result = MLKEMGenerator(random).generateEncapsulated(MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, publicKey))
        return KemOutput(result.encapsulation, result.secret)
    }

    actual fun decapsulate(seed: ByteArray, ciphertext: ByteArray): ByteArray {
        require(ciphertext.size == MlKemSizes.CIPHERTEXT) { "ML-KEM ciphertext must be ${MlKemSizes.CIPHERTEXT} bytes" }
        return MLKEMExtractor(privateKey(seed)).extractSecret(ciphertext)
    }
}
