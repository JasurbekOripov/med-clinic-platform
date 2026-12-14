package uz.medclinic.clinic.reports.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.reports.domain.AdjustmentKind
import uz.medclinic.clinic.reports.domain.PayrollRepository
import uz.medclinic.clinic.reports.domain.SalaryAdjustment
import uz.medclinic.clinic.reports.domain.StaffSalary
import uz.medclinic.clinic.reports.domain.firstDay
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import java.sql.ResultSet
import java.time.Instant
import java.time.YearMonth
import java.util.UUID

@Repository
class JdbcPayrollRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : PayrollRepository {
    override fun salaries(): List<StaffSalary> =
        jdbc.sql("select * from staff_salary").query { rs, _ ->
            StaffSalary(rs.uuid("staff_id"), rs.getLong("monthly"), rs.instant("updated_at"), rs.getInt("version"))
        }.list()

    override fun saveSalary(salary: StaffSalary) {
        val identity = clinic.current()
        jdbc.sql(
            """
            insert into staff_salary (staff_id, clinic_id, branch_id, monthly, updated_at, version)
            values (:staffId, :clinicId, :branchId, :monthly, :at, 0)
            on conflict (staff_id) do update set monthly = excluded.monthly, updated_at = excluded.updated_at, version = staff_salary.version + 1
            """,
        ).param("staffId", salary.staffId).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("monthly", salary.monthly).param("at", salary.updatedAt.toDb()).update()
    }

    override fun adjustments(month: YearMonth): List<SalaryAdjustment> =
        jdbc.sql("select * from salary_adjustment where month = :m and deleted_at is null order by created_at, id")
            .param("m", month.firstDay()).query(::map).list()

    override fun findAdjustment(id: UUID): SalaryAdjustment? =
        jdbc.sql("select * from salary_adjustment where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun insertAdjustment(adjustment: SalaryAdjustment) {
        val identity = clinic.current()
        jdbc.sql(
            """
            insert into salary_adjustment (id, clinic_id, branch_id, staff_id, month, kind, amount, note, created_by, created_by_name, created_at)
            values (:id, :clinicId, :branchId, :staffId, :month, :kind, :amount, :note, :by, :byName, :at)
            """,
        ).param("id", adjustment.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("staffId", adjustment.staffId).param("month", adjustment.month.firstDay()).param("kind", adjustment.kind.name)
            .param("amount", adjustment.amount).param("note", adjustment.note).param("by", adjustment.createdBy)
            .param("byName", adjustment.createdByName).param("at", adjustment.createdAt.toDb()).update()
    }

    override fun deleteAdjustment(id: UUID, at: Instant): Boolean =
        jdbc.sql("update salary_adjustment set deleted_at = :at where id = :id and deleted_at is null")
            .param("id", id).param("at", at.toDb()).update() == 1

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = SalaryAdjustment(
        rs.uuid("id"), rs.uuid("staff_id"), YearMonth.from(rs.getObject("month", java.time.LocalDate::class.java)),
        AdjustmentKind.valueOf(rs.getString("kind")), rs.getLong("amount"), rs.getString("note"), rs.uuid("created_by"),
        rs.getString("created_by_name"), rs.instant("created_at"),
    )
}
