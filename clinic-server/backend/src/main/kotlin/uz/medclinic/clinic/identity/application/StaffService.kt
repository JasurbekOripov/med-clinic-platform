package uz.medclinic.clinic.identity.application

import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.AdminPasswordOutcome
import uz.medclinic.clinic.identity.api.AdminPasswordRecovery
import uz.medclinic.clinic.identity.domain.PasswordPolicy
import uz.medclinic.clinic.identity.domain.Role
import uz.medclinic.clinic.identity.domain.RoleRepository
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.SignatureImage
import uz.medclinic.clinic.identity.domain.StaffFilter
import uz.medclinic.clinic.identity.domain.StaffLogin
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.identity.domain.StaffProfile
import uz.medclinic.clinic.identity.domain.StaffRepository
import uz.medclinic.clinic.identity.domain.TemporaryPasswords
import uz.medclinic.clinic.identity.domain.parsePermissions
import uz.medclinic.clinic.identity.infrastructure.SessionTerminator
import uz.medclinic.clinic.shared.LicenseLimits
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.Page
import uz.medclinic.platform.domain.PageQuery
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import uz.medclinic.platform.security.ActorType
import uz.medclinic.platform.security.SimpleActor
import java.time.Clock
import java.util.UUID

data class StaffCommand(
    val fullName: String?,
    val position: String?,
    val phone: String?,
    val roleId: UUID,
    val granted: List<String> = emptyList(),
    val denied: List<String> = emptyList(),
)

data class StaffWithTemporaryPassword(val staff: StaffMember, val temporaryPassword: String)

/** Audit snapshot: never contains the password hash or the signature image. */
private data class StaffSnapshot(
    val login: String,
    val fullName: String,
    val position: String?,
    val phone: String?,
    val roleId: UUID,
    val active: Boolean,
    val granted: List<String>,
    val denied: List<String>,
) {
    constructor(s: StaffMember) : this(
        s.login, s.profile.fullName, s.profile.position, s.profile.phone?.e164, s.roleId, s.active,
        s.granted.map { it.name }.sorted(), s.denied.map { it.name }.sorted(),
    )
}

