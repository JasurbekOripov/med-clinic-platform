package uz.medclinic.clinic.catalog.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.WardPriceList
import uz.medclinic.clinic.catalog.domain.GroupArea
import uz.medclinic.clinic.catalog.domain.Placement
import uz.medclinic.clinic.catalog.domain.ServiceDetails
import uz.medclinic.clinic.catalog.domain.ServiceGroup
import uz.medclinic.clinic.catalog.domain.ServiceGroupRepository
import uz.medclinic.clinic.catalog.domain.ServiceItem
import uz.medclinic.clinic.catalog.domain.ServiceItemRepository
import uz.medclinic.common.Ids
import java.time.Clock
import java.util.UUID

/** The wards' bed-day services in the hidden group (see [WardPriceList]); audited like the Admin's price edits. */
@Service
class CatalogWardPrices(
    private val groups: ServiceGroupRepository,
    private val services: ServiceItemRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) : WardPriceList {
    @Transactional
    override fun saveBedDay(serviceId: UUID?, shared: Boolean, wardName: String, price: Long): UUID {
        val group = hiddenGroup()
        val all = services.findAll()
        val current = serviceId?.takeUnless { shared }?.let { id -> all.firstOrNull { it.id == id } }
        // The ward's name is its service's name; a leftover service of that name in the hidden group is taken over.
        val target = current ?: all.firstOrNull { it.details.groupId == group && it.details.name.equals(wardName, ignoreCase = true) }
        val details = ServiceDetails.of(group, target?.details?.code, wardName, price, false, emptyMap(), true)
        if (target == null) {
            val now = clock.instant()
            val item = ServiceItem(Ids.newId(), details, now, now, null, 0)
            services.insert(item)
            audit.record(AuditEvent("service.created", SERVICE, item.id, after = snapshot(item)))
            return item.id
        }
        // A service of the same name the ward moves away from, left in the hidden group, would clash: it is freed first.
        all.filter { it.id != target.id && it.details.groupId == group && it.details.name.equals(wardName, ignoreCase = true) }
            .forEach { other -> change(other, other.details.copy(name = "${other.details.name} (${other.id.toString().take(8)})", active = false)) }
        change(target, details)
        return target.id
    }

    @Transactional(readOnly = true)
    override fun prices(serviceIds: Set<UUID>): Map<UUID, Long> =
        if (serviceIds.isEmpty()) emptyMap() else services.findAll().filter { it.id in serviceIds }.associate { it.id to it.details.price }

    /** One hidden group per branch, made on the first ward priced this way. */
    private fun hiddenGroup(): UUID {
        groups.findAll().firstOrNull { it.placement.area == GroupArea.INPATIENT }?.let { return it.id }
        val now = clock.instant()
        val group = ServiceGroup(Ids.newId(), GROUP_NAME, 0, now, now, null, 0, Placement.INPATIENT)
        groups.insert(group)
        audit.record(AuditEvent("service_group.created", GROUP, group.id, after = mapOf("name" to group.name, "area" to GroupArea.INPATIENT)))
        return group.id
    }

    private fun change(current: ServiceItem, details: ServiceDetails) {
        if (details == current.details) return
        val updated = services.update(current.withDetails(details, clock.instant()))
        audit.record(AuditEvent("service.updated", SERVICE, current.id, before = snapshot(current), after = snapshot(updated)))
    }

    private fun snapshot(s: ServiceItem) = mapOf(
        "groupId" to s.details.groupId, "name" to s.details.name, "price" to s.details.price, "active" to s.details.active, "by" to "ward",
    )

    private companion object {
        const val GROUP = "service_group"
        const val SERVICE = "service"

        /** Never shown in the price list; a name an Admin's own group is unlikely to have (names are unique). */
        const val GROUP_NAME = "Statsionar · oʻrin-kun"
    }
}
