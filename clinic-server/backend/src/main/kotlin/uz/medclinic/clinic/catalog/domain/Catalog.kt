package uz.medclinic.clinic.catalog.domain

import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** Upper bound for any single price: catches a mistyped extra digit or two (1 billion UZS). */
const val MAX_PRICE: Long = 1_000_000_000

private class Errors {
    val list = mutableListOf<FieldViolation>()

    fun text(field: String, value: String?, max: Int, required: Boolean): String? {
        val clean = Text.clean(value)
        if (clean == null && required) list += FieldViolation(field, "validation.not_blank")
        if (clean != null && clean.length > max) list += FieldViolation(field, "validation.size", mapOf("max" to max))
        return clean
    }

    fun price(field: String, value: Long?) {
        when {
            value == null -> list += FieldViolation(field, "validation.not_null")
            value < 0 || value > MAX_PRICE -> list += FieldViolation(field, "validation.range", mapOf("min" to 0, "max" to MAX_PRICE))
        }
    }

    fun throwIfAny() {
        if (list.isNotEmpty()) throw ValidationException(list)
    }
}

/**
 * Which department of the price list a group is in (owner, 2026-12-17): the built-in laboratory and consultations, or
 * one the Admin added ([DEPARTMENT], with its id). A group with none is listed under "other services". [INPATIENT] is
 * the hidden group of the wards' bed-day services (owner, 2026-12-19: the Admin types a ward's price in its settings, no
 * service in Narxlar): the server keeps it; the price list and Reception never show it.
 */
enum class GroupArea { LAB, CONSULTATION, DEPARTMENT, INPATIENT }

/** Where a group sits: [departmentId] is set exactly when [area] is [GroupArea.DEPARTMENT]. */
data class Placement(val area: GroupArea?, val departmentId: UUID?) {
    init {
        require((area == GroupArea.DEPARTMENT) == (departmentId != null)) { "a department id goes with DEPARTMENT only" }
    }

    companion object {
        val NONE = Placement(null, null)
        val LAB = Placement(GroupArea.LAB, null)
        val INPATIENT = Placement(GroupArea.INPATIENT, null)

        /** A placement the Admin chose; the wards' hidden group is the server's alone. */
        fun of(area: GroupArea?, departmentId: UUID?): Placement {
            if (area == GroupArea.INPATIENT) throw ValidationException("area", "catalog.area_reserved")
            if (area == GroupArea.DEPARTMENT && departmentId == null) throw ValidationException("departmentId", "validation.not_null")
            return Placement(area, departmentId.takeIf { area == GroupArea.DEPARTMENT })
        }
    }
}

/** A department the Admin adds to the price list (Fizioterapiya, UZI, ...), shown under "Narxlar" in the menu. */
data class ServiceDepartment(
    val id: UUID,
    val name: String,
    val sortOrder: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    fun renamed(name: String, sortOrder: Int, now: Instant) = copy(name = name, sortOrder = sortOrder, updatedAt = now)

    fun deleted(now: Instant) = copy(deletedAt = now, updatedAt = now)
}

data class ServiceGroup(
    val id: UUID,
    val name: String,
    val sortOrder: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
    val placement: Placement = Placement.NONE,
) {
    fun renamed(name: String, sortOrder: Int, now: Instant) = copy(name = name, sortOrder = sortOrder, updatedAt = now)

    fun placed(placement: Placement, now: Instant) = copy(placement = placement, updatedAt = now)

    fun deleted(now: Instant) = copy(deletedAt = now, updatedAt = now)

    companion object {
        fun validName(raw: String?): String {
            val e = Errors()
            val name = e.text("name", raw, 100, required = true)
            e.throwIfAny()
            return name!!
        }
    }
}

