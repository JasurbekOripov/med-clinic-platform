package uz.medclinic.clinic.patients.api

import java.time.LocalDate
import java.util.UUID

/** What other modules (visits, queue, lab, …) need to know about a patient. */
data class PatientSummary(
    val id: UUID,
    val cardNo: Long,
    val fullName: String,
    val gender: String,
    val birthDate: LocalDate,
    val phone: String,
    /** Separately for short forms such as a tube label ("KARIMOVA D."). */
    val lastName: String,
    val firstName: String,
    /** When the card was opened (registration). */
    val registeredAt: java.time.Instant,
)

interface PatientQueries {
    fun find(id: UUID): PatientSummary?

    /** New patient cards registered in the period ([from] inclusive, [to] exclusive). */
    fun countRegistered(from: java.time.Instant, to: java.time.Instant): Int

    /** Bulk lookup for lists (unknown or deleted ids are simply missing from the result). */
    fun findAll(ids: Collection<UUID>): Map<UUID, PatientSummary>

    /**
     * Patients the search box finds for [text] (name in any script, phone or card number, as on the patients page),
     * best matches first, at most [limit].
     */
    fun matching(text: String, limit: Int): List<UUID>
}
