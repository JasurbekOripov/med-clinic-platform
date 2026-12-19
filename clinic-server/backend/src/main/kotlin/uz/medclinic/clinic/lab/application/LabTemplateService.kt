package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.CatalogQueries
import uz.medclinic.clinic.catalog.api.LabPriceList
import uz.medclinic.clinic.catalog.api.LabServiceInfo
import uz.medclinic.clinic.lab.domain.FormColumn
import uz.medclinic.clinic.lab.domain.FormRow
import uz.medclinic.clinic.lab.domain.FormVersion
import uz.medclinic.clinic.lab.domain.LabSectionRepository
import uz.medclinic.clinic.lab.domain.LabTemplate
import uz.medclinic.clinic.lab.domain.LabTemplateRepository
import uz.medclinic.clinic.lab.domain.LabTubeTypeRepository
import uz.medclinic.clinic.lab.domain.PriceMode
import uz.medclinic.clinic.lab.domain.PricePlan
import uz.medclinic.clinic.lab.domain.ServiceLink
import uz.medclinic.clinic.lab.domain.ValidForm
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
    private val sectionService: LabSectionService,
    private val tubes: LabTubeTypeRepository,
    private val catalog: CatalogQueries,
    private val prices: LabPriceList,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<LabTemplate> = templates.findAll()

    @Transactional(readOnly = true)
    fun get(id: UUID): LabTemplate = templates.findById(id) ?: throw NotFoundException(ENTITY, id)

    /** Name, price and on-sale flag of the services of [list], by service id. */
    @Transactional(readOnly = true)
    fun servicesOf(list: List<LabTemplate>): Map<UUID, LabServiceInfo> =
        prices.find(list.flatMapTo(mutableSetOf()) { it.serviceIds }).associateBy { it.id }

    /**
     * A form filed under a section with no service linked by hand becomes its own test at once (owner's decision,
     * 2026-12-15: "the lab creates a form and Reception sees it in its category, nobody links a service"): one service
     * for the whole form in the section's category, price 0 and off sale until the Admin (Narxlar) or the lab (form
     * editor) sets its price. A service of the same name already in that category is linked as it is.
     * A form saved switched off waits: it becomes a test when it is switched on unpriced, or when it is priced (a
     * loader that prices per row then gets only its row tests, no stray whole-form service).
     */
    @Transactional
    fun create(
        name: String?, sectionId: UUID?, tubeTypeId: UUID?, services: List<ServiceLink>, rows: List<FormRow>, columns: List<FormColumn>, active: Boolean,
    ): LabTemplate {
        val form = LabTemplate.validated(name, rows, columns)
        checkSection(sectionId, null)
        checkTube(tubeTypeId, null)
        val ownTest = isOwnTest(sectionId, services, active)
        val links = if (ownTest) ownTestLinks(sectionId!!, form.name) else services.map { it.copy(priceRow = null) }
        checkServices(links, form.rows, null)
        val now = clock.instant()
        val template = LabTemplate(
            Ids.newId(), form.name, sectionId, tubeTypeId, links, form.rows, form.columns, if (ownTest) PriceMode.FORM else null, 1, Ids.newId(),
            active, now, now, null, 0,
        )
        templates.insert(template)
        audit.record(AuditEvent("lab_template.created", ENTITY, template.id, after = snapshot(template)))
        return template
    }

    /**
     * A change of the rows or columns becomes a new version; results already entered keep theirs. A form the lab
     * prices itself keeps its services in step (names, category, on sale); the services sent are then ignored.
     */
    @Transactional
    fun update(
        id: UUID, version: Int, name: String?, sectionId: UUID?, tubeTypeId: UUID?, services: List<ServiceLink>, rows: List<FormRow>,
        columns: List<FormColumn>, active: Boolean,
    ): LabTemplate {
        val current = load(id, version)
        val form = LabTemplate.validated(name, rows, columns)
        checkSection(sectionId, current)
        checkTube(tubeTypeId, current)
        // A form saved switched off, with no service and no price, becomes its own test when it is switched on.
        val ownTest = current.priceMode == null && isOwnTest(sectionId, services, active)
        val links = when (val mode = current.priceMode) {
            null -> if (ownTest) ownTestLinks(sectionId!!, form.name) else services.map { it.copy(priceRow = null) }
            else -> resync(mode, form, current.services, sectionId, active)
        }
        checkServices(links, form.rows, current)
        val changedForm = form.rows != current.rows || form.columns != current.columns
        val updated = templates.update(
            current.copy(
                name = form.name, sectionId = sectionId, tubeTypeId = tubeTypeId, services = links, rows = form.rows, columns = form.columns,
                priceMode = if (ownTest) PriceMode.FORM else current.priceMode, active = active, updatedAt = clock.instant(),
            ),
            changedForm, CurrentActor.get().actorId,
        )
        audit.record(AuditEvent("lab_template.updated", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    /**
     * The lab prices the form (LAB_PRICES_MANAGE), choosing per form (owner's decision, 2026-12-19, after showing the
     * clinic's paper price list, where Albumin and Glyukoza have their own prices but a blood count has one): FORM — one
     * service for the whole form; ROWS — a service per priced row or heading. The services are made in the section's
     * category, or the existing ones renamed and repriced; a service the form no longer sells leaves the price list
     * (switching between the two ways included). Prices are audited by the price list.
     *
     * The lab runs its part itself (owner, 2026-12-17: "if the price is set from the laboratory it should also be
     * active"): the first real price of a form nobody had priced switches the form on, so its test is on sale at
     * once. A priced form the lab has switched off stays off when only its price changes.
     */
    @Transactional
    fun setPrices(id: UUID, version: Int, mode: PriceMode?, formPrice: Long?, rowPrices: Map<UUID, Long>): LabTemplate {
        if (mode == null) throw ValidationException("mode", "validation.not_null")
        val current = load(id, version)
        val group = categoryOf(current.sectionId)
        val form = ValidForm(current.name, current.rows, current.columns)
        val tests = PricePlan.of(mode, form, formPrice, rowPrices)
        val wasUnpriced = prices.find(current.serviceIds).none { it.price > 0 }
        val active = current.active || (wasUnpriced && tests.any { it.price > 0 })
        val links = tests.map { test ->
            val reuse = current.services.firstOrNull { it.priceRow == test.priceRow && (test.priceRow != null || it.rowIds == null) }
            // Price 0 is "not priced yet" (a new form's own test): it stays off sale.
            ServiceLink(prices.saveService(reuse?.serviceId, group, test.name, test.price, active && test.price > 0), test.rowIds, test.priceRow)
        }
        checkServices(links, current.rows, current)
        (current.serviceIds - links.mapTo(mutableSetOf()) { it.serviceId }).forEach(prices::retire)
        val updated = templates.update(
            current.copy(services = links, priceMode = mode, active = active, updatedAt = clock.instant()), false, CurrentActor.get().actorId,
        )
        audit.record(AuditEvent("lab_template.priced", ENTITY, id, before = snapshot(current), after = snapshot(updated)))
        return updated
    }

    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = load(id, version)
        val now = clock.instant()
        // The lab's own services go off sale with the form; hand-linked ones are the Admin's to manage.
        if (current.priceMode != null) current.serviceIds.forEach(prices::deactivate)
        templates.update(current.copy(deletedAt = now, updatedAt = now), false, CurrentActor.get().actorId)
        audit.record(AuditEvent("lab_template.deleted", ENTITY, id, before = snapshot(current)))
    }

    /** Which form a paid service is filled in with, and which of its rows (null: the service has no active lab form). */
    @Transactional(readOnly = true)
    fun forService(serviceId: UUID): Pair<LabTemplate, ServiceLink>? =
        templates.findAll().firstNotNullOfOrNull { t -> t.linkOf(serviceId)?.takeIf { t.active }?.let { t to it } }

    @Transactional(readOnly = true)
    fun formOfVersion(versionId: UUID): FormVersion = templates.formOfVersion(versionId) ?: throw NotFoundException("lab_template_version", versionId)

    /** Renames, moves and switches on or off the services of a priced form after an edit; removed rows' services go off sale. */
    private fun resync(mode: PriceMode, form: ValidForm, links: List<ServiceLink>, sectionId: UUID?, active: Boolean): List<ServiceLink> {
        val group = categoryOf(sectionId)
        val plan = PricePlan.resync(mode, form, links)
        val price = prices.find(plan.kept.mapTo(mutableSetOf()) { it.link.serviceId }).associate { it.id to it.price }
        val kept = plan.kept.map { k ->
            val p = price[k.link.serviceId] ?: 0
            // A test nobody has priced yet stays off sale: an edit of the form must not sell it for nothing.
            k.link.copy(serviceId = prices.saveService(k.link.serviceId, group, k.name, p, active && p > 0))
        }
        plan.dropped.forEach(prices::deactivate)
        return kept
    }

    private fun isOwnTest(sectionId: UUID?, services: List<ServiceLink>, active: Boolean) = sectionId != null && services.isEmpty() && active

    private fun ownTestLinks(sectionId: UUID, name: String) = listOf(ServiceLink(prices.unpricedService(categoryOf(sectionId), name)))

    /** A priced form is sold from its section's category, so it needs a section. */
    private fun categoryOf(sectionId: UUID?): UUID {
        val section = sectionId?.let(sections::findById) ?: throw ValidationException("sectionId", "lab.section_required")
        return sectionService.categoryOf(section)
    }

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
        "name" to t.name, "sectionId" to t.sectionId, "tubeTypeId" to t.tubeTypeId, "versionNo" to t.versionNo, "active" to t.active,
        "priceMode" to t.priceMode, "columns" to t.columns.size,
        "services" to t.services.sortedBy { it.serviceId }.map { mapOf("serviceId" to it.serviceId.toString(), "rows" to it.rowIds?.size) },
        "rows" to t.rows.size,
    )

    private companion object {
        const val ENTITY = "lab_template"

        /** One shared form such as "Biokimyo" can hold every test the lab prices separately. */
        const val MAX_SERVICES = 200
    }
}
