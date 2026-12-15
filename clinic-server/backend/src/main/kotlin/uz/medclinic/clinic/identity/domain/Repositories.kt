package uz.medclinic.clinic.identity.domain

import uz.medclinic.clinic.shared.Permission
import uz.medclinic.platform.domain.Page
import uz.medclinic.platform.domain.PageQuery
import java.time.Instant
import java.util.UUID

data class StaffFilter(val query: String? = null, val roleId: UUID? = null, val includeInactive: Boolean = false)

interface RoleRepository {
    fun insert(role: Role)
    fun findById(id: UUID): Role?
    fun findByTemplate(template: RoleTemplate): Role?
    fun findAll(): List<Role>
    fun update(role: Role): Role
    fun countStaff(roleId: UUID): Long
}

interface StaffRepository {
    fun insert(staff: StaffMember)
    fun findById(id: UUID): StaffMember?
    fun findByLogin(login: String): StaffMember?
    fun search(filter: StaffFilter, page: PageQuery): Page<StaffMember>
    fun update(staff: StaffMember): StaffMember
    fun recordLogin(id: UUID, at: Instant)

    /** Active staff that count against the license user limit (the vendor's support account does not). */
    fun countActiveLicensed(): Long
    fun countActiveWithTemplate(template: RoleTemplate): Long

    /** The longest-standing active account of [template]: for ADMIN, the clinic's owner. */
    fun oldestActiveWithTemplate(template: RoleTemplate): StaffMember?
    fun idsWithRole(roleId: UUID): List<UUID>
    fun activeWith(permission: Permission): List<Pair<UUID, String>>

    /** Whether this active person holds [permission] now (Admin: everything; the vendor's support account: never here). */
    fun holds(staffId: UUID, permission: Permission): Boolean
    fun activeAll(): List<Pair<UUID, String>>
    fun employment(from: java.time.Instant, to: java.time.Instant): List<uz.medclinic.clinic.identity.api.EmploymentPeriod>

    /** Serialises concurrent changes to Admin accounts (last-Admin rule) inside the current transaction. */
    fun lockAdmins()

    fun signature(id: UUID): Pair<ByteArray, String>?
    fun setSignature(id: UUID, bytes: ByteArray?, contentType: String?, at: Instant)
}
