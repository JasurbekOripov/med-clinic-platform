package uz.medclinic.license

import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.SignatureException

/** Raw Ed25519 sign/verify shared by licenses and vendor commands (JDK provider only). */
internal object Ed25519Signatures {
    private const val ALGORITHM = "Ed25519"
    private const val SIGNATURE_BYTES = 64

    fun sign(key: PrivateKey, data: ByteArray): ByteArray = Signature.getInstance(ALGORITHM).run {
        initSign(key)
        update(data)
        sign()
    }

    fun verify(key: PublicKey, data: ByteArray, signature: ByteArray): Boolean {
        if (signature.size != SIGNATURE_BYTES) return false
        return try {
            Signature.getInstance(ALGORITHM).run {
                initVerify(key)
                update(data)
                verify(signature)
            }
        } catch (_: SignatureException) {
            false
        }
    }
}
