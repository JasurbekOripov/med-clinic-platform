package uz.medclinic.clinic.inpatient.domain

import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/**
 * Owner's rule: the bed-day changes at 12:00 (noon), like a hotel. Arriving before noon counts as arriving at noon;
 * every started 24 hours after that noon is one bed-day, and a stay is at least one day.
 * 27 Nov 09:00 → 28 Nov 11:00 = 1; 27 Nov 15:00 → 29 Nov 11:00 = 2; 27 Nov 15:00 → 27 Nov 18:00 = 1.
 */
object BedDays {
    private val NOON: LocalTime = LocalTime.NOON
    private val DAY: Duration = Duration.ofHours(24)

    fun count(admittedAt: Instant, until: Instant, zone: ZoneId): Int {
        val firstNoon = admittedAt.atZone(zone).toLocalDate().atTime(NOON).atZone(zone).toInstant()
        val elapsed = Duration.between(firstNoon, until)
        if (elapsed <= Duration.ZERO) return 1
        val days = elapsed.toMillis() / DAY.toMillis() + if (elapsed.toMillis() % DAY.toMillis() == 0L) 0 else 1
        return maxOf(1, days.toInt())
    }
}

data class Ward(
    val id: UUID,
    val name: String,
    val beds: Int,
    /** The price-list service billed once per bed-day. */
    val serviceId: UUID,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        fun validated(name: String?, beds: Int?, serviceId: UUID?): Triple<String, Int, UUID> {
            val errors = mutableListOf<FieldViolation>()
            val cleanName = Text.clean(name)
            if (cleanName == null) errors += FieldViolation("name", "validation.not_blank")
            else if (cleanName.length > 100) errors += FieldViolation("name", "validation.size", mapOf("max" to 100))
            if (beds == null || beds !in 1..100) errors += FieldViolation("beds", "validation.range", mapOf("min" to 1, "max" to 100))
            if (serviceId == null) errors += FieldViolation("serviceId", "validation.not_null")
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return Triple(cleanName!!, beds!!, serviceId!!)
        }
    }
}

enum class StayStatus { ADMITTED, DISCHARGED }

data class Stay(
    val id: UUID,
    val patientId: UUID,
    val wardId: UUID,
    val bedNo: Int,
    val visitId: UUID,
    val status: StayStatus,
    val admittedAt: Instant,
    val admittedBy: UUID?,
    val dischargedAt: Instant?,
    val dischargedBy: UUID?,
    /** Bed-days added to the visit so far (paid or not). */
    val billedDays: Int,
    val version: Int,
) {
    fun usedDays(now: Instant, zone: ZoneId): Int = BedDays.count(admittedAt, dischargedAt ?: now, zone)

    fun withMoreDays(n: Int): Stay {
        if (status != StayStatus.ADMITTED) throw DomainException("stay.discharged")
        if (n !in 1..60) throw ValidationException("days", "validation.range", mapOf("min" to 1, "max" to 60))
        return copy(billedDays = billedDays + n)
    }

    fun discharged(by: UUID, now: Instant, billedDays: Int): Stay {
        if (status != StayStatus.ADMITTED) throw DomainException("stay.discharged")
        return copy(status = StayStatus.DISCHARGED, dischargedAt = now, dischargedBy = by, billedDays = billedDays)
    }
}

enum class NoteKind { INSTRUCTION, NURSE_NOTE }

data class StayNote(val id: UUID, val stayId: UUID, val kind: NoteKind, val authorId: UUID, val authorName: String, val text: String, val createdAt: Instant) {
    companion object {
        fun text(raw: String?): String {
            val clean = Text.cleanMultiline(raw) ?: throw ValidationException("text", "validation.not_blank")
            if (clean.length > 4000) throw ValidationException("text", "validation.size", mapOf("max" to 4000))
            return clean
        }
    }
}

interface WardRepository {
    fun insert(ward: Ward)
    fun findById(id: UUID): Ward?
    fun findAll(): List<Ward>
    fun update(ward: Ward): Ward
}

interface StayRepository {
    fun insert(stay: Stay)
    fun findById(id: UUID): Stay?
    fun lock(id: UUID): Stay?
    fun update(stay: Stay): Stay
    fun current(): List<Stay>
    fun currentOf(patientId: UUID): Stay?
    fun byPatient(patientId: UUID): List<Stay>
    fun occupiedBeds(wardId: UUID): Set<Int>
    fun addNote(note: StayNote)
    fun notes(stayId: UUID): List<StayNote>
}
