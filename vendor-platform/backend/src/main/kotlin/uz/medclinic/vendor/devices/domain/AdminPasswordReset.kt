package uz.medclinic.vendor.devices.domain

import uz.medclinic.vendorprotocol.AdminPasswordOutcome
import java.time.Instant
import java.util.UUID

enum class AdminPasswordResetState { WAITING, DELIVERED, FINISHED, CANCELLED }

/**
 * A new password for a clinic server's Admin, typed at the vendor (owner's decision, 2026-12-18). Only the bcrypt hash
 * is kept, and only until the server answers.
 */
data class AdminPasswordReset(
    val id: UUID,
    val clinicId: UUID,
    val branchId: UUID,
    val login: String,
    val passwordHash: String?,
    val createdBy: UUID,
    val createdAt: Instant,
    val deliveredAt: Instant?,
    val outcome: AdminPasswordOutcome?,
    val finishedAt: Instant?,
    val cancelledAt: Instant?,
) {
    val state: AdminPasswordResetState
        get() = when {
            cancelledAt != null -> AdminPasswordResetState.CANCELLED
            finishedAt != null -> AdminPasswordResetState.FINISHED
            deliveredAt != null -> AdminPasswordResetState.DELIVERED
            else -> AdminPasswordResetState.WAITING
        }

    val open: Boolean get() = cancelledAt == null && finishedAt == null
}

interface AdminPasswordResetRepository {
    fun insert(reset: AdminPasswordReset)
    fun findById(id: UUID): AdminPasswordReset?
    fun findOpenByBranch(branchId: UUID): AdminPasswordReset?
    fun findByBranch(branchId: UUID, limit: Int): List<AdminPasswordReset>

    /** Cancels and forgets the hash; false when it was no longer open. */
    fun cancel(id: UUID, at: Instant): Boolean
    fun markDelivered(id: UUID, at: Instant)

    /** Records the server's answer and forgets the hash; false when it was no longer open. */
    fun finish(id: UUID, outcome: AdminPasswordOutcome, at: Instant): Boolean
}
