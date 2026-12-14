package uz.medclinic.clinic.queues.application

import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.queues.api.SlipLine
import uz.medclinic.clinic.queues.api.TicketQueries
import uz.medclinic.clinic.queues.api.TicketSlip
import uz.medclinic.clinic.queues.domain.QueueRepository
import uz.medclinic.clinic.queues.domain.QueueRouter
import uz.medclinic.clinic.queues.domain.Routable
import uz.medclinic.clinic.queues.domain.Ticket
import uz.medclinic.clinic.queues.domain.TicketItem
import uz.medclinic.clinic.queues.domain.TicketRepository
import uz.medclinic.clinic.queues.domain.TicketStatus
import uz.medclinic.clinic.visits.api.PaidItem
import uz.medclinic.clinic.visits.api.VisitItemsAllowed
import uz.medclinic.clinic.visits.api.VisitItemsCancelled
import uz.medclinic.clinic.visits.api.VisitItemsOrdered
import uz.medclinic.clinic.visits.api.VisitItemsPaid
import java.time.Instant
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

@Service
class TicketService(
    private val queues: QueueRepository,
    private val tickets: TicketRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : TicketQueries {
    private companion object {
        val VISIBLE = setOf(TicketStatus.WAITING, TicketStatus.DONE)
    }

    /**
     * Runs inside the ordering transaction: services get their room's number at registration, so Reception prints it
     * on the check. One ticket per room and visit per day: a service added later to the same room joins the open
     * ticket (same number); after the patient was seen, it gets a new number. The ticket stays PENDING (off the queue
     * screen) until a service of it is paid or allowed.
     */
    @EventListener
    fun onOrdered(event: VisitItemsOrdered) {
        val day = TashkentTime.dateOf(event.at)
        val open = tickets.findByVisit(event.visitId)
            .filter { it.day == day && (it.status == TicketStatus.PENDING || it.status == TicketStatus.WAITING) }
            .associateBy { it.queueId }
        assign(event.visitId, event.patientId, event.items, day, event.at, paid = false, paymentId = null, open = open)
    }

    /** Runs inside the payment transaction: the paid services' tickets join the queue. */
    @EventListener
    fun onPaid(event: VisitItemsPaid) = release(event.visitId, event.patientId, event.items, event.paymentId, event.at)

    /** The Admin let unpaid services be served: they join the queue like paid ones. */
    @EventListener
    fun onAllowed(event: VisitItemsAllowed) = release(event.visitId, event.patientId, event.items, null, event.at)

    /** Unpaid services cancelled: they leave their tickets; a ticket left empty is cancelled (its number is not reused). */
    @EventListener
    fun onCancelled(event: VisitItemsCancelled) {
        val affected = tickets.findByItems(event.itemIds)
        tickets.removeItems(event.itemIds)
        affected.filter { t -> t.status == TicketStatus.PENDING && t.items.all { it.visitItemId in event.itemIds } }
            .forEach { tickets.setState(it.id, TicketStatus.CANCELLED, null) }
    }

    private fun release(visitId: UUID, patientId: UUID, items: List<PaidItem>, paymentId: UUID?, at: Instant) {
        val ids = items.map { it.id }.toSet()
        val held = tickets.findByItems(ids)
        tickets.markItemsPaid(ids)
        held.filter { it.status == TicketStatus.PENDING }.forEach { tickets.setState(it.id, TicketStatus.WAITING, paymentId) }
        // Services ordered before numbers were given at registration (or before their room had a queue): numbered now.
        val numbered = held.flatMap { t -> t.items.map { it.visitItemId } }.toSet()
        val rest = items.filter { it.id !in numbered }
        if (rest.isNotEmpty()) assign(visitId, patientId, rest, TashkentTime.dateOf(at), at, paid = true, paymentId = paymentId, open = emptyMap())
    }

    private fun assign(
        visitId: UUID, patientId: UUID, items: List<PaidItem>, day: LocalDate, at: Instant,
        paid: Boolean, paymentId: UUID?, open: Map<UUID, Ticket>,
    ) {
        val byId = items.associateBy { it.id }
        val routed = QueueRouter.route(items.map { Routable(it.id, it.serviceId, it.doctorId) }, queues.findAll())
        routed.toSortedMap().forEach { (queueId, routes) ->
            val lines = routes.map { r -> byId.getValue(r.itemId).let { TicketItem(it.id, it.serviceName, it.doctorName, it.amount, paid) } }
            val existing = open[queueId]
            if (existing != null) {
                tickets.addItems(existing.id, lines)
            } else {
                tickets.insert(
                    Ticket(
                        id = Ids.newId(), queueId = queueId, day = day, number = tickets.nextNumber(queueId, day),
                        visitId = visitId, patientId = patientId, paymentId = paymentId, items = lines,
                        status = if (paid) TicketStatus.WAITING else TicketStatus.PENDING, createdAt = at, doneAt = null, doneBy = null, version = 0,
                    ),
                )
            }
        }
    }

    /** Queue numbers of one visit for the registration check (all rooms, paid or not), in queue name order. */
    @Transactional(readOnly = true)
    override fun byVisit(visitId: UUID): List<TicketSlip> = slips(tickets.findByVisit(visitId).filter { it.status != TicketStatus.CANCELLED })


    @Transactional(readOnly = true)
    override fun byPayment(paymentId: UUID): List<TicketSlip> = slips(tickets.findByPayment(paymentId))

    private fun slips(list: List<Ticket>): List<TicketSlip> {
        val queuesById = queues.findAll().associateBy { it.id }
        return list.mapNotNull { t ->
            val q = queuesById[t.queueId] ?: return@mapNotNull null
            TicketSlip(t.id, Ticket.label(q.details.prefix, t.number), q.details.name, q.details.room, t.day, t.items.map { SlipLine(it.serviceName, it.doctorName, it.amount) })
        }.sortedBy { it.queueName }
    }

    @Transactional(readOnly = true)
    fun today(queueId: UUID, day: LocalDate?): Pair<String, List<Ticket>> {
        // Another doctor's queue reads as missing rather than forbidden: its existence is not this user's business.
        val queue = queues.findById(queueId)?.takeIf(QueueVisibility::canSee) ?: throw NotFoundException("queue", queueId)
        return queue.details.prefix to tickets.findByQueue(queueId, day ?: TashkentTime.dateOf(clock.instant()))
    }

    @Transactional
    fun setDone(id: UUID, version: Int, done: Boolean): Ticket {
        val current = tickets.findById(id)
            ?.takeIf { t -> queues.findById(t.queueId)?.let(QueueVisibility::canSee) == true && t.status in VISIBLE }
            ?: throw NotFoundException("ticket", id)
        if (current.version != version) throw VersionConflictException("ticket", id)
        val changed = if (done) current.markDone(CurrentActor.staffId(), clock.instant()) else current.reopen()
        val updated = tickets.update(changed)
        audit.record(AuditEvent(if (done) "ticket.done" else "ticket.reopened", "ticket", id, after = mapOf("queueId" to current.queueId, "number" to current.number)))
        return updated
    }
}
