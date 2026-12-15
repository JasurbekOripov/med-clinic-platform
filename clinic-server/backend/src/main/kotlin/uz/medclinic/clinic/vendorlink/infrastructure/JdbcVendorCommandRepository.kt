package uz.medclinic.clinic.vendorlink.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.vendorprotocol.CommandOutcome
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** A command from the Vendor Platform that this server processed, and whether the vendor has heard the outcome. */
data class ProcessedCommand(
    val id: UUID,
    val type: String,
    val issuedAt: Instant?,
    val outcome: CommandOutcome,
    val code: String?,
    val login: String?,
    val processedAt: Instant,
    val reportedAt: Instant? = null,
)

@Repository
class JdbcVendorCommandRepository(private val jdbc: JdbcClient) {
    fun find(id: UUID): ProcessedCommand? =
        jdbc.sql("select * from vendor_command where id = :id").param("id", id).query(::map).optional().orElse(null)

    /** Returns false when this command was already processed. */
    fun insert(c: ProcessedCommand): Boolean =
        jdbc.sql(
            """
            insert into vendor_command (id, type, issued_at, outcome, code, login, processed_at, reported_at)
            values (:id, :type, :issuedAt, :outcome, :code, :login, :processedAt, null)
            on conflict (id) do nothing
            """,
        )
            .param("id", c.id).param("type", c.type).param("issuedAt", c.issuedAt.toDbOrNull())
            .param("outcome", c.outcome.name).param("code", c.code).param("login", c.login)
            .param("processedAt", c.processedAt.toDb())
            .update() > 0

    /** Whether a command of [type] issued after [issuedAt] was already applied (an older one must not undo it). */
    fun newerApplied(type: String, issuedAt: Instant): Boolean =
        jdbc.sql("select exists (select 1 from vendor_command where type = :type and outcome = 'APPLIED' and issued_at > :at)")
            .param("type", type).param("at", issuedAt.toDb()).query(Boolean::class.java).single()

    /** Outcomes the vendor has not confirmed yet, oldest first. */
    fun unreported(limit: Int): List<ProcessedCommand> =
        jdbc.sql("select * from vendor_command where reported_at is null order by processed_at, id limit :limit")
            .param("limit", limit).query(::map).list()

    fun markReported(ids: Collection<UUID>, at: Instant) {
        if (ids.isEmpty()) return
        jdbc.sql("update vendor_command set reported_at = :at where id in (:ids) and reported_at is null")
            .param("at", at.toDb()).param("ids", ids).update()
    }

    /** The vendor sent the command again, so it never received the outcome: report it once more. */
    fun markUnreported(id: UUID) {
        jdbc.sql("update vendor_command set reported_at = null where id = :id").param("id", id).update()
    }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = ProcessedCommand(
        id = rs.uuid("id"),
        type = rs.getString("type"),
        issuedAt = rs.instantOrNull("issued_at"),
        outcome = CommandOutcome.valueOf(rs.getString("outcome")),
        code = rs.getString("code"),
        login = rs.getString("login"),
        processedAt = rs.instant("processed_at"),
        reportedAt = rs.instantOrNull("reported_at"),
    )
}
