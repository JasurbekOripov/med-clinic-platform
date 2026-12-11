package uz.medclinic.clinic.lab.domain

import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** Cap colours to tell tubes apart on screen; which colour means what is the lab's own convention. */
enum class TubeColor { RED, GOLD, YELLOW, LAVENDER, LIGHT_BLUE, GREEN, GRAY, PINK, BLACK, WHITE }

/** A kind of tube or container the lab collects into, named by the lab ("Zardob", "EDTA", "Siydik idishi"). */
data class LabTubeType(
    val id: UUID,
    val name: String,
    val color: TubeColor,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    companion object {
        fun cleanName(name: String?): String = LabSection.cleanName(name)

        fun color(value: TubeColor?): TubeColor = value ?: throw ValidationException("color", "validation.not_null")
    }
}

interface LabTubeTypeRepository {
    fun insert(tube: LabTubeType)
    fun update(tube: LabTubeType): LabTubeType
    fun findById(id: UUID): LabTubeType?
    fun findAll(): List<LabTubeType>
}

/** The open results of one visit that go into one tube: collected together, with one needle. */
data class TubeToCollect(val tube: LabTubeType?, val results: List<LabResult>) {
    val collected: Boolean get() = results.all { it.collectedAt != null }
}
