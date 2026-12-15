package uz.medclinic.license

import tools.jackson.core.JacksonException
import java.security.PrivateKey
import java.security.PublicKey
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

/**
 * A command the Vendor Platform sends to a Clinic Server inside the heartbeat response, signed with the same
 * Ed25519 key as licenses. The signature, not the transport, is what the Clinic Server trusts: the vendor URL may be
 * plain HTTP on the first clinic, and nobody between the two may set a password.
 *
 * [kind] separates commands from licenses: a license payload has no `kind`, so neither can be replayed as the other.
 * [type] is a string so that older Clinic Servers can reject types they do not know instead of failing to parse.
 */
data class VendorCommandPayload(
    val kind: String = KIND,
    val schema: Int = CURRENT_SCHEMA,
    val commandId: UUID,
    val clinicId: UUID,
    val type: String,
    /** Delegating-encoder hash (`{bcrypt}$2a$…`) for password commands; the plain password is never stored or sent on. */
    val passwordHash: String?,
    val issuedAt: Instant,
    val expiresAt: Instant,
) {
    companion object {
        const val KIND = "medclinic.command"
        const val CURRENT_SCHEMA = 1
    }
}

/** Command types known to this build. Unknown types are rejected by the Clinic Server, never guessed. */
object VendorCommandTypes {
    /** Sets the password of the clinic's main Admin (the owner). */
    const val SET_OWNER_PASSWORD = "SET_OWNER_PASSWORD"

    /** Sets the password of the vendor's own superadmin account in the clinic (`vendor.support`). */
    const val SET_VENDOR_SUPPORT_PASSWORD = "SET_VENDOR_SUPPORT_PASSWORD"
}

/** Stored and transported artefacts of a signed command: the signature covers the exact [payloadBytes]. */
class SignedVendorCommand(val keyId: String, val payloadBytes: ByteArray, val signature: ByteArray) {
    val payloadBase64: String get() = BASE64URL.encodeToString(payloadBytes)
    val signatureBase64: String get() = BASE64URL.encodeToString(signature)

    private companion object {
        val BASE64URL: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}

/** Signs commands (Vendor Platform only). */
class VendorCommandSigner(private val keyId: String, private val privateKey: PrivateKey) {
    init {
        require(keyId.matches(LicenseSigner.KEY_ID_PATTERN)) { "keyId must match ${LicenseSigner.KEY_ID_PATTERN}" }
        require(privateKey.algorithm in setOf("Ed25519", "EdDSA")) { "An Ed25519 private key is required" }
    }

    fun sign(payload: VendorCommandPayload): SignedVendorCommand {
        require(payload.kind == VendorCommandPayload.KIND && payload.schema == VendorCommandPayload.CURRENT_SCHEMA) { "Unsupported command payload" }
        val normalised = payload.copy(
            issuedAt = payload.issuedAt.truncatedTo(ChronoUnit.SECONDS),
            expiresAt = payload.expiresAt.truncatedTo(ChronoUnit.SECONDS),
        )
        val bytes = LicenseJson.mapper.writeValueAsBytes(normalised)
        return SignedVendorCommand(keyId, bytes, Ed25519Signatures.sign(privateKey, bytes))
    }
}

/** Why a command was refused before it was applied. Stable codes, reported back to the vendor. */
enum class VendorCommandRejection(val code: String) {
    MALFORMED("command.malformed"),
    UNKNOWN_KEY("command.unknown_key"),
    BAD_SIGNATURE("command.bad_signature"),
    UNSUPPORTED_SCHEMA("command.unsupported_schema"),
    WRONG_CLINIC("command.wrong_clinic"),
    EXPIRED("command.expired"),
}

sealed interface VendorCommandVerification {
    data class Valid(val payload: VendorCommandPayload) : VendorCommandVerification

    /** [commandId] is read from the unverified payload when possible, only to report the refusal back. */
    data class Invalid(val reason: VendorCommandRejection, val commandId: UUID?) : VendorCommandVerification
}

/**
 * Offline verification on the Clinic Server, with the same build-time keyring as licenses (never keys from the
 * network). Checks signature, kind, schema, clinic and expiry; replay and ordering are the caller's job (it keeps
 * the ids and issue times it has applied).
 */
class VendorCommandVerifier(keyring: Map<String, PublicKey>) {
    private val keyring: Map<String, PublicKey> = keyring.toMap()

    fun verify(keyId: String?, payload: String?, signature: String?, expectedClinicId: UUID, now: Instant): VendorCommandVerification {
        val payloadBytes = payload?.takeIf { it.length <= MAX_PAYLOAD_CHARS }?.let(::decode)
            ?: return VendorCommandVerification.Invalid(VendorCommandRejection.MALFORMED, null)
        val claimedId = claimedId(payloadBytes)
        fun invalid(reason: VendorCommandRejection) = VendorCommandVerification.Invalid(reason, claimedId)

        val signatureBytes = signature?.let(::decode) ?: return invalid(VendorCommandRejection.MALFORMED)
        val key = keyId?.let(keyring::get) ?: return invalid(VendorCommandRejection.UNKNOWN_KEY)
        if (!Ed25519Signatures.verify(key, payloadBytes, signatureBytes)) return invalid(VendorCommandRejection.BAD_SIGNATURE)

        // Only signed bytes are parsed from here on.
        val tree = try {
            LicenseJson.mapper.readTree(payloadBytes)
        } catch (_: JacksonException) {
            return invalid(VendorCommandRejection.MALFORMED)
        }
        if (tree.path("kind").asString("") != VendorCommandPayload.KIND) return invalid(VendorCommandRejection.MALFORMED)
        if (tree.path("schema").asInt(0) != VendorCommandPayload.CURRENT_SCHEMA) return invalid(VendorCommandRejection.UNSUPPORTED_SCHEMA)
        val parsed = try {
            LicenseJson.mapper.readValue(payloadBytes, VendorCommandPayload::class.java)
        } catch (_: JacksonException) {
            return invalid(VendorCommandRejection.MALFORMED)
        } catch (_: IllegalArgumentException) {
            return invalid(VendorCommandRejection.MALFORMED)
        }
        if (parsed.clinicId != expectedClinicId) return invalid(VendorCommandRejection.WRONG_CLINIC)
        if (!now.isBefore(parsed.expiresAt)) return invalid(VendorCommandRejection.EXPIRED)
        return VendorCommandVerification.Valid(parsed)
    }

    private fun claimedId(payloadBytes: ByteArray): UUID? = try {
        LicenseJson.mapper.readTree(payloadBytes).path("commandId").asString(null)?.let(UUID::fromString)
    } catch (_: JacksonException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decode(value: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(value)
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val MAX_PAYLOAD_CHARS = 8 * 1024
    }
}
