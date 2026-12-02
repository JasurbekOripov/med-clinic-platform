package uz.medclinic.clinic.conclusions.domain

import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

const val MAX_BODY = 20_000

const val MAX_PRESCRIPTIONS = 30

/** One line of the naznacheniya: what the patient takes, how much, how often, for how long. Only the name is required. */
data class Prescription(
    val name: String,
    val dose: String? = null,
    val frequency: String? = null,
    val days: Int? = null,
    val note: String? = null,
)

data class ConclusionText(val title: String, val body: String, val prescriptions: List<Prescription> = emptyList()) {
    companion object {
        /** The text (diagnosis, findings) or at least one prescription is required; everything is cleaned and checked at once. */
        fun of(title: String?, body: String?, prescriptions: List<Prescription>? = null): ConclusionText {
            val errors = mutableListOf<FieldViolation>()
            val cleanTitle = Text.clean(title)
            if (cleanTitle == null) errors += FieldViolation("title", "validation.not_blank")
            else if (cleanTitle.length > 200) errors += FieldViolation("title", "validation.size", mapOf("max" to 200))
            val cleanBody = Text.cleanMultiline(body)
            if (cleanBody != null && cleanBody.length > MAX_BODY) errors += FieldViolation("body", "validation.size", mapOf("max" to MAX_BODY))
            val rx = prescriptions.orEmpty()
            if (rx.size > MAX_PRESCRIPTIONS) errors += FieldViolation("prescriptions", "validation.size", mapOf("max" to MAX_PRESCRIPTIONS))
            val cleanRx = rx.mapIndexed { i, p ->
                val at = "prescriptions[$i]"
                val name = Text.clean(p.name)
                if (name == null) errors += FieldViolation("$at.name", "validation.not_blank")
                fun short(value: String?, field: String, max: Int): String? =
                    Text.clean(value)?.also { if (it.length > max) errors += FieldViolation("$at.$field", "validation.size", mapOf("max" to max)) }
                if (name != null && name.length > 200) errors += FieldViolation("$at.name", "validation.size", mapOf("max" to 200))
                if (p.days != null && p.days !in 1..365) errors += FieldViolation("$at.days", "validation.range", mapOf("min" to 1, "max" to 365))
                Prescription(name ?: "", short(p.dose, "dose", 100), short(p.frequency, "frequency", 100), p.days, short(p.note, "note", 200))
            }
            if (cleanBody == null && rx.isEmpty()) errors += FieldViolation("body", "validation.not_blank")
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return ConclusionText(cleanTitle!!, cleanBody.orEmpty(), cleanRx)
        }
    }
}

data class ConclusionNote(val id: UUID, val authorId: UUID, val authorName: String, val text: String, val createdAt: Instant)

data class Conclusion(
    val id: UUID,
    val patientId: UUID,
    val visitId: UUID,
    val visitItemId: UUID,
    val authorId: UUID,
    val authorName: String,
    val text: ConclusionText,
    val notes: List<ConclusionNote>,
    val createdAt: Instant,
    val updatedAt: Instant,
    val version: Int,
) {
    /** A medical record is fixed once its day is over; until then the author may correct it. */
    fun editableBy(staffId: UUID, today: LocalDate, writtenOn: LocalDate): Boolean = staffId == authorId && writtenOn == today

    fun edited(by: UUID, text: ConclusionText, today: LocalDate, writtenOn: LocalDate, now: Instant): Conclusion {
        if (by != authorId) throw DomainException("conclusion.not_author", DomainException.Kind.FORBIDDEN)
        if (writtenOn != today) throw DomainException("conclusion.locked")
        return copy(text = text, updatedAt = now)
    }

    companion object {
        fun noteText(raw: String?): String {
            val clean = Text.cleanMultiline(raw) ?: throw ValidationException("text", "validation.not_blank")
            if (clean.length > 5_000) throw ValidationException("text", "validation.size", mapOf("max" to 5_000))
            return clean
        }
    }
}

data class ConclusionTemplate(
    val id: UUID,
    val ownerId: UUID,
    val name: String,
    val body: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        fun validated(name: String?, body: String?): Pair<String, String> {
            val errors = mutableListOf<FieldViolation>()
            val cleanName = Text.clean(name)
            if (cleanName == null) errors += FieldViolation("name", "validation.not_blank")
            else if (cleanName.length > 100) errors += FieldViolation("name", "validation.size", mapOf("max" to 100))
            val cleanBody = Text.cleanMultiline(body)
            if (cleanBody == null) errors += FieldViolation("body", "validation.not_blank")
            else if (cleanBody.length > MAX_BODY) errors += FieldViolation("body", "validation.size", mapOf("max" to MAX_BODY))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return cleanName!! to cleanBody!!
        }
    }
}

/** A medicine as the doctor last prescribed it, to fill a new line in one click. */
data class RecentPrescription(val name: String, val dose: String?, val frequency: String?, val days: Int?, val note: String?)

interface ConclusionRepository {
    /** The author's own previously prescribed medicines whose name contains [query], the most recent use of each. */
    fun recentPrescriptions(authorId: UUID, query: String, limit: Int): List<RecentPrescription>
    fun insert(conclusion: Conclusion)
    fun findById(id: UUID): Conclusion?
    fun findByPatient(patientId: UUID): List<Conclusion>
    fun update(conclusion: Conclusion): Conclusion
    fun addNote(conclusionId: UUID, note: ConclusionNote)
}

interface ConclusionTemplateRepository {
    fun insert(template: ConclusionTemplate)
    fun findById(id: UUID): ConclusionTemplate?
    fun findByOwner(ownerId: UUID): List<ConclusionTemplate>
    fun update(template: ConclusionTemplate): ConclusionTemplate
}
