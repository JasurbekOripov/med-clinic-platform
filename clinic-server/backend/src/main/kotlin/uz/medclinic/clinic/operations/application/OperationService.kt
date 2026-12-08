package uz.medclinic.clinic.operations.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.operations.domain.OperatingRoom
import uz.medclinic.clinic.operations.domain.OperatingRoomRepository
import uz.medclinic.clinic.operations.domain.Operation
import uz.medclinic.clinic.operations.domain.OperationPlan
import uz.medclinic.clinic.operations.domain.OperationRepository
import uz.medclinic.clinic.operations.domain.OperationStatus
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.patients.api.PatientSummary
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** An operation with what screens show next to it. */
data class OperationView(val operation: Operation, val patient: PatientSummary?, val roomName: String?)

@Service
class OperationService(
    private val operations: OperationRepository,
    private val rooms: OperatingRoomRepository,
    private val patients: PatientQueries,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    // ---------- journal ----------

    /** Operations planned from [from] to [to] (Tashkent days, inclusive), in time order. */
    @Transactional(readOnly = true)
    fun between(from: LocalDate, to: LocalDate): List<OperationView> {
        if (to < from || from.plusDays(62) < to) throw ValidationException("to", "validation.range")
        return views(operations.findBetween(TashkentTime.startOfDay(from), TashkentTime.endOfDayExclusive(to)))
    }

    @Transactional(readOnly = true)
    fun byPatient(patientId: UUID): List<OperationView> = views(operations.findByPatient(patientId))

    @Transactional(readOnly = true)
    fun get(id: UUID): OperationView = views(listOf(load(id))).single()

    @Transactional
    fun schedule(plan: OperationPlan): OperationView {
        checkPlan(plan, null)
        val now = clock.instant()
        val operation = Operation(
            Ids.newId(), plan, nameOf(plan.surgeonId, "surgeonId"), plan.anesthesiologistId?.let { nameOf(it, "anesthesiologistId") },
            OperationStatus.PLANNED, null, null, null, null, null, null, now, now, 0,
        )
        operations.insert(operation)
        audit.record(AuditEvent("operation.planned", ENTITY, operation.id, after = snapshot(operation)))
        return get(operation.id)
    }

    @Transactional
    fun replan(id: UUID, version: Int, plan: OperationPlan): OperationView {
        val current = loadVersion(id, version)
        if (plan.patientId != current.plan.patientId) throw ValidationException("patientId", "operation.patient_fixed")
        checkPlan(plan, current)
        val updated = operations.update(
            current.replanned(plan, nameOf(plan.surgeonId, "surgeonId"), plan.anesthesiologistId?.let { nameOf(it, "anesthesiologistId") }, clock.instant()),
        )
        audit.record(AuditEvent("operation.replanned", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return get(id)
    }

    @Transactional
    fun complete(id: UUID, version: Int, startedAt: Instant?, endedAt: Instant?, protocol: String?): OperationView {
        val current = loadVersion(id, version)
        val updated = operations.update(current.done(startedAt, endedAt, protocol, CurrentActor.staffId(), clock.instant()))
        audit.record(AuditEvent("operation.done", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return get(id)
    }

    @Transactional
    fun editProtocol(id: UUID, version: Int, protocol: String?): OperationView {
        val current = loadVersion(id, version)
        val now = clock.instant()
        val doneDay = TashkentTime.dateOf(current.doneAt ?: now)
        val updated = operations.update(current.protocolEdited(protocol, CurrentActor.staffId(), TashkentTime.dateOf(now), doneDay, now))
        audit.record(AuditEvent("operation.protocol_edited", ENTITY, id, before = mapOf("protocol" to current.protocol), after = mapOf("protocol" to updated.protocol)))
        return get(id)
    }

    @Transactional
    fun cancel(id: UUID, version: Int, reason: String?): OperationView {
        val current = loadVersion(id, version)
        val updated = operations.update(current.cancelled(reason, clock.instant()))
        audit.record(AuditEvent("operation.cancelled", ENTITY, id, before = snapshot(current), after = mapOf("reason" to updated.cancelReason)))
        return get(id)
    }

    /** The surgeon's signature image for the printed protocol. */
    @Transactional(readOnly = true)
    fun signature(id: UUID): Pair<ByteArray, String> = staff.signature(load(id).plan.surgeonId) ?: throw NotFoundException("signature", id)

    // ---------- operating rooms (Admin) ----------

    @Transactional(readOnly = true)
    fun rooms(): List<OperatingRoom> = rooms.findAll()

    @Transactional
    fun createRoom(name: String?): OperatingRoom {
        val now = clock.instant()
        val room = OperatingRoom(Ids.newId(), OperatingRoom.cleanName(name), true, now, now, null, 0)
        rooms.insert(room)
        audit.record(AuditEvent("operating_room.created", ROOM, room.id, after = mapOf("name" to room.name)))
        return room
    }

    @Transactional
    fun updateRoom(id: UUID, version: Int, name: String?, active: Boolean): OperatingRoom {
        val current = loadRoom(id, version)
        val updated = rooms.update(current.copy(name = OperatingRoom.cleanName(name), active = active, updatedAt = clock.instant()))
        audit.record(AuditEvent("operating_room.updated", ROOM, id, before = mapOf("name" to current.name, "active" to current.active), after = mapOf("name" to updated.name, "active" to updated.active)))
        return updated
    }

    /** A room with planned operations ahead cannot go: they would lose their room silently. */
    @Transactional
    fun deleteRoom(id: UUID, version: Int) {
        val current = loadRoom(id, version)
        val planned = operations.countPlannedInRoom(id, clock.instant().minus(Duration.ofDays(1)))
        if (planned > 0) throw DomainException("operation.room_in_use", DomainException.Kind.CONFLICT, mapOf("count" to planned))
        val now = clock.instant()
        rooms.update(current.copy(deletedAt = now, updatedAt = now))
        audit.record(AuditEvent("operating_room.deleted", ROOM, id, before = mapOf("name" to current.name)))
    }

    // ---------- rules ----------

    private fun checkPlan(plan: OperationPlan, current: Operation?) {
        if (patients.find(plan.patientId) == null) throw ValidationException("patientId", "operation.unknown_patient")
        if (plan.roomId != null && plan.roomId != current?.plan?.roomId) {
            val room = rooms.findById(plan.roomId)
            if (room == null || !room.active) throw ValidationException("roomId", "operation.unknown_room")
        }
        // One operation at a time per room: overlapping planned operations in the same room are refused.
        if (plan.roomId != null) {
            val clash = operations.findPlannedBetween(plan.plannedAt.minus(Duration.ofDays(1)), plan.endsAt)
                .firstOrNull { it.id != current?.id && it.plan.roomId == plan.roomId && it.plan.overlaps(plan) }
            if (clash != null) {
                throw DomainException(
                    "operation.room_busy", DomainException.Kind.CONFLICT,
                    mapOf("procedure" to clash.plan.procedure, "from" to clash.plan.plannedAt.toString(), "to" to clash.plan.endsAt.toString()),
                )
            }
        }
    }

    private fun nameOf(staffId: UUID, field: String): String = staff.find(staffId)?.fullName ?: throw ValidationException(field, "operation.unknown_staff")

    private fun views(list: List<Operation>): List<OperationView> {
        val people = patients.findAll(list.map { it.plan.patientId }.toSet())
        val roomNames = rooms.findAll().associate { it.id to it.name }
        return list.map { OperationView(it, people[it.plan.patientId], it.plan.roomId?.let(roomNames::get)) }
    }

    private fun load(id: UUID): Operation = operations.findById(id) ?: throw NotFoundException(ENTITY, id)

    private fun loadVersion(id: UUID, version: Int): Operation = load(id).also { if (it.version != version) throw VersionConflictException(ENTITY, id) }

    private fun loadRoom(id: UUID, version: Int): OperatingRoom =
        (rooms.findById(id) ?: throw NotFoundException(ROOM, id)).also { if (it.version != version) throw VersionConflictException(ROOM, id) }

    private fun snapshot(o: Operation) = mapOf(
        "patientId" to o.plan.patientId, "roomId" to o.plan.roomId, "plannedAt" to o.plan.plannedAt, "durationMin" to o.plan.durationMin,
        "procedure" to o.plan.procedure, "surgeon" to o.surgeonName, "anesthesia" to o.plan.anesthesia, "status" to o.status,
    )

    private companion object {
        const val ENTITY = "operation"
        const val ROOM = "operating_room"
    }
}
