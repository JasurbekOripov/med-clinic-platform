package uz.medclinic.clinic.catalog.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.LabPriceList
import uz.medclinic.clinic.catalog.api.LabServiceInfo
import uz.medclinic.clinic.catalog.domain.ServiceDetails
import uz.medclinic.clinic.catalog.domain.ServiceGroup
import uz.medclinic.clinic.catalog.domain.ServiceGroupRepository
import uz.medclinic.clinic.catalog.domain.ServiceItem
import uz.medclinic.clinic.catalog.domain.ServiceItemRepository
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.NotFoundException
import java.time.Clock
import java.util.UUID

/** The lab's categories and test prices (see [LabPriceList]); the audit events are the same as for the Admin's edits. */
@Service
class CatalogLabPrices(
    private val groups: ServiceGroupRepository,
    private val services: ServiceItemRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : LabPriceList {
    @Transactional
    override fun category(groupId: UUID?, name: String): UUID {
        val clean = ServiceGroup.validName(name)
        groupId?.let(groups::findById)?.let { group ->
            if (group.name != clean) {
                val renamed = groups.update(group.renamed(clean, group.sortOrder, clock.instant()))
                audit.record(AuditEvent("service_group.updated", GROUP, group.id, before = snapshot(group), after = snapshot(renamed)))
            }
            return group.id
        }
        groups.findAll().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.let { return it.id }
        val now = clock.instant()
        val group = ServiceGroup(Ids.newId(), clean, 0, now, now, null, 0)
        groups.insert(group)
        audit.record(AuditEvent("service_group.created", GROUP, group.id, after = snapshot(group)))
        return group.id
    }

    @Transactional
    override fun saveService(serviceId: UUID?, groupId: UUID, name: String, price: Long, active: Boolean): UUID {
        if (groups.findById(groupId) == null) throw NotFoundException(GROUP, groupId)
        val current = serviceId?.let(services::findById)
            ?: services.findAll().firstOrNull { it.details.groupId == groupId && it.details.name.equals(name.trim(), ignoreCase = true) }
        if (current == null) {
            val details = ServiceDetails.of(groupId, null, name, price, false, emptyMap(), active)
            val now = clock.instant()
            val item = ServiceItem(Ids.newId(), details, now, now, null, 0)
            services.insert(item)
            audit.record(AuditEvent("service.created", SERVICE, item.id, after = snapshot(item)))
            return item.id
        }
        // Lab tests are never priced per doctor; the code the Admin may have given is kept.
        val details = ServiceDetails.of(groupId, current.details.code, name, price, false, emptyMap(), active)
        change(current, details)
        return current.id
    }

    @Transactional
    override fun unpricedService(groupId: UUID, name: String): UUID {
        if (groups.findById(groupId) == null) throw NotFoundException(GROUP, groupId)
        services.findAll().firstOrNull { it.details.groupId == groupId && it.details.name.equals(name.trim(), ignoreCase = true) }
            ?.let { return it.id }
        return saveService(null, groupId, name, 0, false)
    }

    @Transactional
    override fun deactivate(serviceId: UUID) {
        val current = services.findById(serviceId)?.takeIf { it.details.active } ?: return
        change(current, current.details.copy(active = false))
    }

    @Transactional
    override fun retire(serviceId: UUID) {
        val current = services.findById(serviceId) ?: return
        if (current.details.price != 0L) return deactivate(serviceId)
        services.update(current.deleted(clock.instant()))
        audit.record(AuditEvent("service.deleted", SERVICE, current.id, before = snapshot(current)))
    }

    @Transactional(readOnly = true)
    override fun find(ids: Set<UUID>): List<LabServiceInfo> =
        if (ids.isEmpty()) emptyList()
        else services.findAll().filter { it.id in ids }.map { LabServiceInfo(it.id, it.details.groupId, it.details.name, it.details.price, it.details.active) }

    private fun change(current: ServiceItem, details: ServiceDetails) {
        if (details == current.details) return
        val updated = services.update(current.withDetails(details, clock.instant()))
        audit.record(AuditEvent("service.updated", SERVICE, current.id, before = snapshot(current), after = snapshot(updated)))
    }

    private fun snapshot(g: ServiceGroup) = mapOf("name" to g.name, "sortOrder" to g.sortOrder)

    private fun snapshot(s: ServiceItem) = mapOf(
        "groupId" to s.details.groupId, "code" to s.details.code, "name" to s.details.name, "price" to s.details.price,
        "perDoctor" to s.details.perDoctor, "active" to s.details.active, "by" to "lab",
    )

    private companion object {
        const val GROUP = "service_group"
        const val SERVICE = "service"
    }
}
