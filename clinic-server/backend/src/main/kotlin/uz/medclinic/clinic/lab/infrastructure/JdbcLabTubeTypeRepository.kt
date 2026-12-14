package uz.medclinic.clinic.lab.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.lab.domain.LabTubeType
import uz.medclinic.clinic.lab.domain.LabTubeTypeRepository
import uz.medclinic.clinic.lab.domain.TubeColor
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.requireVersionMatched
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcLabTubeTypeRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : LabTubeTypeRepository {
    override fun insert(tube: LabTubeType) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into lab_tube_type (id, clinic_id, branch_id, name, color, active, created_at, updated_at, version)
                values (:id, :clinicId, :branchId, :name, :color, :active, :createdAt, :updatedAt, 0)
                """,
            ).param("id", tube.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
                .param("name", tube.name).param("color", tube.color.name).param("active", tube.active)
                .param("createdAt", tube.createdAt.toDb()).param("updatedAt", tube.updatedAt.toDb()).update()
        }
    }

    override fun update(tube: LabTubeType): LabTubeType {
        val rows = unique {
            jdbc.sql(
                """
                update lab_tube_type set name = :name, color = :color, active = :active, updated_at = :updatedAt, deleted_at = :deletedAt,
                       version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", tube.id).param("name", tube.name).param("color", tube.color.name).param("active", tube.active)
                .param("updatedAt", tube.updatedAt.toDb()).param("deletedAt", tube.deletedAt.toDbOrNull())
                .param("version", tube.version).update()
        }
        requireVersionMatched(rows, "lab_tube_type", tube.id)
        return tube.copy(version = tube.version + 1)
    }

    override fun findById(id: UUID): LabTubeType? =
        jdbc.sql("select * from lab_tube_type where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun findAll(): List<LabTubeType> =
        jdbc.sql("select * from lab_tube_type where deleted_at is null order by lower(name), id").query(::map).list()

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("lab.tube_exists", DomainException.Kind.CONFLICT)
        }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = LabTubeType(
        id = rs.uuid("id"),
        name = rs.getString("name"),
        color = TubeColor.valueOf(rs.getString("color")),
        active = rs.getBoolean("active"),
        createdAt = rs.instant("created_at"),
        updatedAt = rs.instant("updated_at"),
        deletedAt = rs.instantOrNull("deleted_at"),
        version = rs.getInt("version"),
    )
}
