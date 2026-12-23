package uz.medclinic.clinic.inpatient.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.inpatient.domain.Floor
import uz.medclinic.clinic.inpatient.domain.FloorRepository
import uz.medclinic.clinic.inpatient.domain.NoteKind
import uz.medclinic.clinic.inpatient.domain.Stay
import uz.medclinic.clinic.inpatient.domain.StayNote
import uz.medclinic.clinic.inpatient.domain.StayRepository
import uz.medclinic.clinic.inpatient.domain.StayStatus
import uz.medclinic.clinic.inpatient.domain.Ward
import uz.medclinic.clinic.inpatient.domain.WardRepository
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.requireVersionMatched
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.platform.persistence.uuidOrNull
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcFloorRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : FloorRepository {
    override fun insert(floor: Floor) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into ward_floor (id, clinic_id, branch_id, name, sort_order, created_at, updated_at, version)
                values (:id, :clinicId, :branchId, :name, :sortOrder, :createdAt, :updatedAt, 0)
                """,
            ).param("id", floor.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId).param("name", floor.name)
                .param("sortOrder", floor.sortOrder).param("createdAt", floor.createdAt.toDb()).param("updatedAt", floor.updatedAt.toDb()).update()
        }
    }

    override fun findById(id: UUID): Floor? =
        jdbc.sql("select * from ward_floor where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun findAll(): List<Floor> =
        jdbc.sql("select * from ward_floor where deleted_at is null order by sort_order, lower(name), id").query(::map).list()

    override fun update(floor: Floor): Floor {
        val rows = unique {
            jdbc.sql(
                """
                update ward_floor set name = :name, sort_order = :sortOrder, updated_at = :updatedAt, deleted_at = :deletedAt, version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", floor.id).param("name", floor.name).param("sortOrder", floor.sortOrder).param("updatedAt", floor.updatedAt.toDb())
                .param("deletedAt", floor.deletedAt.toDbOrNull()).param("version", floor.version).update()
        }
        requireVersionMatched(rows, "floor", floor.id)
        return floor.copy(version = floor.version + 1)
    }

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("floor.name_taken", DomainException.Kind.CONFLICT)
        }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = Floor(
        rs.uuid("id"), rs.getString("name"), rs.getInt("sort_order"), rs.instant("created_at"), rs.instant("updated_at"),
        rs.instantOrNull("deleted_at"), rs.getInt("version"),
    )
}

@Repository
class JdbcWardRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : WardRepository {
    override fun insert(ward: Ward) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into ward (id, clinic_id, branch_id, name, beds, service_id, active, created_at, updated_at, floor_id, version)
                values (:id, :clinicId, :branchId, :name, :beds, :serviceId, :active, :createdAt, :updatedAt, :floorId, 0)
                """,
            ).param("id", ward.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId).param("name", ward.name)
                .param("beds", ward.beds).param("serviceId", ward.serviceId).param("active", ward.active).param("floorId", ward.floorId)
                .param("createdAt", ward.createdAt.toDb()).param("updatedAt", ward.updatedAt.toDb()).update()
        }
    }

    override fun findById(id: UUID): Ward? = jdbc.sql("select * from ward where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun findAll(): List<Ward> = jdbc.sql("select * from ward where deleted_at is null order by lower(name), id").query(::map).list()

    override fun update(ward: Ward): Ward {
        val rows = unique {
            jdbc.sql(
                """
                update ward set name = :name, beds = :beds, service_id = :serviceId, active = :active, floor_id = :floorId, updated_at = :updatedAt,
                       deleted_at = :deletedAt, version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", ward.id).param("name", ward.name).param("beds", ward.beds).param("serviceId", ward.serviceId)
                .param("active", ward.active).param("floorId", ward.floorId).param("updatedAt", ward.updatedAt.toDb()).param("deletedAt", ward.deletedAt.toDbOrNull())
                .param("version", ward.version).update()
        }
        requireVersionMatched(rows, "ward", ward.id)
        return ward.copy(version = ward.version + 1)
    }

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("ward.name_taken", DomainException.Kind.CONFLICT)
        }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = Ward(
        rs.uuid("id"), rs.getString("name"), rs.getInt("beds"), rs.uuid("service_id"), rs.getBoolean("active"),
        rs.instant("created_at"), rs.instant("updated_at"), rs.instantOrNull("deleted_at"), rs.getInt("version"),
        rs.uuidOrNull("floor_id"),
    )
}

