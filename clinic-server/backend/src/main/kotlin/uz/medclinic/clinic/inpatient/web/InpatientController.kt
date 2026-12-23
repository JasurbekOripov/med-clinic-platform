package uz.medclinic.clinic.inpatient.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.inpatient.application.InpatientService
import uz.medclinic.clinic.inpatient.application.StayView
import uz.medclinic.clinic.inpatient.application.WardView
import uz.medclinic.clinic.inpatient.domain.Floor
import uz.medclinic.clinic.inpatient.domain.NoteKind
import uz.medclinic.clinic.inpatient.domain.StayStatus
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** A ward with its price per bed-day in UZS (typed in the ward; its billing service is the server's own). */
data class WardResponse(val id: UUID, val name: String, val beds: Int, val price: Long, val active: Boolean, val version: Int, val floorId: UUID?) {
    constructor(v: WardView) : this(v.ward.id, v.ward.name, v.ward.beds, v.price, v.ward.active, v.ward.version, v.ward.floorId)
}

data class WardRequest(
    @field:Size(max = 100) val name: String?,
    val beds: Int?,
    val price: Long?,
    val active: Boolean = true,
    val version: Int? = null,
    val floorId: UUID? = null,
)

/** A floor of the inpatient department, in [sortOrder]; its wards carry its id. */
data class FloorResponse(val id: UUID, val name: String, val sortOrder: Int, val version: Int) {
    constructor(f: Floor) : this(f.id, f.name, f.sortOrder, f.version)
}

data class FloorRequest(@field:Size(max = 50) val name: String?, val sortOrder: Int? = 0, val version: Int? = null)

data class StayPatient(val id: UUID, val cardNo: Long, val fullName: String, val gender: String)

data class StayNoteResponse(val id: UUID, val kind: NoteKind, val authorName: String, val text: String, val createdAt: Instant)

data class StayResponse(
    val id: UUID,
    val patient: StayPatient?,
    val wardId: UUID,
    val wardName: String?,
    val bedNo: Int,
    val visitId: UUID,
    val status: StayStatus,
    val admittedAt: Instant,
    val dischargedAt: Instant?,
    val usedDays: Int,
    val billedDays: Int,
    val paidDays: Int,
    val unpaidDays: Int,
    val notes: List<StayNoteResponse>,
    val version: Int,
    /** The doctor who sent the patient in (earns the inpatient pay rule), or null. */
    val doctorId: UUID?,
    val doctorName: String?,
) {
    constructor(v: StayView) : this(
        v.stay.id, v.patient?.let { StayPatient(it.id, it.cardNo, it.fullName, it.gender) }, v.stay.wardId, v.ward?.name, v.stay.bedNo,
        v.stay.visitId, v.stay.status, v.stay.admittedAt, v.stay.dischargedAt, v.usedDays, v.stay.billedDays, v.paidDays, v.unpaidDays,
        v.notes.map { StayNoteResponse(it.id, it.kind, it.authorName, it.text, it.createdAt) }, v.stay.version, v.stay.doctorId, v.doctorName,
    )
}

data class BedResponse(val bedNo: Int, val stay: StayResponse?)

data class WardBoardResponse(val ward: WardResponse, val beds: List<BedResponse>)

data class AdmitRequest(val patientId: UUID?, val wardId: UUID?, val bedNo: Int?, val days: Int? = 1, val doctorId: UUID? = null)

/** [doctorId] null clears the doctor. */
data class StayDoctorRequest(val doctorId: UUID?, val version: Int?)

data class DaysRequest(val days: Int?, val version: Int?)

data class VersionOnly(val version: Int?)

data class NoteRequest(val kind: NoteKind?, @field:Size(max = 4000) val text: String?)

@RestController
@RequestMapping("/api/v1/inpatient")
class InpatientController(private val inpatient: InpatientService) {
    @GetMapping("/floors")
    @PreAuthorize(Permissions.HAS_INPATIENT_READ)
    fun floors() = inpatient.floors().map(::FloorResponse)

    @PostMapping("/floors")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun createFloor(@Valid @RequestBody b: FloorRequest) = FloorResponse(inpatient.saveFloor(null, null, b.name, b.sortOrder))

    @PutMapping("/floors/{id}")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun updateFloor(@PathVariable id: UUID, @Valid @RequestBody b: FloorRequest) =
        FloorResponse(inpatient.saveFloor(id, b.version ?: throw ValidationException("version", "validation.not_null"), b.name, b.sortOrder))

    @DeleteMapping("/floors/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun deleteFloor(@PathVariable id: UUID, @RequestParam version: Int) = inpatient.deleteFloor(id, version)

    @GetMapping("/wards")
    @PreAuthorize(Permissions.HAS_INPATIENT_READ)
    fun wards() = inpatient.wards().map(::WardResponse)

    @PostMapping("/wards")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun createWard(@Valid @RequestBody b: WardRequest) = WardResponse(inpatient.saveWard(null, null, b.name, b.beds, b.price, b.active, b.floorId))

    @PutMapping("/wards/{id}")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun updateWard(@PathVariable id: UUID, @Valid @RequestBody b: WardRequest) =
        WardResponse(inpatient.saveWard(id, b.version ?: throw ValidationException("version", "validation.not_null"), b.name, b.beds, b.price, b.active, b.floorId))

    /** Every ward with its beds and who lies in them (medical staff see only inpatients with a paid bed-day). */
    @GetMapping("/board")
    @PreAuthorize(Permissions.HAS_INPATIENT_READ)
    fun board() = inpatient.board().map { b -> WardBoardResponse(WardResponse(b.ward), b.beds.map { BedResponse(it.bedNo, it.stay?.let(::StayResponse)) }) }

    @PostMapping("/stays")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_VISIT_CREATE)
    fun admit(@RequestBody b: AdmitRequest) = StayResponse(inpatient.admit(b.patientId, b.wardId, b.bedNo, b.days, b.doctorId))

    @GetMapping("/stays/{id}")
    @PreAuthorize(Permissions.HAS_INPATIENT_READ)
    fun get(@PathVariable id: UUID) = StayResponse(inpatient.get(id))

    @GetMapping("/stays")
    @PreAuthorize(Permissions.HAS_INPATIENT_READ)
    fun byPatient(@RequestParam patientId: UUID) = inpatient.byPatient(patientId).map(::StayResponse)

    @PostMapping("/stays/{id}/days")
    @PreAuthorize(Permissions.HAS_VISIT_CREATE)
    fun addDays(@PathVariable id: UUID, @RequestBody b: DaysRequest) =
        StayResponse(inpatient.addDays(id, b.version ?: throw ValidationException("version", "validation.not_null"), b.days))

    @PutMapping("/stays/{id}/doctor")
    @PreAuthorize(Permissions.HAS_VISIT_CREATE)
    fun setDoctor(@PathVariable id: UUID, @RequestBody b: StayDoctorRequest) =
        StayResponse(inpatient.setDoctor(id, b.version ?: throw ValidationException("version", "validation.not_null"), b.doctorId))

    @PostMapping("/stays/{id}/discharge")
    @PreAuthorize(Permissions.HAS_VISIT_CREATE)
    fun discharge(@PathVariable id: UUID, @RequestBody b: VersionOnly) =
        StayResponse(inpatient.discharge(id, b.version ?: throw ValidationException("version", "validation.not_null")))

    /** INSTRUCTION: doctors; NURSE_NOTE: nurses (and doctors). Checked in the service. */
    @PostMapping("/stays/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('CONSULTATION_WRITE', 'INPATIENT_WORK')")
    fun note(@PathVariable id: UUID, @Valid @RequestBody b: NoteRequest) = StayResponse(inpatient.addNote(id, b.kind, b.text))
}
