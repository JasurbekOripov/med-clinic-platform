package uz.medclinic.vendor.clinicaccess.web

import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.vendor.clinicaccess.application.AccountAccessView
import uz.medclinic.vendor.clinicaccess.application.ClinicAccessService
import uz.medclinic.vendor.clinicaccess.domain.ClinicAccount
import uz.medclinic.vendor.shared.security.Permissions
import java.util.UUID

data class SetClinicPasswordRequest(
    @field:NotNull val account: ClinicAccount?,
    /** Typed by the vendor; only its BCrypt hash is kept, and only until every clinic server applied it. */
    @field:Size(max = 200) val password: String?,
)

@RestController
@RequestMapping("/api/v1")
class ClinicAccessController(private val access: ClinicAccessService) {
    /** Latest owner and vendor superadmin password change of the clinic, per branch server. */
    @GetMapping("/clinics/{clinicId}/access")
    @PreAuthorize(Permissions.HAS_CLINIC_VIEW)
    fun status(@PathVariable clinicId: UUID): List<AccountAccessView> = access.status(clinicId)

    @PostMapping("/clinics/{clinicId}/access/passwords")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_CLINIC_ACCESS_MANAGE)
    fun setPassword(@PathVariable clinicId: UUID, @Valid @RequestBody body: SetClinicPasswordRequest): AccountAccessView =
        access.setPassword(clinicId, body.account!!, body.password)
}