/** Editable fields of a price list entry, validated. */
data class ServiceDetails(
    val groupId: UUID,
    val code: String?,
    val name: String,
    /** Price for everyone; 0 for a [perDoctor] service, which has no general price (owner, 2026-12-23). */
    val price: Long,
    val perDoctor: Boolean,
    /** Own prices of single doctors (staff id → UZS); only for [perDoctor] services, required for every ticked doctor. */
    val doctorPrices: Map<UUID, Long>,
    val active: Boolean,
    /**
     * Doctors the Admin ticked for this [perDoctor] service (owner, 2026-12-19): only they can be chosen at Reception.
     * An own price of a doctor not ticked is kept, so ticking them again brings it back.
     */
    val doctors: Set<UUID> = emptySet(),
) {
    /** Price for an order: the doctor's own price; [price] for other services (and for an old per-doctor entry without one). */
    fun priceFor(doctorId: UUID?): Long = doctorId?.let { doctorPrices[it] } ?: price

    companion object {
        private val CODE = Regex("[A-Za-z0-9.\\-]+")

        fun of(
            groupId: UUID?,
            code: String?,
            name: String?,
            price: Long?,
            perDoctor: Boolean,
            doctorPrices: Map<UUID, Long>,
            active: Boolean,
            doctors: Set<UUID> = emptySet(),
        ): ServiceDetails {
            val e = Errors()
            if (groupId == null) e.list += FieldViolation("groupId", "validation.not_null")
            val cleanCode = e.text("code", code, 20, required = false)
            if (cleanCode != null && !CODE.matches(cleanCode)) e.list += FieldViolation("code", "validation.service_code")
            val cleanName = e.text("name", name, 200, required = true)
            // Consultations have no general price: each ticked doctor has their own (owner, 2026-12-23).
            if (!perDoctor) e.price("price", price)
            if (perDoctor) doctors.filter { it !in doctorPrices }.forEach { e.list += FieldViolation("doctorPrices.$it", "catalog.doctor_price_required") }
            if (!perDoctor && doctorPrices.isNotEmpty()) e.list += FieldViolation("doctorPrices", "catalog.doctor_prices_not_per_doctor")
            if (!perDoctor && doctors.isNotEmpty()) e.list += FieldViolation("doctorIds", "catalog.doctors_not_per_doctor")
            doctorPrices.forEach { (staffId, p) -> e.price("doctorPrices.$staffId", p) }
            e.throwIfAny()
            return ServiceDetails(groupId!!, cleanCode, cleanName!!, if (perDoctor) 0 else price!!, perDoctor, doctorPrices, active, doctors)
        }
    }
}

data class ServiceItem(
    val id: UUID,
    val details: ServiceDetails,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    fun withDetails(details: ServiceDetails, now: Instant) = copy(details = details, updatedAt = now)

    fun deleted(now: Instant) = copy(deletedAt = now, updatedAt = now)
}

/** A named discount the Admin defines (e.g. "Pensioner 20%"); Reception picks one from a list for a visit. */
data class DiscountType(
    val id: UUID,
    val name: String,
    val percent: Int,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    fun changed(details: DiscountDetails, now: Instant) = copy(name = details.name, percent = details.percent, active = details.active, updatedAt = now)

    fun deleted(now: Instant) = copy(deletedAt = now, updatedAt = now)

    /** Discount in UZS for [amount], rounded half up to whole sum, never more than the amount. */
    fun discountOf(amount: Long): Long = DiscountMath.percentOf(amount, percent)
}

data class DiscountDetails(val name: String, val percent: Int, val active: Boolean) {
    companion object {
        fun of(name: String?, percent: Int?, active: Boolean): DiscountDetails {
            val e = Errors()
            val cleanName = e.text("name", name, 100, required = true)
            if (percent == null) e.list += FieldViolation("percent", "validation.not_null")
            else if (percent !in 1..100) e.list += FieldViolation("percent", "validation.range", mapOf("min" to 1, "max" to 100))
            e.throwIfAny()
            return DiscountDetails(cleanName!!, percent!!, active)
        }
    }
}

object DiscountMath {
    /** `amount × percent / 100`, rounded half up, exact integer arithmetic (no floating point for money). */
    fun percentOf(amount: Long, percent: Int): Long {
        require(amount >= 0 && percent in 0..100)
        return Math.addExact(Math.multiplyExact(amount, percent.toLong()), 50) / 100
    }
}

interface ServiceDepartmentRepository {
    fun insert(department: ServiceDepartment)
    fun findById(id: UUID): ServiceDepartment?
    fun findAll(): List<ServiceDepartment>
    fun update(department: ServiceDepartment): ServiceDepartment
    fun countGroups(departmentId: UUID): Long
}

interface ServiceGroupRepository {
    fun insert(group: ServiceGroup)
    fun findById(id: UUID): ServiceGroup?
    fun findAll(): List<ServiceGroup>
    fun update(group: ServiceGroup): ServiceGroup
    fun countServices(groupId: UUID): Long
}

interface ServiceItemRepository {
    fun insert(item: ServiceItem)
    fun findById(id: UUID): ServiceItem?
    fun findAll(): List<ServiceItem>
    fun update(item: ServiceItem): ServiceItem
}

interface DiscountTypeRepository {
    fun insert(discount: DiscountType)
    fun findById(id: UUID): DiscountType?
    fun findAll(): List<DiscountType>
    fun update(discount: DiscountType): DiscountType
}

class CatalogConflict(code: String) : DomainException(code, Kind.CONFLICT)
