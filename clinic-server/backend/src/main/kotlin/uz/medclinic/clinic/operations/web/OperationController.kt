package uz.medclinic.clinic.operations.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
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
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.identity.api.StaffRef
import uz.medclinic.clinic.operations.application.OperationService
import uz.medclinic.clinic.operations.application.OperationView
import uz.medclinic.clinic.operations.domain.Anesthesia
import uz.medclinic.clinic.operations.domain.MAX_PROTOCOL
import uz.medclinic.clinic.operations.domain.OperatingRoom
import uz.medclinic.clinic.operations.domain.OperationPlan
import uz.medclinic.clinic.operations.domain.OperationStatus
import uz.medclinic.clinic.shared.CurrentPermissions
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class OperationPatient(val id: UUID, val cardNo: Long, val fullName: String, val gender: String, val birthDate: LocalDate)

data class OperationResponse(
    val id: UUID,
    val patient: OperationPatient?,
    val roomId: UUID?,
    val roomName: String?,
    val plannedAt: Instant,
    val durationMin: Int,
    val procedure: String,
    val surgeonId: UUID,
    val surgeonName: String,
    val assistants: String?,
    val anesthesiologistId: UUID?,
    val anesthesiologistName: String?,
    val anesthesia: Anesthesia,
    val note: String?,
    val status: OperationStatus,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val protocol: String?,
    val doneAt: Instant?,
    val cancelReason: String?,
    /** The signed-in user may still correct the protocol (surgeon or author, same day). */
    val protocolEditable: Boolean,
    val version: Int,
)

data class OperationRequest(
    val patientId: UUID?,
    val roomId: UUID? = null,
    val plannedAt: Instant?,
    val durationMin: Int?,
    @field:Size(max = 300) val procedure: String?,
    val surgeonId: UUID?,
    @field:Size(max = 500) val assistants: String? = null,
    val anesthesiologistId: UUID? = null,
    val anesthesia: Anesthesia? = null,
    @field:Size(max = 2000) val note: String? = null,
    val version: Int? = null,
)

data class DoneRequest(val startedAt: Instant?, val endedAt: Instant?, @field:Size(max = MAX_PROTOCOL) val protocol: String?, val version: Int?)

data class ProtocolRequest(@field:Size(max = MAX_PROTOCOL) val protocol: String?, val version: Int?)

data class CancelRequest(@field:Size(max = 500) val reason: String?, val version: Int?)

data class RoomResponse(val id: UUID, val name: String, val active: Boolean, val version: Int) {
    constructor(r: OperatingRoom) : this(r.id, r.name, r.active, r.version)
}

data class RoomRequest(@field:Size(max = 200) val name: String?, val active: Boolean = true, val version: Int? = null)

