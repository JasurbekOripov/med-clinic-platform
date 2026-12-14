package uz.medclinic.vendor.licensing

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import uz.medclinic.license.Ed25519Keys
import uz.medclinic.license.LicensePayload
import uz.medclinic.license.LicenseVerification
import uz.medclinic.license.LicenseVerifier
import uz.medclinic.vendor.licensing.infrastructure.LicensingProperties
import uz.medclinic.vendor.licensing.infrastructure.SigningKeyGenerator
import uz.medclinic.vendor.licensing.infrastructure.SigningKeys
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID

class SigningKeyGeneratorTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `creates a key the app loads and a keyring line a clinic build verifies licenses with`() {
        val folder = dir.resolve("keys")

        val line = SigningKeyGenerator.generate(folder, "vk-2026-1")

        assertThat(Files.readString(folder.resolve(SigningKeyGenerator.KEYRING_LINE_FILE)).trim()).isEqualTo(line)
        val keys = SigningKeys(LicensingProperties(LicensingProperties.Signing(
            keyId = "vk-2026-1", privateKeyPath = folder.resolve(SigningKeyGenerator.PRIVATE_FILE).toString())))
        val (keyId, base64) = line.split("=", limit = 2)
        assertThat(keyId).isEqualTo("vk-2026-1")
        val clinicKeyring = mapOf(keyId to Ed25519Keys.publicKeyFromBase64(base64))
        val license = keys.signer.sign(payload()).fileBytes()
        assertThat(LicenseVerifier(clinicKeyring).verify(license)).isInstanceOf(LicenseVerification.Valid::class.java)
        assertThat(Files.readString(folder.resolve(SigningKeyGenerator.PRIVATE_FILE))).doesNotContain(base64)
    }

    @Test
    fun `never replaces an existing key`() {
        val first = SigningKeyGenerator.generate(dir, "vk-1")
        val privateKey = Files.readString(dir.resolve(SigningKeyGenerator.PRIVATE_FILE))

        assertThatThrownBy { SigningKeyGenerator.generate(dir, "vk-2") }.isInstanceOf(FileAlreadyExistsException::class.java)

        assertThat(Files.readString(dir.resolve(SigningKeyGenerator.PRIVATE_FILE))).isEqualTo(privateKey)
        assertThat(Files.readString(dir.resolve(SigningKeyGenerator.KEYRING_LINE_FILE)).trim()).isEqualTo(first)
    }

    @Test
    fun `refuses a half key pair left from an earlier attempt`() {
        Files.writeString(dir.resolve(SigningKeyGenerator.PUBLIC_FILE), "stale")

        assertThatThrownBy { SigningKeyGenerator.generate(dir, "vk-1") }.isInstanceOf(FileAlreadyExistsException::class.java)
        assertThat(dir.resolve(SigningKeyGenerator.PRIVATE_FILE)).doesNotExist()
    }

    @Test
    fun `rejects a key id that would break the keyring file`() {
        listOf("", "vk 1", "vk=1", "#vk", "x".repeat(65)).forEach { id ->
            assertThatThrownBy { SigningKeyGenerator.generate(dir, id) }.isInstanceOf(IllegalArgumentException::class.java)
        }
        assertThat(Files.list(dir).use { it.count() }).isZero()
    }

    private fun payload() = LicensePayload(
        licenseId = UUID(0, 1), serial = 1, clinicId = UUID(0, 2), clinicCode = "CL-0001", clinicName = "Test",
        plan = "STANDARD", modules = listOf("LAB"), maxUsers = 5, maxBranches = 1,
        validFrom = Instant.parse("2026-01-01T00:00:00Z"), validUntil = Instant.parse("2027-01-01T00:00:00Z"),
        expiryGraceDays = 7, issuedAt = Instant.parse("2026-01-01T00:00:00Z"),
    )
}
