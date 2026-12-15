package uz.medclinic.vendor.clinicaccess.application

import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.common.Ids
import uz.medclinic.license.VendorCommandPayload
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.security.CurrentActor
import uz.medclinic.vendor.audit.api.AuditEvent
import uz.medclinic.vendor.audit.api.AuditRecorder
import uz.medclinic.vendor.clinicaccess.api.CommandDelivery
import uz.medclinic.vendor.clinicaccess.domain.AccessCommand
import uz.medclinic.vendor.clinicaccess.domain.AccessResult
import uz.medclinic.vendor.clinicaccess.domain.ClinicAccount
import uz.medclinic.vendor.clinicaccess.domain.CommandState
import uz.medclinic.vendor.clinicaccess.infrastructure.JdbcAccessCommandRepository
import uz.medclinic.vendor.devices.api.AuthenticatedDevice
import uz.medclinic.vendor.devices.api.DeviceQueries
import uz.medclinic.vendor.licensing.api.CommandSigning
import uz.medclinic.vendor.tenancy.api.ClinicDeleted
import uz.medclinic.vendor.tenancy.api.TenancyQueries
import uz.medclinic.vendor.tenancy.api.TenantStatus
import uz.medclinic.vendorprotocol.CommandOutcome
import uz.medclinic.vendorprotocol.CommandResult
import uz.medclinic.vendorprotocol.SignedCommand
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** How one branch's Clinic Server stands with a command. */
enum class BranchAccessState { APPLIED, REJECTED, WAITING, NO_SERVER, NOT_DELIVERED }

data class BranchAccessView(
    val branchId: UUID,
    val branchCode: String,
    val branchName: String,
    val state: BranchAccessState,
    /** Why the server refused it (REJECTED only), e.g. `vendor_access.disabled_by_clinic`. */
    val code: String?,
    /** Account the password was set on (APPLIED only). */
    val login: String?,
    val reportedAt: Instant?,
)

data class AccountAccessView(
    val account: ClinicAccount,
    val commandId: UUID,
    val state: CommandState,
    val issuedAt: Instant,
    val expiresAt: Instant,
    val branches: List<BranchAccessView>,
)

/**
 * The vendor sets a clinic owner's (main Admin's) or the vendor superadmin's password. Clinic Servers accept no
 * inbound connections, so the change is a signed command handed out with the next heartbeat of every active server of
 * the clinic; an offline server gets it when it is back (within [COMMAND_TTL]). The vendor only ever holds a BCrypt
 * hash, inside the signed payload, and wipes it when the command is finished.
 */
