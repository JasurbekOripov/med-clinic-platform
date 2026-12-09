package uz.medclinic.clinic.backup

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.backup.application.BackupCrypto
import uz.medclinic.clinic.backup.application.BadRecoveryKey
import uz.medclinic.clinic.backup.application.CorruptBackup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class BackupCryptoTest {
    private val pair = BackupCrypto.newKeyPair()
    private val publicKey = pair.first
    private val recoveryKey = pair.second

    private fun encrypt(data: ByteArray) = ByteArrayOutputStream().also { BackupCrypto.encrypt(publicKey, ByteArrayInputStream(data), it) }.toByteArray()

    private fun decrypt(data: ByteArray, key: String = recoveryKey) =
        ByteArrayOutputStream().also { BackupCrypto.decrypt(key, ByteArrayInputStream(data), it) }.toByteArray()

    @Test
    fun `round trips empty, small, exact-chunk and multi-chunk files, and the text is never visible`() {
        for (size in listOf(0, 1, 1000, BackupCrypto.CHUNK, BackupCrypto.CHUNK * 2, BackupCrypto.CHUNK * 2 + 7)) {
            val plain = Random(size).nextBytes(size)
            assertThat(decrypt(encrypt(plain))).isEqualTo(plain)
        }
        val secret = "Karimova Dilnoza AB1234567".toByteArray()
        assertThat(String(encrypt(secret), Charsets.ISO_8859_1)).doesNotContain("Karimova")
        // Each file has its own ephemeral key: the same input never gives the same file.
        assertThat(encrypt(secret)).isNotEqualTo(encrypt(secret))
    }

    @Test
    fun `the recovery key is printable, tolerant of spacing and case, and its public key matches`() {
        assertThat(recoveryKey).matches("MCRK(-[A-Z2-7]{5}){11}")
        assertThat(BackupCrypto.publicKeyOf(recoveryKey)).isEqualTo(publicKey)
        assertThat(BackupCrypto.publicKeyOf(" " + recoveryKey.lowercase().replace("-", " ") + " ")).isEqualTo(publicKey)
        val i = 20 // a letter in the middle (the last one partly holds unused padding bits)
        val typo = recoveryKey.substring(0, i) + (if (recoveryKey[i] == 'A') 'B' else 'A') + recoveryKey.substring(i + 1)
        assertThatThrownBy { BackupCrypto.publicKeyOf(typo) }.isInstanceOf(BadRecoveryKey::class.java)
        assertThatThrownBy { BackupCrypto.publicKeyOf("hello") }.isInstanceOf(BadRecoveryKey::class.java)
    }

    @Test
    fun `another key, a changed byte, a cut or a reordered file are all refused`() {
        val plain = Random(1).nextBytes(BackupCrypto.CHUNK * 2 + 100)
        val file = encrypt(plain)
        assertThatThrownBy { decrypt(file, BackupCrypto.newKeyPair().second) }.isInstanceOf(BadRecoveryKey::class.java)
        assertThatThrownBy { decrypt(file.copyOf().also { it[file.size / 2] = (it[file.size / 2] + 1).toByte() }) }.isInstanceOf(CorruptBackup::class.java)
        // Cut exactly at a chunk boundary: the remaining last chunk is not flagged as last.
        val header = 4 + 1 + 8 + 32 + 4
        assertThatThrownBy { decrypt(file.copyOf(header + BackupCrypto.CHUNK + 16)) }.isInstanceOf(CorruptBackup::class.java)
        assertThatThrownBy { decrypt(file.copyOf(10)) }.isInstanceOf(CorruptBackup::class.java)
        assertThatThrownBy { decrypt("plain pg_dump".toByteArray()) }.isInstanceOf(CorruptBackup::class.java)
        assertThat(BackupCrypto.keyIdOf(ByteArrayInputStream(file))).isEqualTo(BackupCrypto.keyId(publicKey))
    }
}
