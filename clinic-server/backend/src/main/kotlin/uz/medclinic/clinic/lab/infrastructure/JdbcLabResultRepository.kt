package uz.medclinic.clinic.lab.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import uz.medclinic.clinic.lab.domain.LabResult
import uz.medclinic.clinic.lab.domain.LabResultRepository
import uz.medclinic.clinic.lab.domain.PhysioState
import uz.medclinic.clinic.lab.domain.ResultItem
import uz.medclinic.clinic.lab.domain.ResultStatus
import uz.medclinic.clinic.lab.domain.RowValue
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.requireVersionMatched
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.platform.persistence.uuidOrNull
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

@Repository
class JdbcLabResultRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext, private val json: JsonMapper) : LabResultRepository {
    override fun insert(result: LabResult) {
        val identity = clinic.current()
        jdbc.sql(
            """
            insert into lab_result (id, clinic_id, branch_id, visit_id, patient_id, template_id, status, created_at, updated_at, version)
            values (:id, :clinicId, :branchId, :visitId, :patientId, :templateId, :status, :createdAt, :updatedAt, 0)
            """,
        ).param("id", result.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("visitId", result.visitId).param("patientId", result.patientId).param("templateId", result.templateId)
            .param("status", result.status.name).param("createdAt", result.createdAt.toDb()).param("updatedAt", result.updatedAt.toDb())
            .update()
        writeItems(result)
    }

    override fun covers(visitItemId: UUID): Boolean =
        jdbc.sql("select exists (select 1 from lab_result_item where visit_item_id = :id)").param("id", visitItemId).query(Boolean::class.java).single()

    override fun lockOpen(visitId: UUID, templateId: UUID): List<LabResult> = withItems(
        jdbc.sql("select * from lab_result where visit_id = :v and template_id = :t and status in ('WAITING', 'DRAFT') order by created_at, id for update")
            .param("v", visitId).param("t", templateId).query(::map).list(),
    )

    override fun findById(id: UUID): LabResult? =
        withItems(jdbc.sql("select * from lab_result where id = :id").param("id", id).query(::map).list()).firstOrNull()

    override fun update(result: LabResult): LabResult {
        val rows = jdbc.sql(
            """
            update lab_result set template_version_id = :versionId, state = :state, custom_state = :customState, values = cast(:values as jsonb),
                   comment = :comment, status = :status, entered_by = :enteredBy, ready_by = :readyBy, ready_by_name = :readyByName,
                   ready_at = :readyAt, corrected_at = :correctedAt, correction_reason = :correctionReason, collected_at = :collectedAt,
                   collected_by = :collectedBy, collected_by_name = :collectedByName, cancelled_at = :cancelledAt, cancelled_by_name = :cancelledByName,
                   cancel_reason = :cancelReason, retake_at = :retakeAt, retake_reason = :retakeReason, sample_no = :sampleNo, updated_at = :updatedAt,
                   version = version + 1
            where id = :id and version = :version
            """,
        )
            .param("id", result.id).param("versionId", result.templateVersionId).param("state", result.state.name)
            .param("customState", result.customState).param("values", json.writeValueAsString(result.values.mapKeys { it.key.toString() }))
            .param("comment", result.comment).param("status", result.status.name).param("enteredBy", result.enteredBy)
            .param("readyBy", result.readyBy).param("readyByName", result.readyByName).param("readyAt", result.readyAt.toDbOrNull())
            .param("correctedAt", result.correctedAt.toDbOrNull()).param("correctionReason", result.correctionReason)
            .param("collectedAt", result.collectedAt.toDbOrNull()).param("collectedBy", result.collectedBy).param("collectedByName", result.collectedByName)
            .param("cancelledAt", result.cancelledAt.toDbOrNull()).param("cancelledByName", result.cancelledByName).param("cancelReason", result.cancelReason)
            .param("retakeAt", result.retakeAt.toDbOrNull()).param("retakeReason", result.retakeReason).param("sampleNo", result.sampleNo)
            .param("updatedAt", result.updatedAt.toDb()).param("version", result.version).update()
        requireVersionMatched(rows, "lab_result", result.id)
        writeItems(result)
        return result.copy(version = result.version + 1)
    }

    override fun workList(dayStart: Instant, dayEnd: Instant): List<LabResult> =
        jdbc.sql(
            """
            select * from lab_result
            where status in ('WAITING', 'DRAFT') or (created_at >= :start and created_at < :end) or (cancelled_at >= :start and cancelled_at < :end)
            order by case when status in ('READY', 'CANCELLED') then 1 else 0 end, created_at, id
            limit 500
            """,
        ).param("start", dayStart.toDb()).param("end", dayEnd.toDb()).query(::map).list().let(::withItems)

    override fun arrived(dayStart: Instant, dayEnd: Instant): List<LabResult> =
        jdbc.sql("select * from lab_result where created_at >= :start and created_at < :end order by created_at desc, id limit 1000")
            .param("start", dayStart.toDb()).param("end", dayEnd.toDb()).query(::map).list().let(::withItems)

    override fun collection(dayStart: Instant, dayEnd: Instant): List<LabResult> =
        jdbc.sql(
            """
            select * from lab_result
            where (collected_at is null and status in ('WAITING', 'DRAFT')) or (collected_at >= :start and collected_at < :end)
            order by created_at, id
            limit 500
            """,
        ).param("start", dayStart.toDb()).param("end", dayEnd.toDb()).query(::map).list().let(::withItems)

    override fun findByPatient(patientId: UUID, readyOnly: Boolean): List<LabResult> =
        jdbc.sql(
            "select * from lab_result where patient_id = :p ${if (readyOnly) "and status = 'READY'" else ""} order by created_at desc, id desc",
        ).param("p", patientId).query(::map).list().let(::withItems)

    override fun lockVisit(visitId: UUID): List<LabResult> = withItems(
        jdbc.sql("select * from lab_result where visit_id = :v order by created_at, id for update").param("v", visitId).query(::map).list(),
    )

    override fun lockPatient(patientId: UUID, since: Instant): List<LabResult> = withItems(
        jdbc.sql("select * from lab_result where patient_id = :p and created_at >= :since order by created_at, id for update")
            .param("p", patientId).param("since", since.toDb()).query(::map).list(),
    )

    override fun nextSampleNo(): Long = jdbc.sql("select nextval('lab_sample_seq')").query(Long::class.java).single()

    override fun findBySampleNo(no: Long): List<LabResult> =
        withItems(jdbc.sql("select * from lab_result where sample_no = :no order by created_at, id").param("no", no).query(::map).list())

    /** Items are only ever added (a paid service never leaves its result), so existing ones are left as they are. */
    private fun writeItems(result: LabResult) {
        result.items.forEach { item ->
            jdbc.sql(
                """
                insert into lab_result_item (visit_item_id, result_id, service_name, row_ids, added_at)
                values (:item, :result, :name, :rows, :at)
                on conflict (visit_item_id) do nothing
                """,
            ).param("item", item.visitItemId).param("result", result.id).param("name", item.serviceName)
                .param("rows", item.rowIds?.toTypedArray()).param("at", result.updatedAt.toDb()).update()
        }
    }

    /** Rows are read first, then the items of all of them in one query. */
    private fun withItems(list: List<Pending>): List<LabResult> {
        if (list.isEmpty()) return emptyList()
        val byResult = jdbc.sql("select * from lab_result_item where result_id = any(:ids) order by added_at, visit_item_id")
            .param("ids", list.map { it.id }.toTypedArray())
            .query { rs, _ -> rs.uuid("result_id") to ResultItem(rs.uuid("visit_item_id"), rs.getString("service_name"), rs.uuidSetOrNull("row_ids")) }
            .list().groupBy({ it.first }, { it.second })
        // A result row is written together with its first item, so every result has items.
        return list.map { it.build(byResult[it.id].orEmpty()) }
    }

    private class Pending(val id: UUID, val build: (List<ResultItem>) -> LabResult)

    private fun map(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int): Pending {
        val raw: Map<String, RowValue> = json.readValue(rs.getString("values"), object : TypeReference<Map<String, RowValue>>() {})
        val id = rs.uuid("id")
        val visitId = rs.uuid("visit_id")
        val patientId = rs.uuid("patient_id")
        val templateId = rs.uuid("template_id")
        val templateVersionId = rs.uuidOrNull("template_version_id")
        val state = PhysioState.valueOf(rs.getString("state"))
        val customState = rs.getString("custom_state")
        val comment = rs.getString("comment")
        val status = ResultStatus.valueOf(rs.getString("status"))
        val enteredBy = rs.uuidOrNull("entered_by")
        val readyBy = rs.uuidOrNull("ready_by")
        val readyByName = rs.getString("ready_by_name")
        val readyAt = rs.instantOrNull("ready_at")
        val correctedAt = rs.instantOrNull("corrected_at")
        val correctionReason = rs.getString("correction_reason")
        val collectedAt = rs.instantOrNull("collected_at")
        val collectedBy = rs.uuidOrNull("collected_by")
        val collectedByName = rs.getString("collected_by_name")
        val cancelledAt = rs.instantOrNull("cancelled_at")
        val cancelledByName = rs.getString("cancelled_by_name")
        val cancelReason = rs.getString("cancel_reason")
        val retakeAt = rs.instantOrNull("retake_at")
        val retakeReason = rs.getString("retake_reason")
        val sampleNo = rs.getLong("sample_no").takeUnless { rs.wasNull() }
        val createdAt = rs.instant("created_at")
        val updatedAt = rs.instant("updated_at")
        val version = rs.getInt("version")
        return Pending(id) { items ->
            LabResult(
                id, visitId, patientId, items, templateId, templateVersionId, state, customState, raw.mapKeys { UUID.fromString(it.key) }, comment,
                status, enteredBy, readyBy, readyByName, readyAt, correctedAt, correctionReason, collectedAt, collectedBy, collectedByName,
                createdAt, updatedAt, version, cancelledAt, cancelledByName, cancelReason, retakeAt, retakeReason, sampleNo,
            )
        }
    }
}

/** A nullable `uuid[]` column as a set. */
internal fun ResultSet.uuidSetOrNull(column: String): Set<UUID>? =
    getArray(column)?.let { (it.array as Array<*>).mapTo(linkedSetOf()) { v -> v as UUID } }