@Repository
class JdbcStayRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : StayRepository {
    override fun insert(stay: Stay) {
        val identity = clinic.current()
        try {
            jdbc.sql(
                """
                insert into stay (id, clinic_id, branch_id, patient_id, ward_id, bed_no, visit_id, service_id, status, admitted_at, admitted_by, billed_days, doctor_id, version)
                values (:id, :clinicId, :branchId, :patientId, :wardId, :bedNo, :visitId, :serviceId, 'ADMITTED', :admittedAt, :admittedBy, :billedDays, :doctorId, 0)
                """,
            ).param("id", stay.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
                .param("patientId", stay.patientId).param("wardId", stay.wardId).param("bedNo", stay.bedNo).param("visitId", stay.visitId)
                .param("serviceId", stay.serviceId)
                .param("admittedAt", stay.admittedAt.toDb()).param("admittedBy", stay.admittedBy).param("billedDays", stay.billedDays).param("doctorId", stay.doctorId).update()
        } catch (_: DuplicateKeyException) {
            throw DomainException("stay.bed_or_patient_taken", DomainException.Kind.CONFLICT)
        }
    }

    override fun findById(id: UUID): Stay? = jdbc.sql("select * from stay where id = :id").param("id", id).query(::map).optional().orElse(null)

    override fun lock(id: UUID): Stay? = jdbc.sql("select * from stay where id = :id for update").param("id", id).query(::map).optional().orElse(null)

    override fun update(stay: Stay): Stay {
        val rows = jdbc.sql(
            """
            update stay set status = :status, discharged_at = :dischargedAt, discharged_by = :dischargedBy, billed_days = :billedDays, doctor_id = :doctorId,
                   version = version + 1
            where id = :id and version = :version
            """,
        ).param("id", stay.id).param("status", stay.status.name).param("dischargedAt", stay.dischargedAt.toDbOrNull())
            .param("dischargedBy", stay.dischargedBy).param("billedDays", stay.billedDays).param("doctorId", stay.doctorId)
            .param("version", stay.version).update()
        requireVersionMatched(rows, "stay", stay.id)
        return stay.copy(version = stay.version + 1)
    }

    override fun current(): List<Stay> = jdbc.sql("select * from stay where status = 'ADMITTED' order by admitted_at").query(::map).list()

    override fun currentOf(patientId: UUID): Stay? =
        jdbc.sql("select * from stay where patient_id = :p and status = 'ADMITTED'").param("p", patientId).query(::map).optional().orElse(null)

    override fun byPatient(patientId: UUID): List<Stay> =
        jdbc.sql("select * from stay where patient_id = :p order by admitted_at desc").param("p", patientId).query(::map).list()

    override fun occupiedBeds(wardId: UUID): Set<Int> =
        jdbc.sql("select bed_no from stay where ward_id = :w and status = 'ADMITTED'").param("w", wardId).query { rs, _ -> rs.getInt("bed_no") }.list().toSet()

    override fun addNote(note: StayNote) {
        jdbc.sql(
            "insert into stay_note (id, stay_id, kind, author_id, author_name, text, created_at) values (:id, :stayId, :kind, :authorId, :authorName, :text, :at)",
        ).param("id", note.id).param("stayId", note.stayId).param("kind", note.kind.name).param("authorId", note.authorId)
            .param("authorName", note.authorName).param("text", note.text).param("at", note.createdAt.toDb()).update()
    }

    override fun notes(stayId: UUID): List<StayNote> =
        jdbc.sql("select * from stay_note where stay_id = :s order by created_at, id").param("s", stayId).query { rs, _ ->
            StayNote(rs.uuid("id"), rs.uuid("stay_id"), NoteKind.valueOf(rs.getString("kind")), rs.uuid("author_id"), rs.getString("author_name"), rs.getString("text"), rs.instant("created_at"))
        }.list()

    override fun withDoctor(): List<Stay> = jdbc.sql("select * from stay where doctor_id is not null").query(::map).list()

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = Stay(
        id = rs.uuid("id"),
        patientId = rs.uuid("patient_id"),
        wardId = rs.uuid("ward_id"),
        bedNo = rs.getInt("bed_no"),
        visitId = rs.uuid("visit_id"),
        serviceId = rs.uuid("service_id"),
        status = StayStatus.valueOf(rs.getString("status")),
        admittedAt = rs.instant("admitted_at"),
        admittedBy = rs.uuidOrNull("admitted_by"),
        dischargedAt = rs.instantOrNull("discharged_at"),
        dischargedBy = rs.uuidOrNull("discharged_by"),
        billedDays = rs.getInt("billed_days"),
        version = rs.getInt("version"),
        doctorId = rs.uuidOrNull("doctor_id"),
    )
}
