package uz.medclinic.clinic.reports.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.reports.domain.DoctorPayRule
import uz.medclinic.clinic.reports.domain.DoctorPayRuleRepository
import uz.medclinic.clinic.reports.domain.InpatientPayRuleRepository
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import java.util.UUID

/** Pay rules of one kind, one row per staff member; [table] is a constant, never user input. */
class JdbcPayRules(private val jdbc: JdbcClient, private val clinic: ClinicContext, private val table: String) : DoctorPayRuleRepository, InpatientPayRuleRepository {
    override fun findAll(): List<DoctorPayRule> =
        jdbc.sql("select * from $table").query { rs, _ ->
            DoctorPayRule(rs.uuid("staff_id"), PayKind.valueOf(rs.getString("kind")), rs.getLong("value"), rs.instant("updated_at"), rs.getInt("version"))
        }.list()

    override fun save(rule: DoctorPayRule) {
        val identity = clinic.current()
        jdbc.sql(
            """
            insert into $table (staff_id, clinic_id, branch_id, kind, value, updated_at, version)
            values (:staffId, :clinicId, :branchId, :kind, :value, :updatedAt, 0)
            on conflict (staff_id) do update set kind = excluded.kind, value = excluded.value, updated_at = excluded.updated_at,
                                                 version = $table.version + 1
            """,
        ).param("staffId", rule.staffId).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("kind", rule.kind.name).param("value", rule.value).param("updatedAt", rule.updatedAt.toDb()).update()
    }

    override fun delete(staffId: UUID) {
        jdbc.sql("delete from $table where staff_id = :id").param("id", staffId).update()
    }
}

@Repository
class JdbcDoctorPayRuleRepository(jdbc: JdbcClient, clinic: ClinicContext) : DoctorPayRuleRepository by JdbcPayRules(jdbc, clinic, "doctor_pay_rule")

@Repository
class JdbcInpatientPayRuleRepository(jdbc: JdbcClient, clinic: ClinicContext) : InpatientPayRuleRepository by JdbcPayRules(jdbc, clinic, "inpatient_pay_rule")
