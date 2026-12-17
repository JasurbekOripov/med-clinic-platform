package uz.medclinic.clinic.visits.application

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.agents.api.AgentQueries
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.CatalogQueries
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.visits.api.BillableItem
import uz.medclinic.clinic.visits.api.BillableVisit
import uz.medclinic.clinic.visits.api.PaidItem
import uz.medclinic.clinic.visits.api.RefundedItem
import uz.medclinic.clinic.visits.api.VisitBilling
import uz.medclinic.clinic.visits.api.VisitItemInfo
import uz.medclinic.clinic.visits.api.VisitItemsAllowed
import uz.medclinic.clinic.visits.api.VisitItemsCancelled
import uz.medclinic.clinic.visits.api.VisitItemsOrdered
import uz.medclinic.clinic.visits.api.VisitItemsPaid
import uz.medclinic.clinic.visits.api.VisitQueries
import uz.medclinic.clinic.visits.api.ItemState
import uz.medclinic.clinic.visits.api.VisitOrdering
import uz.medclinic.clinic.visits.domain.ItemStatus
import uz.medclinic.clinic.visits.domain.OrderedService
import uz.medclinic.clinic.visits.domain.PaymentState
import uz.medclinic.clinic.visits.domain.Visit
import uz.medclinic.clinic.visits.domain.VisitAgent
import uz.medclinic.clinic.visits.domain.VisitDiscount
import uz.medclinic.clinic.visits.domain.VisitItem
import uz.medclinic.clinic.visits.domain.VisitFilter
import uz.medclinic.clinic.visits.domain.VisitRepository
import uz.medclinic.clinic.visits.domain.VisitSort
import uz.medclinic.clinic.visits.domain.VisitSummary
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.Page
import uz.medclinic.platform.domain.PageQuery
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ServiceOrder(val serviceId: UUID, val doctorId: UUID?)

