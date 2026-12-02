package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.lab.domain.LabSection
import uz.medclinic.clinic.lab.domain.LabSectionRepository
import uz.medclinic.clinic.lab.domain.LabTemplateRepository
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.VersionConflictException
import java.time.Clock
import java.util.UUID

/** Lab sections, managed by the lab (LAB_TEMPLATES_MANAGE). */
@Service
class LabSectionService(
    private val sections: LabSectionRepository,
    private val templates: LabTemplateRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<LabSection> = sections.findAll()

    @Transactional
    fun create(name: String?, active: Boolean): LabSection {
        val now = clock.instant()
        val section = LabSection(Ids.newId(), LabSection.cleanName(name), active, now, now, null, 0)
        sections.insert(section)
        audit.record(AuditEvent("lab_section.created", ENTITY, section.id, after = snapshot(section)))
        return section
    }

    @Transactional
    fun update(id: UUID, version: Int, name: String?, active: Boolean): LabSection {
        val current = load(id, version)
        val updated = sections.update(current.copy(name = LabSection.cleanName(name), active = active, updatedAt = clock.instant()))
        audit.record(AuditEvent("lab_section.updated", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    /** A section still holding forms cannot go: the lab moves the forms first, so no form silently loses its section. */
    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = load(id, version)
        val forms = templates.findAll().filter { it.sectionId == id }
        if (forms.isNotEmpty()) {
            throw DomainException("lab.section_in_use", DomainException.Kind.CONFLICT, mapOf("count" to forms.size, "form" to forms.first().name))
        }
        val now = clock.instant()
        sections.update(current.copy(deletedAt = now, updatedAt = now))
        audit.record(AuditEvent("lab_section.deleted", ENTITY, id, before = snapshot(current)))
    }

    private fun load(id: UUID, version: Int): LabSection {
        val s = sections.findById(id) ?: throw NotFoundException(ENTITY, id)
        if (s.version != version) throw VersionConflictException(ENTITY, id)
        return s
    }

    private fun snapshot(s: LabSection) = mapOf("name" to s.name, "active" to s.active)

    private companion object {
        const val ENTITY = "lab_section"
    }
}
