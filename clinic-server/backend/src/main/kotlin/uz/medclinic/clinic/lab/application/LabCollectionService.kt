package uz.medclinic.clinic.lab.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.lab.domain.LabResult
import uz.medclinic.clinic.lab.domain.LabResultRepository
import uz.medclinic.clinic.lab.domain.LabSectionRepository
import uz.medclinic.clinic.lab.domain.LabTubeType
import uz.medclinic.clinic.lab.domain.ResultStatus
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

/**
 * One tube label: the barcode number, whose sample it is and what it is for. The number belongs to the physical tube;
 * a tube that serves several sections gets one label per section, all with the same number. [results] are this
 * section's results in the tube.
 */
data class SampleLabel(
    val sampleNo: Long,
    val patient: PatientSummary?,
    val sectionName: String?,
    val tube: LabTubeType?,
    val services: List<String>,
    val collectedAt: Instant?,
    val results: List<UUID>,
)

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
    private val sections: LabSectionRepository,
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

    /**
     * Labels for the tubes of [resultIds]. One number per patient, day and tube type, whatever the sections (the
     * owner's lab numbers its tubes this way, 2026-12-13); forms without a tube type share one number per patient, day
     * and section (owner, 2026-12-15 and 2026-12-17: "Bioximiya gets one barcode, with its 2-3 tests; one in another
     * category gets its own"), also when the tests came in different visits of that day, were marked taken at
     * different moments or paid later. The day is the Tashkent day the sample was taken. A retake is a new tube and
     * gets a new number. Then one label per section in the tube, all with that number. A number already given is
     * reused and never changed (a reprint shows the same barcode); otherwise the next one is taken. The patient's
     * recent results are locked first, so two nurses printing at once cannot give one tube two numbers.
     */
    @Transactional
    fun labels(resultIds: Set<UUID>): List<SampleLabel> {
        val requested = load(resultIds).filter { it.status != ResultStatus.CANCELLED }
        if (requested.isEmpty()) return emptyList()
        val forms = templates.list().associateBy { it.id }
        val tubeById = tubes.findAll().associateBy { it.id }
        val sectionNames = sections.findAll().associate { it.id to it.name }
        val now = clock.instant()
        // Same day, same tube type (or, without one, same section); a retaken sample is a tube of its own.
        val key = { r: LabResult ->
            val form = forms[r.templateId]
            listOf(TashkentTime.dateOf(r.collectedAt ?: now), form?.sectionId.takeIf { form?.tubeTypeId == null }, form?.tubeTypeId, r.retakeAt)
        }
        val labelled = requested.map { it.patientId }.distinct().flatMap { patientId ->
            val wanted = requested.filter { it.patientId == patientId }.map { it.id }.toSet()
            // Reprints of older labels keep their numbers anyway; a week covers samples taken on one day.
            val since = requested.filter { it.id in wanted }.minOf { it.createdAt }.minus(LOCK_WINDOW)
            val recent = results.lockPatient(patientId, since).filter { it.status != ResultStatus.CANCELLED }
            recent.filter { it.id in wanted }.groupBy(key).flatMap { (k, group) ->
                val no = group.firstNotNullOfOrNull { it.sampleNo }
                    ?: recent.firstOrNull { key(it) == k && it.sampleNo != null }?.sampleNo
                    ?: results.nextSampleNo()
                group.map { current ->
                    val updated = current.labelled(no, now)
                    if (updated == current) return@map current
                    results.update(updated).also {
                        audit.record(AuditEvent("lab_result.labelled", ENTITY, current.id, after = mapOf("sampleNo" to no)))
                    }
                }
            }
        }
        val people = patients.findAll(labelled.map { it.patientId }.distinct())
        return labelled.groupBy { it.sampleNo!! to forms[it.templateId]?.sectionId }.map { (key, rs) ->
            val form = forms[rs.first().templateId]
            SampleLabel(
                key.first, people[rs.first().patientId], key.second?.let(sectionNames::get), form?.tubeTypeId?.let(tubeById::get),
                rs.flatMap { r -> r.items.map { it.serviceName } }, rs.mapNotNull { it.collectedAt }.minOrNull(), rs.map { it.id },
            )
        }.sortedWith(compareBy({ it.sampleNo }, { it.sectionName?.lowercase() ?: "" }))
    }

    private fun load(ids: Set<UUID>): List<LabResult> {
        if (ids.isEmpty()) throw ValidationException("resultIds", "validation.not_empty")
        return ids.map { results.findById(it) ?: throw NotFoundException(ENTITY, it) }
    }

    private companion object {
        const val ENTITY = "lab_result"
        val LOCK_WINDOW: java.time.Duration = java.time.Duration.ofDays(7)
    }
}
