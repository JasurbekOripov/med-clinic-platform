package uz.medclinic.clinic.inpatient.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.catalog.api.CatalogQueries
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.inpatient.domain.NoteKind
import uz.medclinic.clinic.inpatient.domain.Stay
import uz.medclinic.clinic.inpatient.domain.StayNote
import uz.medclinic.clinic.inpatient.domain.StayRepository
import uz.medclinic.clinic.inpatient.domain.StayStatus
import uz.medclinic.clinic.inpatient.domain.Ward
import uz.medclinic.clinic.inpatient.domain.WardRepository
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.patients.api.PatientSummary
import uz.medclinic.clinic.shared.CurrentPermissions
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.clinic.visits.api.ItemState
import uz.medclinic.clinic.visits.api.VisitOrdering
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.util.UUID

data class StayView(
    val stay: Stay,
    val ward: Ward?,
    val patient: PatientSummary?,
    val usedDays: Int,
    val paidDays: Int,
    val unpaidDays: Int,
    val notes: List<StayNote>,
)

data class BedView(val bedNo: Int, val stay: StayView?)

data class WardBoard(val ward: Ward, val beds: List<BedView>)

/**
 * Owner's rules: Reception admits and discharges; the cashier takes payment as for any service; doctors and nurses
 * see an inpatient once a bed-day is paid (or the Admin allowed one), like every other service.
 */
