package uz.medclinic.clinic.visits.api

import java.time.Instant
import java.util.UUID

/** One unpaid service as the cashier sees it. */
data class BillableItem(
    val id: UUID,
    val serviceId: UUID,
    val groupName: String,
    val doctorId: UUID?,
    val serviceName: String,
    val doctorName: String?,
    val price: Long,
    val discount: Long,
    val amount: Long,
    /** The Admin let the patient be served before paying (debt). */
    val allowed: Boolean,
)

data class BillableVisit(val visitId: UUID, val visitNo: Long, val patientId: UUID, val createdAt: Instant, val items: List<BillableItem>) {
    val total: Long get() = items.sumOf { it.amount }
}

data class RefundedItem(val itemId: UUID, val visitId: UUID, val patientId: UUID, val serviceName: String, val paymentId: UUID, val amount: Long)

/** Used by the cashier module; the visit stays the single owner of each service's payment state. */
interface VisitBilling {
    /** Visits that still have unpaid services, newest first. */
    fun unpaid(offset: Long, limit: Int): Pair<List<BillableVisit>, Long>

    /**
     * Locks the visit until the transaction ends and returns exactly [itemIds], which must all be unpaid services of
     * that visit (`visit.item_not_payable` otherwise), so two cashiers can never take money for the same service.
     */
    fun lockForPayment(visitId: UUID, itemIds: Set<UUID>): BillableVisit

    /** Marks the locked items paid and publishes [VisitItemsPaid] in the same transaction. */
    fun markPaid(visitId: UUID, itemIds: Set<UUID>, paymentId: UUID, at: Instant)

    /** Admin's refund: the paid service becomes REFUNDED (`visit.item_not_refundable` otherwise). */
    fun markRefunded(itemId: UUID, at: Instant): RefundedItem

    /** Debts: services the Admin allowed before payment and still unpaid. */
    fun debts(): List<BillableVisit>
}

/** One ordered service as medical modules see it. */
data class VisitItemInfo(
    val itemId: UUID,
    val visitId: UUID,
    val patientId: UUID,
    val serviceName: String,
    val doctorId: UUID?,
    /** Paid, or allowed by the Admin before payment: medical staff may work on it. */
    val visibleToMedicalStaff: Boolean,
)

/** Payment state of one ordered service, for modules that bill through visits (e.g. inpatient bed-days). */
data class ItemState(val itemId: UUID, val serviceId: UUID, val status: String, val allowed: Boolean, val amount: Long) {
    /** Paid, or allowed by the Admin before payment: medical staff may see the patient for it. */
    val released: Boolean get() = status == "PAID" || (status == "UNPAID" && allowed)
}

/**
 * Ordering on behalf of another module (inpatient stays bill bed-days as ordinary services, so payment, receipts,
 * refunds and shift reports work unchanged). The visit row is locked, so it never conflicts with Reception's edits.
 */
interface VisitOrdering {
    /** New visit with [count] copies of [serviceId]; returns the visit id. */
    fun open(patientId: UUID, serviceId: UUID, count: Int): UUID
    fun addCopies(visitId: UUID, serviceId: UUID, count: Int)
    fun items(visitId: UUID): List<ItemState>
    fun cancelUnpaid(visitId: UUID, itemIds: Set<UUID>, reason: String)
}

/** Visits referred by one agent whose first payment fell in the period (and not fully refunded): fee owed. */
data class AgentReferral(val agentId: UUID, val agentName: String, val paidVisits: Int, val owed: Long)

data class VisitStats(val visits: Int, val patients: Int)

interface VisitReports {
    fun agentReferrals(from: Instant, to: Instant): List<AgentReferral>

    /** Visits with at least one paid service in the period, and how many different patients they were. */
    fun stats(from: Instant, to: Instant): VisitStats
}

interface VisitQueries {
    fun item(itemId: UUID): VisitItemInfo?
}

/** A service that has just been paid, with what queues need to route it to a room. */
data class PaidItem(
    val id: UUID,
    val serviceId: UUID,
    val serviceName: String,
    val doctorId: UUID?,
    val doctorName: String?,
    val amount: Long,
)

/**
 * Published (synchronously, inside the payment transaction) when services become paid: they are now visible to
 * doctors and lab, and the queues module gives them queue numbers.
 */
data class VisitItemsPaid(val visitId: UUID, val patientId: UUID, val items: List<PaidItem>, val paymentId: UUID, val at: Instant)

/**
 * Published when the Admin lets unpaid services be served (emergency): medical modules (e.g. the lab work list) treat
 * them like paid ones; queues still number them only at payment.
 */
data class VisitItemsAllowed(val visitId: UUID, val patientId: UUID, val items: List<PaidItem>, val at: Instant)

/**
 * Published when Reception orders services (a new visit or services added to it): the queues module gives them their
 * room's queue number at once, so it can be printed on the registration check. Not a payment: medical modules wait
 * for [VisitItemsPaid] / [VisitItemsAllowed].
 */
data class VisitItemsOrdered(val visitId: UUID, val patientId: UUID, val items: List<PaidItem>, val at: Instant)

/** Published when unpaid services are cancelled: their queue numbers are given up. */
data class VisitItemsCancelled(val visitId: UUID, val itemIds: Set<UUID>)
