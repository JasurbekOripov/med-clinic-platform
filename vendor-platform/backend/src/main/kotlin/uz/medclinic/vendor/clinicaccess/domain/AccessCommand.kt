package uz.medclinic.vendor.clinicaccess.domain

import uz.medclinic.license.VendorCommandTypes
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.vendorprotocol.CommandOutcome
import java.time.Instant
import java.util.UUID

/** Clinic accounts whose password the vendor can set. */
enum class ClinicAccount(val commandType: String, val minPasswordLength: Int) {
    /** The clinic's main Admin. Same minimum as every clinic password (owner's decision: 4). */
    OWNER(VendorCommandTypes.SET_OWNER_PASSWORD, 4),

    /** The vendor's own superadmin (`vendor.support`): full access to every clinic screen, so a longer minimum. */
    VENDOR_SUPPORT(VendorCommandTypes.SET_VENDOR_SUPPORT_PASSWORD, 8),
    ;

    fun validatePassword(password: String?) {
        val value = password.orEmpty()
        val tooShort = value.codePointCount(0, value.length) < minPasswordLength
        val tooLong = value.toByteArray(Charsets.UTF_8).size > MAX_PASSWORD_BYTES
        if (tooShort || tooLong || value.isBlank()) {
            throw ValidationException("password", "validation.password_policy", mapOf("min" to minPasswordLength, "maxBytes" to MAX_PASSWORD_BYTES))
        }
    }

    companion object {
        /** BCrypt ignores everything after 72 bytes. */
        const val MAX_PASSWORD_BYTES = 72
    }
}

enum class CommandState {
    /** Waiting for at least one active Clinic Server of the clinic to report. */
    PENDING,

    /** Every active Clinic Server reported (applied or rejected). */
    DONE,

    /** Replaced by a newer password before every server applied it. */
    SUPERSEDED,

    /** Not delivered to every server within its lifetime. */
    EXPIRED,
}

/**
 * A signed "set password" command. [payload] and [signature] hold the password hash and are null once the command is
 * finished ([wipedAt]), so the vendor keeps no password hashes longer than needed.
 */
class AccessCommand(
    val id: UUID,
    val clinicId: UUID,
    val account: ClinicAccount,
    val keyId: String,
    val payload: ByteArray?,
    val signature: ByteArray?,
    val issuedAt: Instant,
    val issuedBy: UUID,
    val expiresAt: Instant,
    val supersededAt: Instant?,
    val completedAt: Instant?,
    val wipedAt: Instant?,
) {
    fun state(now: Instant): CommandState = when {
        completedAt != null -> CommandState.DONE
        supersededAt != null -> CommandState.SUPERSEDED
        !now.isBefore(expiresAt) -> CommandState.EXPIRED
        else -> CommandState.PENDING
    }

    fun deliverable(now: Instant): Boolean = state(now) == CommandState.PENDING && payload != null && signature != null
}

data class AccessResult(
    val commandId: UUID,
    val deviceId: UUID,
    val branchId: UUID,
    val outcome: CommandOutcome,
    val code: String?,
    val login: String?,
    val processedAt: Instant,
    val receivedAt: Instant,
)
