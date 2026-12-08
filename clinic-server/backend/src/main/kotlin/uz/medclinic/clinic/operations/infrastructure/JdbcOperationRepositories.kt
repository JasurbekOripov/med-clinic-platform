package uz.medclinic.clinic.operations.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.operations.domain.Anesthesia
import uz.medclinic.clinic.operations.domain.OperatingRoom
import uz.medclinic.clinic.operations.domain.OperatingRoomRepository
import uz.medclinic.clinic.operations.domain.Operation
import uz.medclinic.clinic.operations.domain.OperationPlan
import uz.medclinic.clinic.operations.domain.OperationRepository
import uz.medclinic.clinic.operations.domain.OperationStatus
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.requireVersionMatched
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.platform.persistence.uuidOrNull
import uz.medclinic.platform.security.CurrentActor
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

@Repository
class JdbcOperatingRoomRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : OperatingRoomRepository {
    override fun insert(room: OperatingRoom) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into operating_room (id, clinic_id, branch_id, name, active, created_at, updated_at, version)
                values (:id, :clinicId, :branchId, :name, :active, :createdAt, :updatedAt, 0)
                """,
            ).param("id", room.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId).param("name", room.name)
                .param("active", room.active).param("createdAt", room.createdAt.toDb()).param("updatedAt", room.updatedAt.toDb()).update()
        }
    }

    override fun update(room: OperatingRoom): OperatingRoom {
        val rows = unique {
            jdbc.sql(
                """
                update operating_room set name = :name, active = :active, updated_at = :updatedAt, deleted_at = :deletedAt, version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", room.id).param("name", room.name).param("active", room.active).param("updatedAt", room.updatedAt.toDb())
                .param("deletedAt", room.deletedAt.toDbOrNull()).param("version", room.version).update()
        }
        requireVersionMatched(rows, "operating_room", room.id)
        return room.copy(version = room.version + 1)
    }

    override fun findById(id: UUID): OperatingRoom? =
        jdbc.sql("select * from operating_room where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun findAll(): List<OperatingRoom> =
        jdbc.sql("select * from operating_room where deleted_at is null order by lower(name), id").query(::map).list()

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("operation.room_exists", DomainException.Kind.CONFLICT)
        }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = OperatingRoom(
        rs.uuid("id"), rs.getString("name"), rs.getBoolean("active"), rs.instant("created_at"), rs.instant("updated_at"),
        rs.instantOrNull("deleted_at"), rs.getInt("version"),
    )
}

