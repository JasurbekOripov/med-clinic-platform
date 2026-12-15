package uz.medclinic.license

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.Base64
import java.util.UUID

class VendorCommandsTest {
    private val keys = Ed25519Keys.generate()
    private val signer = VendorCommandSigner("vk-test-1", keys.private)
    private val verifier = VendorCommandVerifier(mapOf("vk-test-1" to keys.public))
    private val now = Instant.parse("2026-12-15T10:00:00Z")
    private val commandId = UUID.fromString("0193a000-0000-7000-8000-0000000000c1")

    private fun payload(clinicId: UUID = LicenseFixtures.CLINIC_ID, expiresAt: Instant = now.plusSeconds(3600)) = VendorCommandPayload(
        commandId = commandId, clinicId = clinicId, type = VendorCommandTypes.SET_OWNER_PASSWORD,
        passwordHash = "{bcrypt}\$2a\$10\$abcdefghijklmnopqrstuuJmQbLwFQf0z9aWrOBy9a0m1n2o3p4q5", issuedAt = now.plusMillis(456), expiresAt = expiresAt,
    )

    private fun verify(signed: SignedVendorCommand, keyId: String = signed.keyId, clinicId: UUID = LicenseFixtures.CLINIC_ID, at: Instant = now) =
        verifier.verify(keyId, signed.payloadBase64, signed.signatureBase64, clinicId, at)

    @Test
    fun `round trip returns the payload with second precision`() {
        val result = verify(signer.sign(payload()))

        assertThat(result).isInstanceOf(VendorCommandVerification.Valid::class.java)
        val parsed = (result as VendorCommandVerification.Valid).payload
        assertThat(parsed.commandId).isEqualTo(commandId)
        assertThat(parsed.issuedAt).isEqualTo(now)
        assertThat(parsed.passwordHash).startsWith("{bcrypt}")
    }

    @Test
    fun `tampered payload, foreign key and unknown key id are rejected, with the claimed id for reporting`() {
        val signed = signer.sign(payload())
        val tampered = String(signed.payloadBytes).replace("SET_OWNER_PASSWORD", "SET_VENDOR_SUPPORT_PASSWORD").toByteArray()

        assertThat(verifier.verify("vk-test-1", b64(tampered), signed.signatureBase64, LicenseFixtures.CLINIC_ID, now))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.BAD_SIGNATURE, commandId))
        assertThat(verify(VendorCommandSigner("vk-test-1", Ed25519Keys.generate().private).sign(payload())))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.BAD_SIGNATURE, commandId))
        assertThat(verify(signed, keyId = "vk-other"))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.UNKNOWN_KEY, commandId))
    }

    @Test
    fun `a command for another clinic or past its expiry is rejected`() {
        assertThat(verify(signer.sign(payload(clinicId = UUID.randomUUID()))))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.WRONG_CLINIC, commandId))
        assertThat(verify(signer.sign(payload(expiresAt = now))))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.EXPIRED, commandId))
    }

    @Test
    fun `a signed license is never accepted as a command`() {
        val license = LicenseSigner("vk-test-1", keys.private).sign(LicenseFixtures.payload())

        val result = verifier.verify("vk-test-1", b64(license.payloadBytes), b64(license.signature), LicenseFixtures.CLINIC_ID, now)

        assertThat(result).isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.MALFORMED, null))
    }

    @Test
    fun `a signed command is never accepted as a license`() {
        val command = signer.sign(payload())
        val file = """{"format":"medclinic.license","formatVersion":1,"algorithm":"Ed25519","keyId":"vk-test-1",""" +
            """"payload":"${command.payloadBase64}","signature":"${command.signatureBase64}"}"""

        val result = LicenseVerifier(mapOf("vk-test-1" to keys.public)).verify(file.toByteArray())

        assertThat(result).isInstanceOf(LicenseVerification.Invalid::class.java)
    }

    @Test
    fun `garbage input is malformed, not an exception`() {
        assertThat(verifier.verify("vk-test-1", "not base64 !!", "x", LicenseFixtures.CLINIC_ID, now))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.MALFORMED, null))
        assertThat(verifier.verify("vk-test-1", null, null, LicenseFixtures.CLINIC_ID, now))
            .isEqualTo(VendorCommandVerification.Invalid(VendorCommandRejection.MALFORMED, null))
    }

    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