/** Operations: Reception and surgeons plan them, the surgeon closes them with the protocol; the Admin sets up rooms. */
@RestController
@RequestMapping("/api/v1/operations")
class OperationController(private val operations: OperationService, private val staff: StaffDirectory, private val clock: Clock) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_OPERATIONS_READ)
    fun list(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        @RequestParam(required = false) patientId: UUID?,
    ): List<OperationResponse> {
        if (patientId != null) return operations.byPatient(patientId).map(::response)
        val today = TashkentTime.dateOf(clock.instant())
        return operations.between(from ?: today, to ?: from ?: today).map(::response)
    }

    @GetMapping("/{id}")
    @PreAuthorize(Permissions.HAS_OPERATIONS_READ)
    fun get(@PathVariable id: UUID) = response(operations.get(id))

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_OPERATIONS_SCHEDULE)
    fun schedule(@Valid @RequestBody body: OperationRequest) = response(operations.schedule(plan(body)))

    @PutMapping("/{id}")
    @PreAuthorize(Permissions.HAS_OPERATIONS_SCHEDULE)
    fun replan(@PathVariable id: UUID, @Valid @RequestBody body: OperationRequest) = response(operations.replan(id, version(body.version), plan(body)))

    @PostMapping("/{id}/done")
    @PreAuthorize(Permissions.HAS_OPERATIONS_WORK)
    fun done(@PathVariable id: UUID, @Valid @RequestBody body: DoneRequest) =
        response(operations.complete(id, version(body.version), body.startedAt, body.endedAt, body.protocol))

    @PutMapping("/{id}/protocol")
    @PreAuthorize(Permissions.HAS_OPERATIONS_WORK)
    fun protocol(@PathVariable id: UUID, @Valid @RequestBody body: ProtocolRequest) = response(operations.editProtocol(id, version(body.version), body.protocol))

    @PostMapping("/{id}/cancel")
    @PreAuthorize(Permissions.HAS_OPERATIONS_SCHEDULE)
    fun cancel(@PathVariable id: UUID, @Valid @RequestBody body: CancelRequest) = response(operations.cancel(id, version(body.version), body.reason))

    @GetMapping("/{id}/signature")
    @PreAuthorize(Permissions.HAS_OPERATIONS_READ)
    fun signature(@PathVariable id: UUID): ResponseEntity<ByteArray> {
        val (bytes, type) = operations.signature(id)
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
            .cacheControl(CacheControl.maxAge(Duration.ZERO).cachePrivate().mustRevalidate()).body(bytes)
    }

    /** Doctors who can be chosen as surgeon or anesthesiologist. */
    @GetMapping("/staff")
    @PreAuthorize(Permissions.HAS_OPERATIONS_SCHEDULE)
    fun doctors(): List<StaffRef> =
        (staff.activeWith(Permission.OPERATIONS_WORK) + staff.activeWith(Permission.CONSULTATION_WRITE)).distinctBy { it.id }.sortedBy { it.fullName }

    @GetMapping("/rooms")
    @PreAuthorize(Permissions.HAS_OPERATIONS_READ)
    fun rooms() = operations.rooms().map(::RoomResponse)

    @PostMapping("/rooms")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun createRoom(@Valid @RequestBody body: RoomRequest) = RoomResponse(operations.createRoom(body.name))

    @PutMapping("/rooms/{id}")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun updateRoom(@PathVariable id: UUID, @Valid @RequestBody body: RoomRequest) =
        RoomResponse(operations.updateRoom(id, version(body.version), body.name, body.active))

    @DeleteMapping("/rooms/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun deleteRoom(@PathVariable id: UUID, @RequestParam version: Int) = operations.deleteRoom(id, version)

    private fun plan(b: OperationRequest) = OperationPlan.of(
        b.patientId, b.roomId, b.plannedAt, b.durationMin, b.procedure, b.surgeonId, b.assistants, b.anesthesiologistId, b.anesthesia, b.note,
    )

    private fun version(v: Int?) = v ?: throw ValidationException("version", "validation.not_null")

    private fun response(v: OperationView): OperationResponse {
        val o = v.operation
        val me = CurrentActor.get().actorId
        val editable = o.status == OperationStatus.DONE && me != null && (me == o.doneBy || me == o.plan.surgeonId) &&
            CurrentPermissions.hasAny(Permission.OPERATIONS_WORK) && o.doneAt?.let(TashkentTime::dateOf) == TashkentTime.dateOf(clock.instant())
        return OperationResponse(
            o.id, v.patient?.let { OperationPatient(it.id, it.cardNo, it.fullName, it.gender, it.birthDate) }, o.plan.roomId, v.roomName,
            o.plan.plannedAt, o.plan.durationMin, o.plan.procedure, o.plan.surgeonId, o.surgeonName, o.plan.assistants,
            o.plan.anesthesiologistId, o.anesthesiologistName, o.plan.anesthesia, o.plan.note, o.status, o.startedAt, o.endedAt,
            o.protocol, o.doneAt, o.cancelReason, editable, o.version,
        )
    }
}