@Service
class StaffService(
    private val staff: StaffRepository,
    private val roles: RoleRepository,
    private val passwordEncoder: PasswordEncoder,
    private val audit: AuditRecorder,
    private val sessions: SessionTerminator,
    private val license: LicenseLimits,
    private val clock: Clock,
) : AdminPasswordRecovery {
    @Transactional(readOnly = true)
    fun search(filter: StaffFilter, page: PageQuery): Page<StaffMember> = staff.search(filter.copy(query = Text.clean(filter.query)), page)

    @Transactional(readOnly = true)
    fun get(id: UUID): StaffMember = staff.findById(id) ?: throw NotFoundException(ENTITY, id)

    /**
     * Owner's decision (2026-12): the Admin types the login and the password and hands them over; the password is not
     * generated and the staff member is not forced to change it (older staff struggled to copy generated passwords).
     */
    @Transactional
    fun create(login: String?, command: StaffCommand, password: String?): StaffMember {
        val role = assignableRole(command.roleId)
        val validLogin = StaffLogin.validate(login)
        val chosen = password.orEmpty()
        PasswordPolicy.validate(chosen)
        requireLicenseSeat()
        return insert(validLogin, command, role, passwordEncoder.encode(chosen)!!, mustChange = false)
    }

    /** Bulk import: each person gets a generated one-time password, shown once in the import result. */
    @Transactional
    fun createWithTemporaryPassword(login: String?, command: StaffCommand): StaffWithTemporaryPassword {
        val role = assignableRole(command.roleId)
        requireLicenseSeat()
        val password = TemporaryPasswords.generate()
        val created = insert(StaffLogin.validate(login), command, role, passwordEncoder.encode(password)!!, mustChange = true)
        return StaffWithTemporaryPassword(created, password)
    }

    /** Internal creation used by setup and importers (role already resolved, password chosen by the caller). */
    internal fun insert(login: String, command: StaffCommand, role: Role, passwordHash: String, mustChange: Boolean): StaffMember {
        val now = clock.instant()
        val member = StaffMember(
            id = Ids.newId(),
            roleId = role.id,
            login = login,
            profile = StaffProfile.of(command.fullName, command.position, command.phone),
            passwordHash = passwordHash,
            active = true,
            mustChangePassword = mustChange,
            passwordChangedAt = now,
            lastLoginAt = null,
            granted = if (role.system) emptySet() else parsePermissions(command.granted, "granted"),
            denied = if (role.system) emptySet() else parsePermissions(command.denied, "denied"),
            hasSignature = false,
            createdAt = now,
            updatedAt = now,
            version = 0,
        )
        staff.insert(member)
        audit.record(AuditEvent("staff.created", ENTITY, member.id, after = StaffSnapshot(member)))
        return member
    }

    /** [login] null keeps the current one; a new login must be free among accounts that are not deleted. */
    @Transactional
    fun update(id: UUID, version: Int, command: StaffCommand, login: String? = null): StaffMember {
        val current = load(id, version)
        val newLogin = login?.let { StaffLogin.validate(it) } ?: current.login
        val currentRole = roles.findById(current.roleId) ?: throw NotFoundException("role", current.roleId)
        val newRole = if (command.roleId == current.roleId) currentRole else assignableRole(command.roleId)
        if (currentRole.template == RoleTemplate.ADMIN && newRole.template != RoleTemplate.ADMIN) ensureAnotherAdmin(current)
        val updated = staff.update(
            current.copy(
                login = newLogin,
                roleId = newRole.id,
                profile = StaffProfile.of(command.fullName, command.position, command.phone),
                granted = if (newRole.system) emptySet() else parsePermissions(command.granted, "granted"),
                denied = if (newRole.system) emptySet() else parsePermissions(command.denied, "denied"),
                updatedAt = clock.instant(),
            ),
        )
        audit.record(AuditEvent("staff.updated", ENTITY, id, before = StaffSnapshot(current), after = StaffSnapshot(updated)))
        val rightsChanged = current.roleId != updated.roleId || current.granted != updated.granted || current.denied != updated.denied
        // A renamed login signs that person out, so they sign in again with the new one (the Admin editing their own
        // login stays signed in).
        if (rightsChanged || (newLogin != current.login && id != CurrentActor.staffId())) sessions.terminateAll(id)
        return updated
    }

    /**
     * Owner's decision (2026-12): the Admin may delete an account. A soft delete: the person is deactivated and hidden,
     * their history stays, and the login becomes free. Not oneself, not the last Admin, not the vendor's support account.
     */
    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = load(id, version)
        if (id == CurrentActor.staffId()) throw DomainException("staff.cannot_delete_self")
        val template = roles.findById(current.roleId)?.template
        if (template == RoleTemplate.VENDOR_SUPPORT) throw DomainException("staff.cannot_delete_support")
        if (template == RoleTemplate.ADMIN) ensureAnotherAdmin(current)
        val now = clock.instant()
        staff.update(current.copy(active = false, deletedAt = now, updatedAt = now))
        audit.record(AuditEvent("staff.deleted", ENTITY, id, before = StaffSnapshot(current)))
        sessions.terminateAll(id)
    }

    @Transactional
    fun deactivate(id: UUID, version: Int): StaffMember {
        val current = load(id, version)
        if (id == CurrentActor.staffId()) throw DomainException("staff.cannot_deactivate_self")
        if (!current.active) return current
        if (roles.findById(current.roleId)?.template == RoleTemplate.ADMIN) ensureAnotherAdmin(current)
        val updated = staff.update(current.copy(active = false, updatedAt = clock.instant()))
        audit.record(AuditEvent("staff.deactivated", ENTITY, id, before = StaffSnapshot(current), after = StaffSnapshot(updated)))
        sessions.terminateAll(id)
        return updated
    }

    @Transactional
    fun activate(id: UUID, version: Int): StaffMember {
        val current = load(id, version)
        if (current.active) return current
        if (roles.findById(current.roleId)?.template != RoleTemplate.VENDOR_SUPPORT) requireLicenseSeat()
        val updated = staff.update(current.copy(active = true, updatedAt = clock.instant()))
        audit.record(AuditEvent("staff.activated", ENTITY, id, before = StaffSnapshot(current), after = StaffSnapshot(updated)))
        return updated
    }

    /** A forgotten password: the Admin types the new one (not forced to change, see [create]); other sessions end. */
    @Transactional
    fun resetPassword(id: UUID, version: Int, password: String?): StaffMember {
        val current = load(id, version)
        if (id == CurrentActor.staffId()) throw DomainException("staff.use_change_password")
        val chosen = password.orEmpty()
        PasswordPolicy.validate(chosen)
        val now = clock.instant()
        val updated = staff.update(
            current.copy(passwordHash = passwordEncoder.encode(chosen)!!, mustChangePassword = false, passwordChangedAt = now, updatedAt = now),
        )
        audit.record(AuditEvent("staff.password_reset", ENTITY, id))
        sessions.terminateAll(id)
        return updated
    }

    /**
     * A new password from the vendor for an active Admin (see [AdminPasswordRecovery]). Applying the same hash again
     * (the answer to the vendor was lost and it came again) changes nothing.
     */
    @Transactional
    override fun setAdminPasswordHash(login: String, passwordHash: String): AdminPasswordOutcome {
        if (!VENDOR_HASH.matches(passwordHash)) return AdminPasswordOutcome.INVALID
        val member = staff.findByLogin(StaffLogin.normalise(login)) ?: return AdminPasswordOutcome.UNKNOWN_LOGIN
        if (!member.active || roles.findById(member.roleId)?.template != RoleTemplate.ADMIN) return AdminPasswordOutcome.NOT_ADMIN
        if (member.passwordHash == passwordHash) return AdminPasswordOutcome.APPLIED
        val now = clock.instant()
        staff.update(member.copy(passwordHash = passwordHash, mustChangePassword = false, passwordChangedAt = now, updatedAt = now))
        audit.record(AuditEvent("staff.password_reset", ENTITY, member.id, after = mapOf("by" to "vendor"), actor = VENDOR))
        sessions.terminateAll(member.id)
        return AdminPasswordOutcome.APPLIED
    }

    @Transactional(readOnly = true)
    fun signature(id: UUID): Pair<ByteArray, String> = staff.signature(id) ?: throw NotFoundException("signature", id)

    @Transactional
    fun setSignature(id: UUID, bytes: ByteArray) {
        get(id)
        val type = SignatureImage.contentType(bytes)
        staff.setSignature(id, bytes, type, clock.instant())
        audit.record(AuditEvent("staff.signature_changed", ENTITY, id, after = mapOf("contentType" to type, "bytes" to bytes.size)))
    }

    @Transactional
    fun removeSignature(id: UUID) {
        get(id)
        staff.setSignature(id, null, null, clock.instant())
        audit.record(AuditEvent("staff.signature_removed", ENTITY, id))
    }

    private fun assignableRole(roleId: UUID): Role {
        val role = roles.findById(roleId) ?: throw ValidationException("roleId", "validation.unknown_role")
        if (!role.assignable) throw ValidationException("roleId", "validation.role_not_assignable")
        return role
    }

    /** The license limits active staff accounts (the vendor's support account is not counted). */
    private fun requireLicenseSeat() {
        val max = license.maxUsers() ?: return
        if (staff.countActiveLicensed() >= max) throw DomainException("license.max_users_reached", params = mapOf("maxUsers" to max))
    }

    private fun ensureAnotherAdmin(admin: StaffMember) {
        staff.lockAdmins()
        val remaining = staff.countActiveWithTemplate(RoleTemplate.ADMIN) - if (admin.active) 1 else 0
        if (remaining < 1) throw DomainException("staff.last_admin")
    }

    private fun load(id: UUID, version: Int): StaffMember {
        val member = get(id)
        if (member.deletedAt != null) throw NotFoundException(ENTITY, id)
        if (member.version != version) throw VersionConflictException(ENTITY, id)
        return member
    }

    private companion object {
        const val ENTITY = "staff"

        /** Spring Security's delegating bcrypt format, cost 10 to 14, as the vendor sends it. */
        val VENDOR_HASH = Regex("""^\{bcrypt\}\$2[aby]\$1[0-4]\$[./A-Za-z0-9]{53}$""")
        val VENDOR = SimpleActor(ActorType.SYSTEM, null, "vendor")
    }
}
