package uz.medclinic.vendor.devices.web

import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.vendor.devices.api.AuthenticatedDevice
import uz.medclinic.vendor.devices.application.AdminPasswordResetService
import uz.medclinic.vendor.devices.domain.AdminPasswordReset
import uz.medclinic.vendor.devices.domain.AdminPasswordResetState
import uz.medclinic.vendor.shared.security.Permissions
import uz.medclinic.vendorprotocol.AdminPasswordOutcome
import uz.medclinic.vendorprotocol.AdminPasswordResetResult
import uz.medclinic.vendorprotocol.DeviceApi
import java.time.Instant
import java.util.UUID

/** Never carries the password or its hash. */
data class AdminPasswordResetResponse(
    val id: UUID,
    val branchId: UUID,
    val login: String,
    val state: AdminPasswordResetState,
    val outcome: AdminPasswordOutcome?,
    val createdAt: Instant,
    val deliveredAt: Instant?,
    val finishedAt: Instant?,
    val cancelledAt: Instant?,
) {
    constructor(r: AdminPasswordReset) :
        this(r.id, r.branchId, r.login, r.state, r.outcome, r.createdAt, r.deliveredAt, r.finishedAt, r.cancelledAt)
}

data class AdminPasswordResetRequest(val login: String?, val password: String?)

@RestController
@RequestMapping("/api/v1")
class AdminPasswordController(private val service: AdminPasswordResetService) {
    @PostMapping("/branches/{branchId}/admin-password-resets")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_CLINIC_ADMIN_PASSWORD)
    fun create(@PathVariable branchId: UUID, @RequestBody body: AdminPasswordResetRequest) =
        AdminPasswordResetResponse(service.create(branchId, body.login, body.password))

    @GetMapping("/branches/{branchId}/admin-password-resets")
    @PreAuthorize(Permissions.HAS_CLINIC_ADMIN_PASSWORD)
    fun list(@PathVariable branchId: UUID) = service.list(branchId).map(::AdminPasswordResetResponse)

    @PostMapping("/admin-password-resets/{id}/cancel")
    @PreAuthorize(Permissions.HAS_CLINIC_ADMIN_PASSWORD)
    fun cancel(@PathVariable id: UUID) = AdminPasswordResetResponse(service.cancel(id))
}

@RestController
class AdminPasswordDeviceController(private val service: AdminPasswordResetService) {
    @PostMapping(DeviceApi.ADMIN_PASSWORD_RESULT_PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun result(@AuthenticationPrincipal device: AuthenticatedDevice, @PathVariable id: UUID, @RequestBody body: AdminPasswordResetResult) =
        service.finish(device, id, body.outcome)
}
