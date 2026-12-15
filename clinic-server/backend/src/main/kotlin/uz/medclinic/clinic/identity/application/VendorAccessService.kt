package uz.medclinic.clinic.identity.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.VendorAccess
import uz.medclinic.clinic.identity.domain.RoleRepository
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.identity.domain.StaffRepository
import uz.medclinic.clinic.identity.infrastructure.SessionTerminator
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.security.ActorType
import uz.medclinic.platform.security.LoginThrottle
import uz.medclinic.platform.security.SimpleActor
import java.time.Clock
import java.util.UUID

/**
 * Owner's decision (2026-12-15): the vendor sets the clinic owner's password from the Vendor Platform, and signs in to
 * any clinic as the superadmin `vendor.support`. The sign-in itself stays local (works without internet); only a new
 * password needs one successful heartbeat.
 */
@Service
class VendorAccessService(
    private val staff: StaffRepository,
    private val roles: RoleRepository,
    private val staffService: StaffService,
    private val sessions: SessionTerminator,
    private val throttle: LoginThrottle,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : VendorAccess {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun setOwnerPasswordHash(passwordHash: String, commandId: UUID): String {
        requireBcrypt(passwordHash)
        staff.lockAdmins()
        val owner = staff.oldestActiveWithTemplate(RoleTemplate.ADMIN)
            ?: throw DomainException("vendor_access.no_owner", DomainException.Kind.CONFLICT)
        return applyHash(owner, passwordHash, ACCOUNT_OWNER, commandId)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun setVendorSupportPasswordHash(passwordHash: String, commandId: UUID): String {
        requireBcrypt(passwordHash)
        // Same lock as the first-run setup, which may create this account too.
        staff.lockAdmins()
        if (staff.countActiveWithTemplate(RoleTemplate.ADMIN) == 0L) {
            // Before the first-run setup the wizard still offers to create this account; creating it here would
            // make the wizard fail with a taken login.
            throw DomainException("vendor_access.setup_pending", DomainException.Kind.CONFLICT)
        }
        val role = roles.findByTemplate(RoleTemplate.VENDOR_SUPPORT) ?: error("role template VENDOR_SUPPORT missing")
        val existing = staff.findByLogin(IdentitySetupService.VENDOR_SUPPORT_LOGIN)
        if (existing == null) {
            val created = staffService.insert(
                IdentitySetupService.VENDOR_SUPPORT_LOGIN, StaffCommand("Vendor support", null, null, role.id), role,
                passwordHash, mustChange = false,
            )
            recordAudit(created.id, ACCOUNT_VENDOR_SUPPORT, commandId)
            return created.login
        }
        // A clinic may have given this login to an ordinary employee: never hand that person's account to the vendor.
        if (existing.roleId != role.id) throw DomainException("vendor_access.login_taken", DomainException.Kind.CONFLICT)
        // The clinic switched vendor access off: respect it; only the clinic's Admin can switch it back on.
        if (!existing.active) throw DomainException("vendor_access.disabled_by_clinic", DomainException.Kind.CONFLICT)
        return applyHash(existing, passwordHash, ACCOUNT_VENDOR_SUPPORT, commandId)
    }

    private fun applyHash(account: StaffMember, passwordHash: String, kind: String, commandId: UUID): String {
        val now = clock.instant()
        staff.update(account.copy(passwordHash = passwordHash, mustChangePassword = false, passwordChangedAt = now, updatedAt = now))
        recordAudit(account.id, kind, commandId)
        // Whoever was signed in with the old password is signed out (after commit), and a lockout from the
        // failed attempts that led to the reset no longer blocks the new password.
        sessions.terminateAll(account.id)
        throttle.recordSuccess(account.login)
        return account.login
    }

    private fun recordAudit(staffId: UUID, kind: String, commandId: UUID) {
        audit.record(
            AuditEvent(
                "staff.password_set_by_vendor", "staff", staffId,
                after = mapOf("account" to kind, "commandId" to commandId),
                actor = VENDOR_ACTOR,
            ),
        )
    }

    private fun requireBcrypt(hash: String) {
        if (!BCRYPT_HASH.matches(hash)) throw DomainException("vendor_access.invalid_hash")
    }

    private companion object {
        const val ACCOUNT_OWNER = "OWNER"
        const val ACCOUNT_VENDOR_SUPPORT = "VENDOR_SUPPORT"

        /** The format the shared delegating PasswordEncoder writes and reads: `{bcrypt}` + a standard BCrypt hash. */
        val BCRYPT_HASH = Regex("""^\{bcrypt}\$2[aby]\$(0[4-9]|[12]\d|3[01])\$[./A-Za-z0-9]{53}$""")

        val VENDOR_ACTOR = SimpleActor(ActorType.SYSTEM, null, "vendor-platform")
    }
}
