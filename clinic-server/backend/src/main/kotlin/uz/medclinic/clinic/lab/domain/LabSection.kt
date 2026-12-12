package uz.medclinic.clinic.lab.domain

import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** A part of the lab that runs its own tests (IXLA, IFA, biochemistry...): named by the lab itself. */
data class LabSection(
    val id: UUID,
    val name: String,
    val active: Boolean,
    /** The price-list group Reception sees this section as (Bioximiya → its tests); made with the section. */
    val serviceGroupId: UUID? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        const val MAX_NAME = 60

        fun cleanName(name: String?): String {
            val clean = Text.clean(name) ?: throw ValidationException("name", "validation.not_blank")
            if (clean.length > MAX_NAME) throw ValidationException("name", "validation.size", mapOf("max" to MAX_NAME))
            return clean
        }
    }
}

interface LabSectionRepository {
    fun insert(section: LabSection)
    fun update(section: LabSection): LabSection
    fun findById(id: UUID): LabSection?
    fun findAll(): List<LabSection>
}