@Service
class VisitService(
    private val visits: VisitRepository,
    private val patients: PatientQueries,
    private val catalog: CatalogQueries,
    private val agents: AgentQueries,
    private val audit: AuditRecorder,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : VisitBilling, VisitQueries, VisitOrdering {
    @Transactional
    override fun open(patientId: UUID, serviceId: UUID, count: Int): UUID =
        create(patientId, null, null, List(count) { ServiceOrder(serviceId, null) }).id

    @Transactional
    override fun addCopies(visitId: UUID, serviceId: UUID, count: Int) {
        val current = visits.lock(visitId) ?: throw NotFoundException(ENTITY, visitId)
        val now = clock.instant()
        val actor = CurrentActor.get().actorId
        val quote = quote(ServiceOrder(serviceId, null))
        val updated = visits.update((1..count).fold(current) { v, _ -> v.add(quote, Ids.newId(), actor, now) })
        audit.record(AuditEvent("visit.service_added", ENTITY, visitId, before = snapshot(current), after = snapshot(updated)))
        ordered(current, updated)
    }

    @Transactional(readOnly = true)
    override fun items(visitId: UUID): List<ItemState> =
        (visits.findById(visitId) ?: throw NotFoundException(ENTITY, visitId)).items
            .map { ItemState(it.id, it.serviceId, it.status.name, it.allowance != null, it.amount) }

    @Transactional
    override fun cancelUnpaid(visitId: UUID, itemIds: Set<UUID>, reason: String) {
        if (itemIds.isEmpty()) return
        val current = visits.lock(visitId) ?: throw NotFoundException(ENTITY, visitId)
        val now = clock.instant()
        val actor = CurrentActor.get().actorId
        val updated = visits.update(itemIds.fold(current) { v, id -> v.cancel(id, reason, actor, now) })
        audit.record(AuditEvent("visit.service_cancelled", ENTITY, visitId, before = snapshot(current), after = snapshot(updated)))
        events.publishEvent(VisitItemsCancelled(visitId, itemIds))
    }

    @Transactional(readOnly = true)
    override fun item(itemId: UUID): VisitItemInfo? {
        val visit = visits.findByItem(itemId) ?: return null
        val item = visit.items.first { it.id == itemId }
        return VisitItemInfo(item.id, visit.id, visit.patientId, item.serviceName, item.doctorId, item.visibleToMedicalStaff)
    }

    @Transactional
    fun create(patientId: UUID, discountTypeId: UUID?, agentId: UUID?, orders: List<ServiceOrder>): Visit {
        patients.find(patientId) ?: throw ValidationException("patientId", "visit.unknown_patient")
        if (orders.isEmpty()) throw ValidationException("services", "validation.not_empty")
        if (orders.size > Visit.MAX_ITEMS) throw ValidationException("services", "validation.size", mapOf("max" to Visit.MAX_ITEMS))
        val now = clock.instant()
        val actor = CurrentActor.get().actorId
        val empty = Visit(Ids.newId(), 0, patientId, discountTypeId?.let(::discount), agentId?.let(::agent), emptyList(), actor, now, now, 0)
        val visit = orders.fold(empty) { v, order -> v.add(quote(order), Ids.newId(), actor, now) }
        val created = visits.insert(visit)
        audit.record(AuditEvent("visit.created", ENTITY, created.id, after = snapshot(created)))
        ordered(empty, created)
        return created
    }

    @Transactional
    fun addService(id: UUID, version: Int, order: ServiceOrder): Visit {
        val current = load(id, version)
        val updated = visits.update(current.add(quote(order), Ids.newId(), CurrentActor.get().actorId, clock.instant()))
        audit.record(AuditEvent("visit.service_added", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        ordered(current, updated)
        return updated
    }

    @Transactional
    fun cancelService(id: UUID, version: Int, itemId: UUID, reason: String?): Visit {
        val current = load(id, version)
        val updated = visits.update(current.cancel(itemId, reason, CurrentActor.get().actorId, clock.instant()))
        audit.record(AuditEvent("visit.service_cancelled", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        events.publishEvent(VisitItemsCancelled(id, setOf(itemId)))
        return updated
    }

    /** Discount and referral agent of the visit. */
    @Transactional
    fun update(id: UUID, version: Int, discountTypeId: UUID?, agentId: UUID?): Visit {
        val current = load(id, version)
        val now = clock.instant()
        val newDiscount = when (discountTypeId) {
            current.discount?.typeId -> current.discount // unchanged: keep the copy even if the type was edited since
            null -> null
            else -> discount(discountTypeId)
        }
        val newAgent = if (agentId == current.agent?.id) current.agent else agentId?.let(::agent)
        val changed = current.withAgent(newAgent, now).let { if (newDiscount != current.discount) it.withDiscount(newDiscount, now) else it }
        if (changed == current) return current
        val updated = visits.update(changed)
        audit.record(AuditEvent("visit.updated", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    /** Admin's emergency permission: serve before payment; the amount stays owed (a debt). */
    @Transactional
    fun allow(id: UUID, version: Int, itemIds: Set<UUID>, reason: String?): Visit {
        val current = load(id, version)
        val updated = visits.update(current.allow(itemIds, reason, CurrentActor.staffId(), clock.instant()))
        audit.record(AuditEvent("visit.services_allowed_unpaid", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        val allowed = updated.items.filter { it.id in itemIds }
            .map { PaidItem(it.id, it.serviceId, it.serviceName, it.doctorId, it.doctorName, it.amount) }
        events.publishEvent(VisitItemsAllowed(id, updated.patientId, allowed, clock.instant()))
        return updated
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): Visit = visits.findById(id) ?: throw NotFoundException(ENTITY, id)

    @Transactional(readOnly = true)
    fun byPatient(patientId: UUID): List<Visit> = visits.findByPatient(patientId, HISTORY_LIMIT)

    /**
     * Reception's visit list: [text] finds patients as the patients page does (name, phone or card number), the days
     * are Tashkent calendar days ([to] included), amounts are the visit's total in UZS.
     */
    @Transactional(readOnly = true)
    fun search(
        text: String?, from: LocalDate?, to: LocalDate?, payment: PaymentState?, minAmount: Long?, maxAmount: Long?, sort: VisitSort, page: PageQuery,
    ): Page<VisitSummary> {
        if (from != null && to != null && to < from) throw ValidationException("to", "visit.search_dates")
        if (minAmount != null && maxAmount != null && maxAmount < minAmount) throw ValidationException("maxAmount", "visit.search_amounts")
        val patientIds = text?.trim()?.takeIf { it.isNotEmpty() }?.let { patients.matching(it, SEARCH_PATIENTS) }
        if (patientIds != null && patientIds.isEmpty()) return Page(emptyList(), page.page, page.size, 0)
        val filter = VisitFilter(
            patientIds, from?.let(TashkentTime::startOfDay), to?.let(TashkentTime::endOfDayExclusive), payment,
            minAmount?.takeIf { it > 0 }, maxAmount, sort,
        )
        val (items, total) = visits.search(filter, page.offset, page.size)
        return Page(items, page.page, page.size, total)
    }

    // ---- VisitBilling (cashier)

    @Transactional(readOnly = true)
    override fun unpaid(offset: Long, limit: Int): Pair<List<BillableVisit>, Long> {
        val (items, total) = visits.findUnpaid(offset, limit)
        return items.map { billable(it, it.items.filter { i -> i.status == ItemStatus.UNPAID }) } to total
    }

    @Transactional
    override fun lockForPayment(visitId: UUID, itemIds: Set<UUID>): BillableVisit {
        val visit = visits.lock(visitId) ?: throw NotFoundException(ENTITY, visitId)
        return billable(visit, visit.requirePayable(itemIds))
    }

    @Transactional
    override fun markPaid(visitId: UUID, itemIds: Set<UUID>, paymentId: UUID, at: Instant) {
        val current = visits.lock(visitId) ?: throw NotFoundException(ENTITY, visitId)
        val updated = visits.update(current.markPaid(itemIds, paymentId, at))
        audit.record(AuditEvent("visit.services_paid", ENTITY, visitId, before = snapshot(current), after = snapshot(updated)))
        val paid = updated.items.filter { it.id in itemIds }
            .map { PaidItem(it.id, it.serviceId, it.serviceName, it.doctorId, it.doctorName, it.amount) }
        events.publishEvent(VisitItemsPaid(visitId, updated.patientId, paid, paymentId, at))
    }

    @Transactional
    override fun markRefunded(itemId: UUID, at: Instant): RefundedItem {
        val found = visits.findByItem(itemId) ?: throw NotFoundException(ENTITY, itemId)
        val current = visits.lock(found.id) ?: throw NotFoundException(ENTITY, found.id)
        val updated = visits.update(current.refund(itemId, at))
        audit.record(AuditEvent("visit.service_refunded", ENTITY, current.id, before = snapshot(current), after = snapshot(updated)))
        val item = updated.items.first { it.id == itemId }
        return RefundedItem(item.id, updated.id, updated.patientId, item.serviceName, item.paymentId!!, item.amount)
    }

    @Transactional(readOnly = true)
    override fun debts(): List<BillableVisit> =
        visits.findAllowedUnpaid(500).map { v -> billable(v, v.items.filter { it.status == ItemStatus.UNPAID && it.allowance != null }) }

    // ---- helpers

    /** Services new in [after] get their queue numbers (same transaction). */
    private fun ordered(before: Visit, after: Visit) {
        val old = before.items.map { it.id }.toSet()
        val added = after.items.filter { it.id !in old }
            .map { PaidItem(it.id, it.serviceId, it.serviceName, it.doctorId, it.doctorName, it.amount) }
        if (added.isNotEmpty()) events.publishEvent(VisitItemsOrdered(after.id, after.patientId, added, clock.instant()))
    }

    private fun billable(v: Visit, items: List<VisitItem>) = BillableVisit(
        v.id, v.visitNo, v.patientId, v.createdAt,
        items.map { BillableItem(it.id, it.serviceId, it.groupName, it.doctorId, it.serviceName, it.doctorName, it.price, it.discount, it.amount, it.allowance != null) },
    )

    private fun quote(order: ServiceOrder): OrderedService {
        val q = catalog.quote(order.serviceId, order.doctorId)
        return OrderedService(q.serviceId, q.serviceName, q.groupName, q.doctorId, q.doctorName, q.price)
    }

    private fun discount(id: UUID): VisitDiscount = catalog.discount(id).let { VisitDiscount(it.id, it.name, it.percent) }

    private fun agent(id: UUID): VisitAgent {
        val a = agents.find(id)?.takeIf { it.active } ?: throw ValidationException("agentId", "visit.unknown_agent")
        return VisitAgent(a.id, a.name, a.fee)
    }

    private fun load(id: UUID, version: Int): Visit {
        val visit = get(id)
        if (visit.version != version) throw VersionConflictException(ENTITY, id)
        return visit
    }

    /** Ids and amounts only: names of services are enough to read the log, no patient data. */
    private fun snapshot(v: Visit) = mapOf(
        "visitNo" to v.visitNo,
        "patientId" to v.patientId,
        "discount" to v.discount?.let { mapOf("name" to it.name, "percent" to it.percent) },
        "agent" to v.agent?.let { mapOf("id" to it.id, "fee" to it.fee) },
        "items" to v.items.map {
            mapOf(
                "id" to it.id, "service" to it.serviceName, "doctorId" to it.doctorId, "price" to it.price, "discount" to it.discount,
                "status" to it.status, "allowReason" to it.allowance?.reason, "cancelReason" to it.cancellation?.reason,
            )
        },
    )

    private companion object {
        const val ENTITY = "visit"
        const val HISTORY_LIMIT = 200

        /** Patients a text search narrows the visit list to (best matches first). */
        const val SEARCH_PATIENTS = 500
    }
}
