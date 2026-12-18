package uz.medclinic.vendorprotocol

import java.util.UUID

/**
 * The clinic owner forgot the Admin password: the vendor typed a new one (owner's decision, 2026-12-18; the owner is
 * not asked to change it). Only its hash travels and is stored at the vendor, in Spring Security's delegating format
 * (`{bcrypt}$2a$…`); the Clinic Server applies it to that Admin login and answers at [DeviceApi.adminPasswordResultPath].
 */
data class AdminPasswordReset(
    val id: UUID,
    val login: String,
    val passwordHash: String,
)

data class AdminPasswordResetResult(val outcome: AdminPasswordOutcome)

enum class AdminPasswordOutcome {
    /** The Admin can sign in with the new password; their open sessions were ended. */
    APPLIED,

    /** No staff member with this login on that server. */
    UNKNOWN_LOGIN,

    /** The login exists but is not an active Admin; only Admin passwords are set from the vendor. */
    NOT_ADMIN,

    /** The hash was not an accepted bcrypt hash; nothing changed. */
    INVALID,
}
