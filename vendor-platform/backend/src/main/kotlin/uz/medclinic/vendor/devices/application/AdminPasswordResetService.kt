package uz.medclinic.vendor.devices.application

import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import uz.medclinic.vendor.audit.api.AuditEvent
import uz.medclinic.vendor.audit.api.AuditRecorder
import uz.medclinic.vendor.devices.api.AdminPasswordResets
import uz.medclinic.vendor.devices.api.AuthenticatedDevice
import uz.medclinic.vendor.devices.domain.AdminPasswordReset
import uz.medclinic.vendor.devices.domain.AdminPasswordResetRepository
import uz.medclinic.vendor.tenancy.api.TenancyQueries
import uz.medclinic.vendorprotocol.AdminPasswordOutcome
import java.time.Clock
import java.util.UUID

/**
 * The clinic owner forgot the Admin password: vendor staff type a new one for that branch's server (owner's decision,
 * 2026-12-18: the owner is not asked to change it afterwards). The server takes it with its next heartbeat; the vendor
 * keeps only the bcrypt hash, and only until the server answers. The password itself is never stored or logged.
 */
@Service
class AdminPasswordResetService(
    private val resets: AdminPasswordResetRepository,
    private val tenancy: TenancyQueries,
    private val passwordEncoder: PasswordEncoder,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : AdminPasswordResets {
    // ---- staff side ----

    @Transactional
    fun create(branchId: UUID, login: String?, password: String?): AdminPasswordReset {
        val branch = tenancy.findBranch(branchId) ?: throw NotFoundException("branch", branchId)
        val cleanLogin = Text.clean(login)?.lowercase()
        val errors = mutableListOf<FieldViolation>()
        if (cleanLogin == null || cleanLogin.length > MAX_LOGIN) errors += FieldViolation("login", "validation.size", mapOf("min" to 1, "max" to MAX_LOGIN))
        val chosen = password.orEmpty()
        // The clinic's own rule (4+ characters); bcrypt reads at most 72 bytes.
        if (chosen.isBlank() || chosen.length < MIN_PASSWORD || chosen.toByteArray().size > MAX_PASSWORD_BYTES) {
            errors += FieldViolation("password", "validation.size", mapOf("min" to MIN_PASSWORD, "max" to MAX_PASSWORD_BYTES))
        }
        if (errors.isNotEmpty()) throw ValidationException(errors)

        val now = clock.instant()
        resets.findOpenByBranch(branchId)?.let { previous ->
            resets.cancel(previous.id, now)
            audit.record(AuditEvent(ACTION_CANCELLED, ENTITY, previous.id, branch.clinicId, after = mapOf("reason" to "replaced")))
        }
        val reset = AdminPasswordReset(
            id = Ids.newId(), clinicId = branch.clinicId, branchId = branchId, login = cleanLogin!!,
            passwordHash = passwordEncoder.encode(chosen)!!, createdBy = CurrentActor.staffId(), createdAt = now,
            deliveredAt = null, outcome = null, finishedAt = null, cancelledAt = null,
        )
        resets.insert(reset)
        audit.record(AuditEvent("admin_password_reset.created", ENTITY, reset.id, branch.clinicId, after = mapOf("branchId" to branchId, "login" to reset.login)))
        return reset
    }

    @Transactional(readOnly = true)
    fun list(branchId: UUID): List<AdminPasswordReset> {
        tenancy.findBranch(branchId) ?: throw NotFoundException("branch", branchId)
        return resets.findByBranch(branchId, limit = 10)
    }

    @Transactional
    fun cancel(id: UUID): AdminPasswordReset {
        val reset = resets.findById(id) ?: throw NotFoundException(ENTITY, id)
        if (!resets.cancel(id, clock.instant())) throw DomainException("admin_password.not_open")
        audit.record(AuditEvent(ACTION_CANCELLED, ENTITY, id, reset.clinicId))
        return resets.findById(id)!!
    }

    // ---- device side ----

    @Transactional
    override fun pendingFor(device: AuthenticatedDevice): uz.medclinic.vendorprotocol.AdminPasswordReset? {
        val reset = resets.findOpenByBranch(device.branchId)?.takeIf { it.clinicId == device.clinicId } ?: return null
        if (reset.deliveredAt == null) resets.markDelivered(reset.id, clock.instant())
        return uz.medclinic.vendorprotocol.AdminPasswordReset(reset.id, reset.login, reset.passwordHash!!)
    }

    /** The server's answer; a repeated answer (retried request) changes nothing. */
    @Transactional
    fun finish(device: AuthenticatedDevice, id: UUID, outcome: AdminPasswordOutcome) {
        val reset = resets.findById(id)?.takeIf { it.branchId == device.branchId && it.clinicId == device.clinicId }
            ?: throw NotFoundException(ENTITY, id)
        if (resets.finish(id, outcome, clock.instant())) {
            audit.record(
                AuditEvent("admin_password_reset.finished", ENTITY, id, reset.clinicId, after = mapOf("outcome" to outcome.name), actor = device),
            )
        }
    }

    private companion object {
        const val ENTITY = "admin_password_reset"
        const val ACTION_CANCELLED = "admin_password_reset.cancelled"
        const val MAX_LOGIN = 64
        const val MIN_PASSWORD = 4
        const val MAX_PASSWORD_BYTES = 72
    }
}
