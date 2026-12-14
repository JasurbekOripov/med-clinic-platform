package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.lab.domain.LabTemplateRepository
import uz.medclinic.clinic.lab.domain.LabTubeType
import uz.medclinic.clinic.lab.domain.LabTubeTypeRepository
import uz.medclinic.clinic.lab.domain.TubeColor
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.VersionConflictException
import java.time.Clock
import java.util.UUID

/** Tube types, managed by the lab (LAB_TEMPLATES_MANAGE). */
@Service
class LabTubeTypeService(
    private val tubes: LabTubeTypeRepository,
    private val templates: LabTemplateRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<LabTubeType> = tubes.findAll()

    @Transactional
    fun create(name: String?, color: TubeColor?, active: Boolean): LabTubeType {
        val now = clock.instant()
        val tube = LabTubeType(Ids.newId(), LabTubeType.cleanName(name), LabTubeType.color(color), active, now, now, null, 0)
        tubes.insert(tube)
        audit.record(AuditEvent("lab_tube_type.created", ENTITY, tube.id, after = snapshot(tube)))
        return tube
    }

    @Transactional
    fun update(id: UUID, version: Int, name: String?, color: TubeColor?, active: Boolean): LabTubeType {
        val current = load(id, version)
        val updated = tubes.update(
            current.copy(name = LabTubeType.cleanName(name), color = LabTubeType.color(color), active = active, updatedAt = clock.instant()),
        )
        audit.record(AuditEvent("lab_tube_type.updated", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    /** A tube still set on forms cannot go: the lab changes those forms first, so no test silently loses its tube. */
    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = load(id, version)
        val forms = templates.findAll().filter { it.tubeTypeId == id }
        if (forms.isNotEmpty()) {
            throw DomainException("lab.tube_in_use", DomainException.Kind.CONFLICT, mapOf("count" to forms.size, "form" to forms.first().name))
        }
        val now = clock.instant()
        tubes.update(current.copy(deletedAt = now, updatedAt = now))
        audit.record(AuditEvent("lab_tube_type.deleted", ENTITY, id, before = snapshot(current)))
    }

    private fun load(id: UUID, version: Int): LabTubeType {
        val t = tubes.findById(id) ?: throw NotFoundException(ENTITY, id)
        if (t.version != version) throw VersionConflictException(ENTITY, id)
        return t
    }

    private fun snapshot(t: LabTubeType) = mapOf("name" to t.name, "color" to t.color, "active" to t.active)

    private companion object {
        const val ENTITY = "lab_tube_type"
    }
}
