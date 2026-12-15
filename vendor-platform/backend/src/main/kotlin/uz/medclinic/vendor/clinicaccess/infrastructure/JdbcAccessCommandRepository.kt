package uz.medclinic.vendor.clinicaccess.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.vendor.clinicaccess.domain.AccessCommand
import uz.medclinic.vendor.clinicaccess.domain.AccessResult
import uz.medclinic.vendor.clinicaccess.domain.ClinicAccount
import uz.medclinic.vendorprotocol.CommandOutcome
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

@Repository
class JdbcAccessCommandRepository(private val jdbc: JdbcClient) {
    fun insert(c: AccessCommand) {
        jdbc.sql(
            """
            insert into clinic_access_command (id, clinic_id, account, key_id, payload, signature, issued_at, issued_by, expires_at)
            values (:id, :clinicId, :account, :keyId, :payload, :signature, :issuedAt, :issuedBy, :expiresAt)
            """,
        )
            .param("id", c.id).param("clinicId", c.clinicId).param("account", c.account.name).param("keyId", c.keyId)
            .param("payload", c.payload).param("signature", c.signature).param("issuedAt", c.issuedAt.toDb())
            .param("issuedBy", c.issuedBy).param("expiresAt", c.expiresAt.toDb())
            .update()
    }

    fun findById(id: UUID): AccessCommand? =
        jdbc.sql("select * from clinic_access_command where id = :id").param("id", id).query(::map).optional().orElse(null)

    /** Locks the clinic account's open command, so two vendor staff setting a password at once serialise. */
    fun findOpenForUpdate(clinicId: UUID, account: ClinicAccount): AccessCommand? =
        jdbc.sql(
            """
            select * from clinic_access_command
            where clinic_id = :clinicId and account = :account and superseded_at is null and completed_at is null and wiped_at is null
            for update
            """,
        ).param("clinicId", clinicId).param("account", account.name).query(::map).optional().orElse(null)

    /** Latest command per account of a clinic (whatever its state), for the console. */
    fun findLatest(clinicId: UUID): List<AccessCommand> =
        jdbc.sql(
            """
            select distinct on (account) * from clinic_access_command
            where clinic_id = :clinicId
            order by account, issued_at desc, id desc
            """,
        ).param("clinicId", clinicId).query(::map).list()

    /** Deliverable commands of the clinic without a result from this device. */
    fun findDeliverable(clinicId: UUID, deviceId: UUID, now: Instant): List<AccessCommand> =
        jdbc.sql(
            """
            select c.* from clinic_access_command c
            where c.clinic_id = :clinicId and c.superseded_at is null and c.completed_at is null and c.wiped_at is null
              and c.expires_at > :now
              and not exists (select 1 from clinic_access_result r where r.command_id = c.id and r.device_id = :deviceId)
            order by c.issued_at, c.id
            """,
        ).param("clinicId", clinicId).param("deviceId", deviceId).param("now", now.toDb()).query(::map).list()

    fun supersede(id: UUID, at: Instant) {
        jdbc.sql(
            """
            update clinic_access_command set superseded_at = :at, payload = null, signature = null, wiped_at = :at
            where id = :id and superseded_at is null and completed_at is null
            """,
        ).param("id", id).param("at", at.toDb()).update()
    }

    fun complete(id: UUID, at: Instant): Boolean =
        jdbc.sql(
            """
            update clinic_access_command set completed_at = :at, payload = null, signature = null, wiped_at = :at
            where id = :id and completed_at is null and superseded_at is null
            """,
        ).param("id", id).param("at", at.toDb()).update() > 0

    /** Wipes secrets of expired commands; returns how many were wiped. */
    fun wipeExpired(now: Instant): Int =
        jdbc.sql(
            """
            update clinic_access_command set payload = null, signature = null, wiped_at = :now
            where wiped_at is null and expires_at <= :now
            """,
        ).param("now", now.toDb()).update()

    /** A deleted clinic keeps no open commands. */
    fun supersedeAllOpen(clinicId: UUID, at: Instant): Int =
        jdbc.sql(
            """
            update clinic_access_command set superseded_at = :at, payload = null, signature = null, wiped_at = :at
            where clinic_id = :clinicId and superseded_at is null and completed_at is null and wiped_at is null
            """,
        ).param("clinicId", clinicId).param("at", at.toDb()).update()

    /** Returns false when this device already reported on the command (retried heartbeat). */
    fun insertResult(r: AccessResult): Boolean =
        jdbc.sql(
            """
            insert into clinic_access_result (command_id, device_id, branch_id, outcome, code, login, processed_at, received_at)
            values (:commandId, :deviceId, :branchId, :outcome, :code, :login, :processedAt, :receivedAt)
            on conflict (command_id, device_id) do nothing
            """,
        )
            .param("commandId", r.commandId).param("deviceId", r.deviceId).param("branchId", r.branchId)
            .param("outcome", r.outcome.name).param("code", r.code).param("login", r.login)
            .param("processedAt", r.processedAt.toDb()).param("receivedAt", r.receivedAt.toDb())
            .update() > 0

    fun findResults(commandIds: Collection<UUID>): List<AccessResult> {
        if (commandIds.isEmpty()) return emptyList()
        return jdbc.sql("select * from clinic_access_result where command_id in (:ids)").param("ids", commandIds).query { rs, _ ->
            AccessResult(
                rs.uuid("command_id"), rs.uuid("device_id"), rs.uuid("branch_id"), CommandOutcome.valueOf(rs.getString("outcome")),
                rs.getString("code"), rs.getString("login"), rs.instant("processed_at"), rs.instant("received_at"),
            )
        }.list()
    }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = AccessCommand(
        id = rs.uuid("id"),
        clinicId = rs.uuid("clinic_id"),
        account = ClinicAccount.valueOf(rs.getString("account")),
        keyId = rs.getString("key_id"),
        payload = rs.getBytes("payload"),
        signature = rs.getBytes("signature"),
        issuedAt = rs.instant("issued_at"),
        issuedBy = rs.uuid("issued_by"),
        expiresAt = rs.instant("expires_at"),
        supersededAt = rs.instantOrNull("superseded_at"),
        completedAt = rs.instantOrNull("completed_at"),
        wipedAt = rs.instantOrNull("wiped_at"),
    )
}
