package uz.medclinic.clinic.lab.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.lab.domain.LabSection
import uz.medclinic.clinic.lab.domain.LabSectionRepository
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
class JdbcLabSectionRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : LabSectionRepository {
    override fun insert(section: LabSection) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into lab_section (id, clinic_id, branch_id, name, active, service_group_id, created_at, updated_at, version)
                values (:id, :clinicId, :branchId, :name, :active, :groupId, :createdAt, :updatedAt, 0)
                """,
            ).param("id", section.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
                .param("name", section.name).param("active", section.active).param("groupId", section.serviceGroupId)
                .param("createdAt", section.createdAt.toDb()).param("updatedAt", section.updatedAt.toDb()).update()
        }
    }

    override fun update(section: LabSection): LabSection {
        val rows = unique {
            jdbc.sql(
                """
                update lab_section set name = :name, active = :active, service_group_id = :groupId, updated_at = :updatedAt, deleted_at = :deletedAt, version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", section.id).param("name", section.name).param("active", section.active).param("groupId", section.serviceGroupId)
                .param("updatedAt", section.updatedAt.toDb()).param("deletedAt", section.deletedAt.toDbOrNull())
                .param("version", section.version).update()
        }
        requireVersionMatched(rows, "lab_section", section.id)
        return section.copy(version = section.version + 1)
    }

    override fun findById(id: UUID): LabSection? =
        jdbc.sql("select * from lab_section where id = :id and deleted_at is null").param("id", id).query(::map).optional().orElse(null)

    override fun findAll(): List<LabSection> =
        jdbc.sql("select * from lab_section where deleted_at is null order by lower(name), id").query(::map).list()

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("lab.section_exists", DomainException.Kind.CONFLICT)
        }

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = LabSection(
        id = rs.uuid("id"),
        name = rs.getString("name"),
        active = rs.getBoolean("active"),
        serviceGroupId = rs.getObject("service_group_id", UUID::class.java),
        createdAt = rs.instant("created_at"),
        updatedAt = rs.instant("updated_at"),
        deletedAt = rs.instantOrNull("deleted_at"),
        version = rs.getInt("version"),
    )
}
