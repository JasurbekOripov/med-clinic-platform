package uz.medclinic.clinic.vendorlink.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import uz.medclinic.clinic.identity.api.VendorAccess
import uz.medclinic.clinic.vendorlink.infrastructure.JdbcVendorCommandRepository
import uz.medclinic.clinic.vendorlink.infrastructure.ProcessedCommand
import uz.medclinic.license.VendorCommandPayload
import uz.medclinic.license.VendorCommandTypes
import uz.medclinic.license.VendorCommandVerification
import uz.medclinic.license.VendorCommandVerifier
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.vendorprotocol.CommandOutcome
import uz.medclinic.vendorprotocol.CommandResult
import uz.medclinic.vendorprotocol.SignedCommand
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Applies commands the Vendor Platform sends in heartbeat responses (today: owner and vendor superadmin passwords).
 * Each one is checked offline against the vendor keys baked into this build, so neither a fake vendor nor someone on
 * the clinic network can forge one. Every command is applied at most once, an older one never undoes a newer one, and
 * the outcome is reported back in later heartbeats until the vendor has it.
 */
@Service
class VendorCommandService(
    private val repository: JdbcVendorCommandRepository,
    private val keyring: Keyring,
    private val vendorAccess: VendorAccess,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Outcomes still owed to the vendor, oldest first. */
    fun pendingResults(): List<CommandResult> = repository.unreported(MAX_RESULTS_PER_HEARTBEAT).map {
        CommandResult(it.id, it.outcome, it.code, it.login, it.processedAt)
    }

    /** Called after the vendor accepted a heartbeat that carried these results. */
    fun resultsDelivered(results: List<CommandResult>) {
        repository.markReported(results.map { it.commandId }, clock.instant())
    }

    fun process(commands: List<SignedCommand>, clinicId: UUID) {
        commands.take(MAX_COMMANDS_PER_HEARTBEAT).forEach { command ->
            runCatching { processOne(command, clinicId) }
                .onFailure { log.error("Could not process a command from the Vendor Platform", it) }
        }
    }

    private fun processOne(command: SignedCommand, clinicId: UUID) {
        val now = clock.instant()
        val verification = VendorCommandVerifier(keyring.keys).verify(command.keyId, command.payload, command.signature, clinicId, now)
        when (verification) {
            is VendorCommandVerification.Invalid -> {
                log.warn("Rejected a command from the Vendor Platform: {}", verification.reason.code)
                // Without a readable id there is nothing the vendor could match the answer to.
                val id = verification.commandId ?: return
                if (repository.find(id) != null) return // a forged copy must not replace a real outcome
                repository.insert(ProcessedCommand(id, UNVERIFIED, null, CommandOutcome.REJECTED, verification.reason.code, null, now))
            }
            is VendorCommandVerification.Valid -> apply(verification.payload, now)
        }
    }

    private fun apply(payload: VendorCommandPayload, now: Instant) {
        val existing = repository.find(payload.commandId)
        if (existing != null) {
            // Resent: the vendor never received our answer (it stops sending once it has one). Never apply twice.
            if (existing.reportedAt != null) repository.markUnreported(existing.id)
            return
        }
        fun rejected(code: String) = ProcessedCommand(payload.commandId, payload.type, payload.issuedAt, CommandOutcome.REJECTED, code, null, now)
        try {
            transactions.executeWithoutResult {
                if (repository.newerApplied(payload.type, payload.issuedAt)) throw DomainException(SUPERSEDED)
                val login = applyInTransaction(payload)
                repository.insert(ProcessedCommand(payload.commandId, payload.type, payload.issuedAt, CommandOutcome.APPLIED, null, login, now))
            }
            log.info("Applied {} from the Vendor Platform", payload.type)
        } catch (ex: DomainException) {
            log.warn("Rejected {} from the Vendor Platform: {}", payload.type, ex.code)
            transactions.executeWithoutResult { repository.insert(rejected(ex.code)) }
        }
    }

    private fun applyInTransaction(payload: VendorCommandPayload): String {
        fun hash() = payload.passwordHash ?: throw DomainException("vendor_access.invalid_hash")
        return when (payload.type) {
            VendorCommandTypes.SET_OWNER_PASSWORD -> vendorAccess.setOwnerPasswordHash(hash(), payload.commandId)
            VendorCommandTypes.SET_VENDOR_SUPPORT_PASSWORD -> vendorAccess.setVendorSupportPasswordHash(hash(), payload.commandId)
            // A newer vendor may know more types than this build: refuse, never guess.
            else -> throw DomainException("command.unsupported_type")
        }
    }

    companion object {
        const val UNVERIFIED = "UNVERIFIED"
        const val SUPERSEDED = "command.superseded"

        /** Same cap as the vendor accepts per heartbeat. */
        const val MAX_RESULTS_PER_HEARTBEAT = 50
        const val MAX_COMMANDS_PER_HEARTBEAT = 20
    }
}
