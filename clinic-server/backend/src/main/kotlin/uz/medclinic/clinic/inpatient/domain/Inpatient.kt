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

/** A floor of the inpatient department; its wards (rooms) are shown under it, floors in [sortOrder]. */
data class Floor(
    val id: UUID,
    val name: String,
    val sortOrder: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        fun validName(raw: String?): String {
            val clean = Text.clean(raw) ?: throw ValidationException("name", "validation.not_blank")
            if (clean.length > 50) throw ValidationException("name", "validation.size", mapOf("max" to 50))
            return clean
        }
    }
}

data class Ward(
    val id: UUID,
    val name: String,
    val beds: Int,
    /**
     * The service billed once per bed-day: the ward's own, kept by the server in a hidden price-list group from the
     * price the Admin types in the ward (owner, 2026-12-19). Wards made before may still point at a service of Narxlar
     * until they are saved again.
     */
    val serviceId: UUID,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
    /** The floor the ward is on; null for wards made before floors (owner, 2026-12-23). */
    val floorId: UUID? = null,
) {
    companion object {
        /** Same upper bound as every price in the price list (catches a mistyped extra digit). */
        const val MAX_PRICE: Long = 1_000_000_000

        /** Name, beds and the price per bed-day in UZS. */
        fun validated(name: String?, beds: Int?, price: Long?): Triple<String, Int, Long> {
            val errors = mutableListOf<FieldViolation>()
            val cleanName = Text.clean(name)
            if (cleanName == null) errors += FieldViolation("name", "validation.not_blank")
            else if (cleanName.length > 100) errors += FieldViolation("name", "validation.size", mapOf("max" to 100))
            if (beds == null || beds !in 1..100) errors += FieldViolation("beds", "validation.range", mapOf("min" to 1, "max" to 100))
            if (price == null) errors += FieldViolation("price", "validation.not_null")
            else if (price !in 0..MAX_PRICE) errors += FieldViolation("price", "validation.range", mapOf("min" to 0, "max" to MAX_PRICE))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return Triple(cleanName!!, beds!!, price!!)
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
    /** The bed-day service this stay bills, fixed at admission (the ward may get a service of its own later). */
    val serviceId: UUID,
    val status: StayStatus,
    val admittedAt: Instant,
    val admittedBy: UUID?,
    val dischargedAt: Instant?,
    val dischargedBy: UUID?,
    /** Bed-days added to the visit so far (paid or not). */
    val billedDays: Int,
    val version: Int,
    /**
     * The doctor who sent the patient in, chosen by Reception (owner, 2026-12-23); may be left empty. They earn their
     * inpatient pay rule on the paid bed-days of this stay.
     */
    val doctorId: UUID? = null,
) {
    fun usedDays(now: Instant, zone: ZoneId): Int = BedDays.count(admittedAt, dischargedAt ?: now, zone)

    fun withMoreDays(n: Int): Stay {
        if (status != StayStatus.ADMITTED) throw DomainException("stay.discharged")
        if (n !in 1..60) throw ValidationException("days", "validation.range", mapOf("min" to 1, "max" to 60))
        return copy(billedDays = billedDays + n)
    }

    fun withDoctor(doctor: UUID?): Stay = copy(doctorId = doctor)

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

interface FloorRepository {
    fun insert(floor: Floor)
    fun findById(id: UUID): Floor?
    fun findAll(): List<Floor>
    fun update(floor: Floor): Floor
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

    /** Every stay that has a doctor (for their inpatient pay). */
    fun withDoctor(): List<Stay>
}
