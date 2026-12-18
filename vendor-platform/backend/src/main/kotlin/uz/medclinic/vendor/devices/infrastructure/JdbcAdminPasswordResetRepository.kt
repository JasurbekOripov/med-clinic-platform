package uz.medclinic.vendor.devices.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.vendor.devices.domain.AdminPasswordReset
import uz.medclinic.vendor.devices.domain.AdminPasswordResetRepository
import uz.medclinic.vendorprotocol.AdminPasswordOutcome
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

@Repository
class JdbcAdminPasswordResetRepository(private val jdbc: JdbcClient) : AdminPasswordResetRepository {
    override fun insert(reset: AdminPasswordReset) {
        jdbc.sql(
            """
            insert into admin_password_reset (id, clinic_id, branch_id, login, password_hash, created_by, created_at)
            values (:id, :clinicId, :branchId, :login, :hash, :createdBy, :createdAt)
            """,
        )
            .param("id", reset.id).param("clinicId", reset.clinicId).param("branchId", reset.branchId)
            .param("login", reset.login).param("hash", reset.passwordHash)
            .param("createdBy", reset.createdBy).param("createdAt", reset.createdAt.toDb())
            .update()
    }

    override fun findById(id: UUID): AdminPasswordReset? =
        jdbc.sql("select * from admin_password_reset where id = :id").param("id", id).query(::map).optional().orElse(null)

    override fun findOpenByBranch(branchId: UUID): AdminPasswordReset? =
        jdbc.sql("select * from admin_password_reset where branch_id = :b and finished_at is null and cancelled_at is null")
            .param("b", branchId).query(::map).optional().orElse(null)

    override fun findByBranch(branchId: UUID, limit: Int): List<AdminPasswordReset> =
        jdbc.sql("select * from admin_password_reset where branch_id = :b order by created_at desc, id desc limit :limit")
            .param("b", branchId).param("limit", limit).query(::map).list()

    override fun cancel(id: UUID, at: Instant): Boolean =
        jdbc.sql(
            """
            update admin_password_reset set cancelled_at = :at, password_hash = null
            where id = :id and finished_at is null and cancelled_at is null
            """,
        ).param("id", id).param("at", at.toDb()).update() > 0

    override fun markDelivered(id: UUID, at: Instant) {
        jdbc.sql("update admin_password_reset set delivered_at = :at where id = :id and delivered_at is null")
            .param("id", id).param("at", at.toDb()).update()
    }

    override fun finish(id: UUID, outcome: AdminPasswordOutcome, at: Instant): Boolean =
        jdbc.sql(
            """
            update admin_password_reset set outcome = :outcome, finished_at = :at, password_hash = null,
                delivered_at = coalesce(delivered_at, :at)
            where id = :id and finished_at is null and cancelled_at is null
            """,
        ).param("id", id).param("outcome", outcome.name).param("at", at.toDb()).update() > 0

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = AdminPasswordReset(
        id = rs.uuid("id"),
        clinicId = rs.uuid("clinic_id"),
        branchId = rs.uuid("branch_id"),
        login = rs.getString("login"),
        passwordHash = rs.getString("password_hash"),
        createdBy = rs.uuid("created_by"),
        createdAt = rs.instant("created_at"),
        deliveredAt = rs.instantOrNull("delivered_at"),
        outcome = rs.getString("outcome")?.let(AdminPasswordOutcome::valueOf),
        finishedAt = rs.instantOrNull("finished_at"),
        cancelledAt = rs.instantOrNull("cancelled_at"),
    )
}
