package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.CatalogQueries
import uz.medclinic.clinic.lab.domain.FormRow
import uz.medclinic.clinic.lab.domain.LabSectionRepository
import uz.medclinic.clinic.lab.domain.LabTemplate
import uz.medclinic.clinic.lab.domain.LabTemplateRepository
import uz.medclinic.clinic.lab.domain.LabTubeTypeRepository
import uz.medclinic.clinic.lab.domain.ServiceLink
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.util.UUID

@Service
class LabTemplateService(
    private val templates: LabTemplateRepository,
    private val sections: LabSectionRepository,
    private val tubes: LabTubeTypeRepository,
    private val catalog: CatalogQueries,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<LabTemplate> = templates.findAll()

    @Transactional(readOnly = true)
    fun get(id: UUID): LabTemplate = templates.findById(id) ?: throw NotFoundException(ENTITY, id)

    @Transactional
    fun create(name: String?, sectionId: UUID?, tubeTypeId: UUID?, services: List<ServiceLink>, rows: List<FormRow>, active: Boolean): LabTemplate {
        val (cleanName, cleanRows) = LabTemplate.validated(name, rows)
        checkSection(sectionId, null)
        checkTube(tubeTypeId, null)
        checkServices(services, cleanRows, null)
        val now = clock.instant()
        val template = LabTemplate(Ids.newId(), cleanName, sectionId, tubeTypeId, services, cleanRows, 1, Ids.newId(), active, now, now, null, 0)
        templates.insert(template)
        audit.record(AuditEvent("lab_template.created", ENTITY, template.id, after = snapshot(template)))
        return template
    }

    /** A change of the rows becomes a new version; results already entered keep theirs. */
    @Transactional
    fun update(id: UUID, version: Int, name: String?, sectionId: UUID?, tubeTypeId: UUID?, services: List<ServiceLink>, rows: List<FormRow>, active: Boolean): LabTemplate {
        val current = load(id, version)
        val (cleanName, cleanRows) = LabTemplate.validated(name, rows)
        checkSection(sectionId, current)
        checkTube(tubeTypeId, current)
        checkServices(services, cleanRows, current)
        val changedRows = cleanRows != current.rows
        val updated = templates.update(
            current.copy(name = cleanName, sectionId = sectionId, tubeTypeId = tubeTypeId, services = services, rows = cleanRows, active = active, updatedAt = clock.instant()),
            changedRows, CurrentActor.get().actorId,
        )
        audit.record(AuditEvent("lab_template.updated", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = load(id, version)
        val now = clock.instant()
        templates.update(current.copy(deletedAt = now, updatedAt = now), false, CurrentActor.get().actorId)
        audit.record(AuditEvent("lab_template.deleted", ENTITY, id, before = snapshot(current)))
    }

    /** Which form a paid service is filled in with, and which of its rows (null: the service has no active lab form). */
    @Transactional(readOnly = true)
    fun forService(serviceId: UUID): Pair<LabTemplate, ServiceLink>? =
        templates.findAll().firstNotNullOfOrNull { t -> t.linkOf(serviceId)?.takeIf { t.active }?.let { t to it } }

    @Transactional(readOnly = true)
    fun rowsOfVersion(versionId: UUID): List<FormRow> = templates.rowsOfVersion(versionId) ?: throw NotFoundException("lab_template_version", versionId)

    /** A new choice must be a live, active section; keeping an existing (since deactivated) one is fine. */
    private fun checkSection(sectionId: UUID?, current: LabTemplate?) {
        if (sectionId == null || sectionId == current?.sectionId) return
        val section = sections.findById(sectionId)
        if (section == null || !section.active) throw ValidationException("sectionId", "lab.unknown_section")
    }

    /** Like the section: a new choice must be a live, active tube type. */
    private fun checkTube(tubeTypeId: UUID?, current: LabTemplate?) {
        if (tubeTypeId == null || tubeTypeId == current?.tubeTypeId) return
        val tube = tubes.findById(tubeTypeId)
        if (tube == null || !tube.active) throw ValidationException("tubeTypeId", "lab.unknown_tube")
    }

    private fun checkServices(services: List<ServiceLink>, rows: List<FormRow>, current: LabTemplate?) {
        if (services.size > MAX_SERVICES) throw ValidationException("services", "validation.size", mapOf("max" to MAX_SERVICES))
        LabTemplate.checkLinks(services, rows)
        val serviceIds = services.mapTo(mutableSetOf()) { it.serviceId }
        val added = serviceIds - current?.serviceIds.orEmpty()
        if ((added - catalog.existingServices(added)).isNotEmpty()) throw ValidationException("services", "catalog.unknown_service")
        val taken = templates.findAll().firstOrNull { it.id != current?.id && it.serviceIds.any(serviceIds::contains) }
        if (taken != null) throw DomainException("lab.service_has_form", DomainException.Kind.CONFLICT, mapOf("form" to taken.name))
    }

    private fun load(id: UUID, version: Int): LabTemplate {
        val t = get(id)
        if (t.version != version) throw VersionConflictException(ENTITY, id)
        return t
    }

    private fun snapshot(t: LabTemplate) = mapOf(
        "name" to t.name, "sectionId" to t.sectionId, "tubeTypeId" to t.tubeTypeId, "versionNo" to t.versionNo, "active" to t.active, "services" to t.services.sortedBy { it.serviceId }.map { mapOf("serviceId" to it.serviceId.toString(), "rows" to it.rowIds?.size) }, "rows" to t.rows.size,
    )

    private companion object {
        const val ENTITY = "lab_template"

        /** One shared form such as "Biokimyo" can hold every test the lab prices separately. */
        const val MAX_SERVICES = 200
    }
}