@Repository
class JdbcOperationRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : OperationRepository {
    override fun insert(operation: Operation) {
        val identity = clinic.current()
        val p = operation.plan
        jdbc.sql(
            """
            insert into operation (id, clinic_id, branch_id, patient_id, room_id, planned_at, duration_min, procedure_name, surgeon_id,
                                   surgeon_name, assistants, anesthesiologist_id, anesthesiologist_name, anesthesia, note, status,
                                   created_by, created_at, updated_at, version)
            values (:id, :clinicId, :branchId, :patientId, :roomId, :plannedAt, :duration, :procedure, :surgeonId,
                    :surgeonName, :assistants, :anesthesiologistId, :anesthesiologistName, :anesthesia, :note, :status,
                    :createdBy, :createdAt, :updatedAt, 0)
            """,
        ).param("id", operation.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("patientId", p.patientId).param("roomId", p.roomId).param("plannedAt", p.plannedAt.toDb()).param("duration", p.durationMin)
            .param("procedure", p.procedure).param("surgeonId", p.surgeonId).param("surgeonName", operation.surgeonName)
            .param("assistants", p.assistants).param("anesthesiologistId", p.anesthesiologistId)
            .param("anesthesiologistName", operation.anesthesiologistName).param("anesthesia", p.anesthesia.name).param("note", p.note)
            .param("status", operation.status.name).param("createdBy", CurrentActor.get().actorId)
            .param("createdAt", operation.createdAt.toDb()).param("updatedAt", operation.updatedAt.toDb()).update()
    }

    override fun update(operation: Operation): Operation {
        val p = operation.plan
        val rows = jdbc.sql(
            """
            update operation set room_id = :roomId, planned_at = :plannedAt, duration_min = :duration, procedure_name = :procedure,
                   surgeon_id = :surgeonId, surgeon_name = :surgeonName, assistants = :assistants, anesthesiologist_id = :anesthesiologistId,
                   anesthesiologist_name = :anesthesiologistName, anesthesia = :anesthesia, note = :note, status = :status,
                   started_at = :startedAt, ended_at = :endedAt, protocol = :protocol, done_at = :doneAt, done_by = :doneBy,
                   cancel_reason = :cancelReason, updated_at = :updatedAt, version = version + 1
            where id = :id and version = :version
            """,
        ).param("id", operation.id).param("roomId", p.roomId).param("plannedAt", p.plannedAt.toDb()).param("duration", p.durationMin)
            .param("procedure", p.procedure).param("surgeonId", p.surgeonId).param("surgeonName", operation.surgeonName)
            .param("assistants", p.assistants).param("anesthesiologistId", p.anesthesiologistId)
            .param("anesthesiologistName", operation.anesthesiologistName).param("anesthesia", p.anesthesia.name).param("note", p.note)
            .param("status", operation.status.name).param("startedAt", operation.startedAt.toDbOrNull()).param("endedAt", operation.endedAt.toDbOrNull())
            .param("protocol", operation.protocol).param("doneAt", operation.doneAt.toDbOrNull()).param("doneBy", operation.doneBy)
            .param("cancelReason", operation.cancelReason).param("updatedAt", operation.updatedAt.toDb()).param("version", operation.version).update()
        requireVersionMatched(rows, "operation", operation.id)
        return operation.copy(version = operation.version + 1)
    }

    override fun findById(id: UUID): Operation? =
        jdbc.sql("select * from operation where id = :id").param("id", id).query(::map).optional().orElse(null)

    override fun findPlannedBetween(from: Instant, to: Instant): List<Operation> =
        jdbc.sql("select * from operation where status = 'PLANNED' and planned_at < :t and planned_at >= :f order by planned_at")
            .param("f", from.toDb()).param("t", to.toDb()).query(::map).list()

    override fun findBetween(from: Instant, to: Instant): List<Operation> =
        jdbc.sql("select * from operation where planned_at >= :f and planned_at < :t order by planned_at, id")
            .param("f", from.toDb()).param("t", to.toDb()).query(::map).list()

    override fun findByPatient(patientId: UUID): List<Operation> =
        jdbc.sql("select * from operation where patient_id = :p order by planned_at desc, id").param("p", patientId).query(::map).list()

    override fun countPlannedInRoom(roomId: UUID, from: Instant): Int =
        jdbc.sql("select count(*) from operation where room_id = :r and status = 'PLANNED' and planned_at >= :f")
            .param("r", roomId).param("f", from.toDb()).query(Int::class.java).single()

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = Operation(
        id = rs.uuid("id"),
        plan = OperationPlan(
            rs.uuid("patient_id"), rs.uuidOrNull("room_id"), rs.instant("planned_at"), rs.getInt("duration_min"), rs.getString("procedure_name"),
            rs.uuid("surgeon_id"), rs.getString("assistants"), rs.uuidOrNull("anesthesiologist_id"),
            Anesthesia.valueOf(rs.getString("anesthesia")), rs.getString("note"),
        ),
        surgeonName = rs.getString("surgeon_name"),
        anesthesiologistName = rs.getString("anesthesiologist_name"),
        status = OperationStatus.valueOf(rs.getString("status")),
        startedAt = rs.instantOrNull("started_at"),
        endedAt = rs.instantOrNull("ended_at"),
        protocol = rs.getString("protocol"),
        doneAt = rs.instantOrNull("done_at"),
        doneBy = rs.uuidOrNull("done_by"),
        cancelReason = rs.getString("cancel_reason"),
        createdAt = rs.instant("created_at"),
        updatedAt = rs.instant("updated_at"),
        version = rs.getInt("version"),
    )
}