@Service
class InpatientService(
    private val wards: WardRepository,
    private val stays: StayRepository,
    private val visits: VisitOrdering,
    private val catalog: CatalogQueries,
    private val patients: PatientQueries,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    // ---- wards (Admin)

    @Transactional(readOnly = true)
    fun wards(): List<Ward> = wards.findAll()

    @Transactional
    fun saveWard(id: UUID?, version: Int?, name: String?, beds: Int?, serviceId: UUID?, active: Boolean): Ward {
        val (n, b, s) = Ward.validated(name, beds, serviceId)
        if (catalog.existingServices(setOf(s)).isEmpty()) throw ValidationException("serviceId", "catalog.unknown_service")
        val now = clock.instant()
        if (id == null) {
            val ward = Ward(Ids.newId(), n, b, s, active, now, now, null, 0)
            wards.insert(ward)
            audit.record(AuditEvent("ward.created", "ward", ward.id, after = mapOf("name" to n, "beds" to b, "serviceId" to s)))
            return ward
        }
        val current = wards.findById(id) ?: throw NotFoundException("ward", id)
        if (current.version != version) throw VersionConflictException("ward", id)
        val occupied = stays.occupiedBeds(id)
        if (occupied.any { it > b }) throw DomainException("ward.beds_occupied", DomainException.Kind.CONFLICT)
        val updated = wards.update(current.copy(name = n, beds = b, serviceId = s, active = active, updatedAt = now))
        audit.record(AuditEvent("ward.updated", "ward", id, before = mapOf("name" to current.name, "beds" to current.beds), after = mapOf("name" to n, "beds" to b, "active" to active)))
        return updated
    }

    // ---- stays (Reception)

    @Transactional
    fun admit(patientId: UUID?, wardId: UUID?, bedNo: Int?, days: Int?): StayView {
        val pid = patientId ?: throw ValidationException("patientId", "validation.not_null")
        patients.find(pid) ?: throw ValidationException("patientId", "visit.unknown_patient")
        val ward = wardId?.let(wards::findById)?.takeIf { it.active } ?: throw ValidationException("wardId", "ward.unknown")
        val bed = bedNo?.takeIf { it in 1..ward.beds } ?: throw ValidationException("bedNo", "ward.unknown_bed")
        val count = days ?: 1
        if (count !in 1..60) throw ValidationException("days", "validation.range", mapOf("min" to 1, "max" to 60))
        if (stays.currentOf(pid) != null) throw DomainException("stay.already_admitted", DomainException.Kind.CONFLICT)
        if (bed in stays.occupiedBeds(ward.id)) throw DomainException("stay.bed_taken", DomainException.Kind.CONFLICT)
        val visitId = visits.open(pid, ward.serviceId, count)
        val stay = Stay(Ids.newId(), pid, ward.id, bed, visitId, StayStatus.ADMITTED, clock.instant(), CurrentActor.get().actorId, null, null, count, 0)
        stays.insert(stay)
        audit.record(AuditEvent("stay.admitted", ENTITY, stay.id, after = mapOf("ward" to ward.name, "bed" to bed, "days" to count)))
        return view(stay)
    }

    /** Bills more bed-days (e.g. the patient pays a few days ahead). */
    @Transactional
    fun addDays(id: UUID, version: Int, days: Int?): StayView {
        val current = load(id, version)
        val ward = wards.findById(current.wardId) ?: throw NotFoundException("ward", current.wardId)
        val updated = stays.update(current.withMoreDays(days ?: 1))
        visits.addCopies(current.visitId, ward.serviceId, updated.billedDays - current.billedDays)
        audit.record(AuditEvent("stay.days_added", ENTITY, id, after = mapOf("days" to (updated.billedDays - current.billedDays), "billedDays" to updated.billedDays)))
        return view(updated)
    }

    /**
     * Discharge: days actually used are counted by the noon rule. Missing days are billed; extra days that are still
     * unpaid are cancelled. Extra days already paid stay paid: the Admin refunds them the usual way if needed.
     */
    @Transactional
    fun discharge(id: UUID, version: Int): StayView {
        val current = load(id, version)
        if (current.status != StayStatus.ADMITTED) throw DomainException("stay.discharged")
        val ward = wards.findById(current.wardId) ?: throw NotFoundException("ward", current.wardId)
        val now = clock.instant()
        val used = current.usedDays(now, TashkentTime.ZONE)
        val dayItems = visits.items(current.visitId).filter { it.serviceId == ward.serviceId && it.status != "CANCELLED" && it.status != "REFUNDED" }
        var billed = dayItems.size
        if (used > billed) {
            visits.addCopies(current.visitId, ward.serviceId, used - billed)
            billed = used
        } else if (billed > used) {
            val extraUnpaid = dayItems.filter { it.status == "UNPAID" }.takeLast(billed - used).map { it.itemId }.toSet()
            visits.cancelUnpaid(current.visitId, extraUnpaid, DISCHARGE_REASON)
            billed -= extraUnpaid.size
        }
        val updated = stays.update(current.discharged(CurrentActor.staffId(), now, billed))
        audit.record(AuditEvent("stay.discharged", ENTITY, id, after = mapOf("usedDays" to used, "billedDays" to billed)))
        return view(updated)
    }

    @Transactional
    fun addNote(id: UUID, kind: NoteKind?, text: String?): StayView {
        val stay = stays.findById(id) ?: throw NotFoundException(ENTITY, id)
        val k = kind ?: throw ValidationException("kind", "validation.not_null")
        val allowed = when (k) {
            NoteKind.INSTRUCTION -> CurrentPermissions.hasAny(Permission.CONSULTATION_WRITE)
            NoteKind.NURSE_NOTE -> CurrentPermissions.hasAny(Permission.INPATIENT_WORK, Permission.CONSULTATION_WRITE)
        }
        if (!allowed) throw DomainException("auth.forbidden", DomainException.Kind.FORBIDDEN)
        val v = view(stay)
        if (!visibleToCaller(v)) throw NotFoundException(ENTITY, id)
        val me = CurrentActor.staffId()
        val note = StayNote(Ids.newId(), id, k, me, staff.find(me)?.fullName ?: CurrentActor.get().actorName, StayNote.text(text), clock.instant())
        stays.addNote(note)
        audit.record(AuditEvent("stay.note_added", ENTITY, id, after = mapOf("kind" to k, "text" to note.text)))
        return view(stay)
    }

    // ---- reading

    /** Every ward with its beds; inpatients nobody has paid for yet are hidden from medical staff. */
    @Transactional(readOnly = true)
    fun board(): List<WardBoard> {
        val current = stays.current().groupBy { it.wardId }
        return wards.findAll().filter { it.active || current.containsKey(it.id) }.map { ward ->
            val byBed = current[ward.id].orEmpty().associateBy { it.bedNo }
            WardBoard(ward, (1..ward.beds).map { bed -> BedView(bed, byBed[bed]?.let(::view)?.takeIf(::visibleToCaller)) })
        }
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): StayView = (stays.findById(id) ?: throw NotFoundException(ENTITY, id)).let(::view).takeIf(::visibleToCaller)
        ?: throw NotFoundException(ENTITY, id)

    @Transactional(readOnly = true)
    fun byPatient(patientId: UUID): List<StayView> = stays.byPatient(patientId).map(::view).filter(::visibleToCaller)

    private fun view(stay: Stay): StayView {
        val ward = wards.findById(stay.wardId)
        val dayItems: List<ItemState> = ward?.let { w -> visits.items(stay.visitId).filter { it.serviceId == w.serviceId } }.orEmpty()
        return StayView(
            stay, ward, patients.find(stay.patientId), stay.usedDays(clock.instant(), TashkentTime.ZONE),
            dayItems.count { it.status == "PAID" }, dayItems.count { it.status == "UNPAID" }, stays.notes(stay.id),
        )
    }

    /** Reception and cashiers see every stay; medical staff only those with a paid (or Admin-allowed) bed-day. */
    private fun visibleToCaller(v: StayView): Boolean {
        if (CurrentPermissions.hasAny(Permission.VISIT_CREATE, Permission.PAYMENT_ACCEPT, Permission.EMERGENCY_ALLOW)) return true
        return visits.items(v.stay.visitId).any(ItemState::released)
    }

    private fun load(id: UUID, version: Int): Stay {
        val stay = stays.lock(id) ?: throw NotFoundException(ENTITY, id)
        if (stay.version != version) throw VersionConflictException(ENTITY, id)
        return stay
    }

    private companion object {
        const val ENTITY = "stay"
        /** A code, not text: the web app translates it (no user-facing text in the backend). */
        const val DISCHARGE_REASON = "STAY_DISCHARGED"
    }
}
