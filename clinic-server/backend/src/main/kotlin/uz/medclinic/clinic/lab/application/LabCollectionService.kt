package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.lab.domain.LabResult
import uz.medclinic.clinic.lab.domain.LabResultRepository
import uz.medclinic.clinic.lab.domain.LabTubeTypeRepository
import uz.medclinic.clinic.lab.domain.TubeToCollect
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.patients.api.PatientSummary
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** One patient's visit at the collection point: the tubes to fill, each with the tests it serves. */
data class CollectionVisit(val visitId: UUID, val patient: PatientSummary?, val since: Instant, val tubes: List<TubeToCollect>)

/**
 * Sample collection (SAMPLE_COLLECT, nurses and the lab): the tests of a visit grouped by the tube their form uses,
 * so the patient gives blood once. Marking a tube collected marks every test in it.
 */
@Service
class LabCollectionService(
    private val results: LabResultRepository,
    private val templates: LabTemplateService,
    private val tubes: LabTubeTypeRepository,
    private val patients: PatientQueries,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    /** Still to collect (any day) first, oldest first; then what was collected today, so a mistake can be undone. */
    @Transactional(readOnly = true)
    fun list(): List<CollectionVisit> {
        val today = TashkentTime.dateOf(clock.instant())
        val open = results.collection(TashkentTime.startOfDay(today), TashkentTime.endOfDayExclusive(today))
        if (open.isEmpty()) return emptyList()
        val tubeOfForm = templates.list().associate { it.id to it.tubeTypeId }
        val tubeById = tubes.findAll().associateBy { it.id }
        val people = patients.findAll(open.map { it.patientId }.distinct())
        return open.groupBy { it.visitId }.map { (visitId, list) ->
            // One tube per tube type and state: a test paid after the tube was taken needs its own.
            val groups = list.groupBy { (tubeOfForm[it.templateId]) to (it.collectedAt != null) }
                .map { (key, rs) -> TubeToCollect(key.first?.let(tubeById::get), rs) }
                .sortedWith(compareBy({ it.collected }, { it.tube?.name?.lowercase() ?: "￿" }))
            CollectionVisit(visitId, people[list.first().patientId], list.minOf { it.createdAt }, groups)
        }.sortedWith(compareBy({ visit -> visit.tubes.all { it.collected } }, { it.since }))
    }

    @Transactional
    fun collect(resultIds: Set<UUID>) {
        val me = CurrentActor.staffId()
        val name = staff.find(me)?.fullName ?: CurrentActor.get().actorName
        val now = clock.instant()
        load(resultIds).forEach { current ->
            val updated = current.collect(me, name, now)
            if (updated == current) return@forEach
            results.update(updated)
            audit.record(AuditEvent("lab_result.collected", ENTITY, current.id, after = mapOf("collectedAt" to now, "service" to current.serviceName)))
        }
    }

    @Transactional
    fun undo(resultIds: Set<UUID>) {
        val now = clock.instant()
        load(resultIds).forEach { current ->
            val updated = current.undoCollect(now)
            if (updated == current) return@forEach
            results.update(updated)
            audit.record(AuditEvent("lab_result.collection_undone", ENTITY, current.id, before = mapOf("collectedAt" to current.collectedAt)))
        }
    }

    private fun load(ids: Set<UUID>): List<LabResult> {
        if (ids.isEmpty()) throw ValidationException("resultIds", "validation.not_empty")
        return ids.map { results.findById(it) ?: throw NotFoundException(ENTITY, it) }
    }

    private companion object {
        const val ENTITY = "lab_result"
    }
}
