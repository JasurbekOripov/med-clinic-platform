package uz.medclinic.clinic.operations.domain

import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class OperationStatus { PLANNED, DONE, CANCELLED }

/** The usual kinds of anesthesia; the details go into the protocol. */
enum class Anesthesia { GENERAL, SPINAL, EPIDURAL, LOCAL, SEDATION, NONE }

const val MAX_PROTOCOL = 20_000

data class OperatingRoom(
    val id: UUID,
    val name: String,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        fun cleanName(raw: String?): String {
            val name = Text.clean(raw) ?: throw ValidationException("name", "validation.not_blank")
            if (name.length > 100) throw ValidationException("name", "validation.size", mapOf("max" to 100))
            return name
        }
    }
}

/** What is planned: who, what, where, when and by whom. */
data class OperationPlan(
    val patientId: UUID,
    val roomId: UUID?,
    val plannedAt: Instant,
    val durationMin: Int,
    val procedure: String,
    val surgeonId: UUID,
    val assistants: String?,
    val anesthesiologistId: UUID?,
    val anesthesia: Anesthesia,
    val note: String?,
) {
    val endsAt: Instant get() = plannedAt.plus(Duration.ofMinutes(durationMin.toLong()))

    fun overlaps(other: OperationPlan): Boolean = plannedAt < other.endsAt && other.plannedAt < endsAt

    companion object {
        /** Cleans and checks every field at once. */
        @Suppress("LongParameterList")
        fun of(
            patientId: UUID?, roomId: UUID?, plannedAt: Instant?, durationMin: Int?, procedure: String?, surgeonId: UUID?,
            assistants: String?, anesthesiologistId: UUID?, anesthesia: Anesthesia?, note: String?,
        ): OperationPlan {
            val errors = mutableListOf<FieldViolation>()
            if (patientId == null) errors += FieldViolation("patientId", "validation.not_null")
            if (plannedAt == null) errors += FieldViolation("plannedAt", "validation.not_null")
            if (durationMin == null || durationMin !in 5..1440) errors += FieldViolation("durationMin", "validation.range", mapOf("min" to 5, "max" to 1440))
            val cleanProcedure = Text.clean(procedure)
            if (cleanProcedure == null) errors += FieldViolation("procedure", "validation.not_blank")
            else if (cleanProcedure.length > 300) errors += FieldViolation("procedure", "validation.size", mapOf("max" to 300))
            if (surgeonId == null) errors += FieldViolation("surgeonId", "validation.not_null")
            val cleanAssistants = Text.clean(assistants)
            if ((cleanAssistants?.length ?: 0) > 500) errors += FieldViolation("assistants", "validation.size", mapOf("max" to 500))
            val cleanNote = Text.cleanMultiline(note)
            if ((cleanNote?.length ?: 0) > 2000) errors += FieldViolation("note", "validation.size", mapOf("max" to 2000))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return OperationPlan(
                patientId!!, roomId, plannedAt!!, durationMin!!, cleanProcedure!!, surgeonId!!, cleanAssistants, anesthesiologistId,
                anesthesia ?: Anesthesia.NONE, cleanNote,
            )
        }
    }
}

data class Operation(
    val id: UUID,
    val plan: OperationPlan,
    val surgeonName: String,
    val anesthesiologistName: String?,
    val status: OperationStatus,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val protocol: String?,
    val doneAt: Instant?,
    val doneBy: UUID?,
    val cancelReason: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val version: Int,
) {
    /** Only a planned operation can be moved or changed; a done or cancelled one is a record. */
    fun replanned(plan: OperationPlan, surgeonName: String, anesthesiologistName: String?, now: Instant): Operation {
        requirePlanned()
        return copy(plan = plan, surgeonName = surgeonName, anesthesiologistName = anesthesiologistName, updatedAt = now)
    }

    fun done(startedAt: Instant?, endedAt: Instant?, protocol: String?, by: UUID, now: Instant): Operation {
        requirePlanned()
        val errors = mutableListOf<FieldViolation>()
        if (startedAt == null) errors += FieldViolation("startedAt", "validation.not_null")
        if (endedAt == null) errors += FieldViolation("endedAt", "validation.not_null")
        if (startedAt != null && endedAt != null && endedAt < startedAt) errors += FieldViolation("endedAt", "operation.end_before_start")
        if (endedAt != null && endedAt > now.plus(Duration.ofMinutes(5))) errors += FieldViolation("endedAt", "operation.in_future")
        val clean = cleanProtocol(protocol, errors)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return copy(status = OperationStatus.DONE, startedAt = startedAt, endedAt = endedAt, protocol = clean, doneAt = now, doneBy = by, updatedAt = now)
    }

    /** The surgeon (or whoever closed it) may correct the protocol on the day it was written, like a conclusion. */
    fun protocolEdited(protocol: String?, by: UUID, today: LocalDate, doneDay: LocalDate, now: Instant): Operation {
        if (status != OperationStatus.DONE) throw DomainException("operation.not_done")
        if (by != doneBy && by != plan.surgeonId) throw DomainException("operation.not_author", DomainException.Kind.FORBIDDEN)
        if (today != doneDay) throw DomainException("operation.locked")
        val errors = mutableListOf<FieldViolation>()
        val clean = cleanProtocol(protocol, errors)
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return copy(protocol = clean, updatedAt = now)
    }

    fun cancelled(reason: String?, now: Instant): Operation {
        requirePlanned()
        val clean = Text.clean(reason) ?: throw ValidationException("reason", "validation.not_blank")
        if (clean.length > 500) throw ValidationException("reason", "validation.size", mapOf("max" to 500))
        return copy(status = OperationStatus.CANCELLED, cancelReason = clean, updatedAt = now)
    }

    private fun requirePlanned() {
        if (status != OperationStatus.PLANNED) throw DomainException("operation.not_planned")
    }

    private fun cleanProtocol(raw: String?, errors: MutableList<FieldViolation>): String? {
        val clean = Text.cleanMultiline(raw)
        if (clean == null) errors += FieldViolation("protocol", "validation.not_blank")
        else if (clean.length > MAX_PROTOCOL) errors += FieldViolation("protocol", "validation.size", mapOf("max" to MAX_PROTOCOL))
        return clean
    }
}

interface OperatingRoomRepository {
    fun insert(room: OperatingRoom)
    fun update(room: OperatingRoom): OperatingRoom
    fun findById(id: UUID): OperatingRoom?
    fun findAll(): List<OperatingRoom>
}

interface OperationRepository {
    fun insert(operation: Operation)
    fun update(operation: Operation): Operation
    fun findById(id: UUID): Operation?
    fun findPlannedBetween(from: Instant, to: Instant): List<Operation>
    fun findBetween(from: Instant, to: Instant): List<Operation>
    fun findByPatient(patientId: UUID): List<Operation>
    fun countPlannedInRoom(roomId: UUID, from: Instant): Int
}