@Service
class ClinicAccessService(
    private val commands: JdbcAccessCommandRepository,
    private val tenancy: TenancyQueries,
    private val devices: DeviceQueries,
    private val signing: CommandSigning,
    private val passwordEncoder: PasswordEncoder,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : CommandDelivery {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun setPassword(clinicId: UUID, account: ClinicAccount, password: String?): AccountAccessView {
        val clinic = tenancy.findClinic(clinicId) ?: throw NotFoundException("clinic", clinicId)
        if (clinic.status == TenantStatus.ARCHIVED) throw DomainException("clinic.archived")
        account.validatePassword(password)
        val now = clock.instant()

        commands.findOpenForUpdate(clinicId, account)?.let { previous ->
            commands.supersede(previous.id, now)
            audit.record(AuditEvent("clinic_access.superseded", ENTITY, previous.id, clinicId, after = mapOf("account" to account)))
        }
        val id = Ids.newId()
        val payload = VendorCommandPayload(
            commandId = id, clinicId = clinicId, type = account.commandType,
            passwordHash = passwordEncoder.encode(password!!)!!, issuedAt = now, expiresAt = now.plus(COMMAND_TTL),
        )
        val signed = signing.sign(payload)
        val command = AccessCommand(
            id = id, clinicId = clinicId, account = account, keyId = signed.keyId, payload = signed.payloadBytes,
            signature = signed.signature, issuedAt = now, issuedBy = CurrentActor.staffId(), expiresAt = payload.expiresAt,
            supersededAt = null, completedAt = null, wipedAt = null,
        )
        commands.insert(command)
        audit.record(AuditEvent("clinic_access.password_set", ENTITY, id, clinicId, after = mapOf("account" to account, "expiresAt" to command.expiresAt)))
        return view(command, emptyList(), now)
    }

    @Transactional(readOnly = true)
    fun status(clinicId: UUID): List<AccountAccessView> {
        tenancy.findClinic(clinicId) ?: throw NotFoundException("clinic", clinicId)
        val now = clock.instant()
        val latest = commands.findLatest(clinicId)
        val results = commands.findResults(latest.map { it.id }).groupBy { it.commandId }
        return latest.sortedBy { it.account.ordinal }.map { view(it, results[it.id].orEmpty(), now) }
    }

    // ---- CommandDelivery (heartbeat) ----

    @Transactional(readOnly = true)
    override fun commandsFor(device: AuthenticatedDevice): List<SignedCommand> {
        val now = clock.instant()
        return commands.findDeliverable(device.clinicId, device.deviceId, now)
            .filter { it.deliverable(now) }
            .map { SignedCommand(it.keyId, BASE64URL.encodeToString(it.payload), BASE64URL.encodeToString(it.signature)) }
    }

    @Transactional
    override fun recordResults(device: AuthenticatedDevice, results: List<CommandResult>) {
        if (results.isEmpty()) return
        val now = clock.instant()
        results.distinctBy { it.commandId }.forEach { r ->
            val command = commands.findById(r.commandId)?.takeIf { it.clinicId == device.clinicId } ?: return@forEach
            val result = AccessResult(
                commandId = command.id, deviceId = device.deviceId, branchId = device.branchId, outcome = r.outcome,
                code = Text.clean(r.code)?.take(MAX_TEXT).takeIf { r.outcome == CommandOutcome.REJECTED },
                login = Text.clean(r.login)?.take(MAX_TEXT).takeIf { r.outcome == CommandOutcome.APPLIED },
                processedAt = r.processedAt, receivedAt = now,
            )
            if (!commands.insertResult(result)) return@forEach
            val action = if (r.outcome == CommandOutcome.APPLIED) "clinic_access.applied" else "clinic_access.rejected"
            audit.record(
                AuditEvent(
                    action, ENTITY, command.id, command.clinicId,
                    after = mapOf("account" to command.account, "branchId" to device.branchId, "code" to result.code, "login" to result.login),
                ),
            )
            if (result.outcome == CommandOutcome.REJECTED) log.warn("Clinic Server {} rejected command {}: {}", device.deviceId, command.id, result.code)
            completeIfEveryServerReported(command, now)
        }
    }

    /** Wipes the password hashes of commands that expired before every server reported. */
    @Scheduled(fixedDelayString = "\${vendor.clinic-access.wipe-interval:1h}", initialDelayString = "\${vendor.clinic-access.wipe-initial-delay:1m}")
    @Transactional
    fun wipeExpired() {
        val wiped = commands.wipeExpired(clock.instant())
        if (wiped > 0) log.info("Wiped {} expired clinic access command(s)", wiped)
    }

    @EventListener
    fun onClinicDeleted(event: ClinicDeleted) {
        commands.supersedeAllOpen(event.clinicId, clock.instant())
    }

    private fun completeIfEveryServerReported(command: AccessCommand, now: Instant) {
        if (command.state(now) != CommandState.PENDING) return
        val reported = commands.findResults(listOf(command.id)).map { it.deviceId }.toSet()
        val active = devices.activeDevices(command.clinicId).map { it.id }
        if (active.isNotEmpty() && reported.containsAll(active) && commands.complete(command.id, now)) {
            audit.record(AuditEvent("clinic_access.completed", ENTITY, command.id, command.clinicId, after = mapOf("account" to command.account)))
        }
    }

    private fun view(command: AccessCommand, results: List<AccessResult>, now: Instant): AccountAccessView {
        val state = command.state(now)
        val activeByBranch = devices.activeDevices(command.clinicId).associateBy { it.branchId }
        val resultByBranch = results.groupBy { it.branchId }.mapValues { (_, rs) -> rs.maxBy { it.receivedAt } }
        val branches = tenancy.listLiveBranches().filter { it.clinicId == command.clinicId }.sortedBy { it.code }.map { branch ->
            val result = resultByBranch[branch.id]
            val branchState = when {
                result?.outcome == CommandOutcome.APPLIED -> BranchAccessState.APPLIED
                result?.outcome == CommandOutcome.REJECTED -> BranchAccessState.REJECTED
                state != CommandState.PENDING -> BranchAccessState.NOT_DELIVERED
                activeByBranch[branch.id] == null -> BranchAccessState.NO_SERVER
                else -> BranchAccessState.WAITING
            }
            BranchAccessView(branch.id, branch.code, branch.name, branchState, result?.code, result?.login, result?.processedAt)
        }
        return AccountAccessView(command.account, command.id, state, command.issuedAt, command.expiresAt, branches)
    }

    companion object {
        /** An offline clinic server still gets the password if it comes back within this time. */
        val COMMAND_TTL: Duration = Duration.ofDays(30)
        private const val ENTITY = "clinic_access_command"
        private const val MAX_TEXT = 64
        private val BASE64URL: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
    }
}
