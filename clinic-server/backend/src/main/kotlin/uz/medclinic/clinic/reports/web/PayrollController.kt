package uz.medclinic.clinic.reports.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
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
import uz.medclinic.clinic.reports.application.PayrollService
import uz.medclinic.clinic.reports.application.PayrollWorkbook
import uz.medclinic.clinic.reports.domain.AdjustmentKind
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.reports.domain.PayslipLine
import uz.medclinic.clinic.reports.domain.SalaryAdjustment
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.UUID

data class PayslipResponse(
    val staffId: UUID,
    val fullName: String,
    /** The agreed monthly amount. */
    val agreed: Long,
    val daysWorked: Int,
    val daysInMonth: Int,
    /** Agreed amount for the days worked. */
    val monthly: Long,
    val services: Int,
    val servicesNet: Long,
    val shareKind: PayKind?,
    val shareValue: Long?,
    val share: Long,
    val bonus: Long,
    val advance: Long,
    val fine: Long,
    val total: Long,
    /** Paid bed-days of the stays this doctor sent in this month, what was paid for them, the inpatient rule and its earnings. */
    val inpatientDays: Int,
    val inpatientNet: Long,
    val inpatientKind: PayKind?,
    val inpatientValue: Long?,
    val inpatientShare: Long,
) {
    constructor(l: PayslipLine) : this(
        l.staffId, l.fullName, l.agreed, l.daysWorked, l.daysInMonth, l.monthly, l.services, l.servicesNet, l.rule?.kind, l.rule?.value, l.share, l.bonus, l.advance, l.fine, l.total,
        l.inpatientDays, l.inpatientNet, l.inpatientRule?.kind, l.inpatientRule?.value, l.inpatientShare,
    )
}

data class AdjustmentResponse(
    val id: UUID,
    val staffId: UUID,
    val kind: AdjustmentKind,
    val amount: Long,
    val note: String,
    val createdByName: String,
    val createdAt: Instant,
) {
    constructor(a: SalaryAdjustment) : this(a.id, a.staffId, a.kind, a.amount, a.note, a.createdByName, a.createdAt)
}

data class PayrollResponse(
    /** `YYYY-MM`. */
    val month: String,
    /** The server's current month (`YYYY-MM`): the latest one that can be shown. */
    val currentMonth: String,
    /** Current or previous month: pay and adjustments can still be changed. */
    val editable: Boolean,
    val lines: List<PayslipResponse>,
    val adjustments: List<AdjustmentResponse>,
)

/** [inpatientKind]/[inpatientValue]: pay for the bed-days of the stays the doctor sent in; null kind removes it. */
data class PayRequest(
    val monthly: Long?,
    val shareKind: PayKind? = null,
    val shareValue: Long? = null,
    val inpatientKind: PayKind? = null,
    val inpatientValue: Long? = null,
)

data class AdjustmentRequest(
    val staffId: UUID?,
    @field:Size(max = 7) val month: String?,
    val kind: AdjustmentKind?,
    val amount: Long?,
    @field:Size(max = 300) val note: String? = null,
)

/** Salaries are the owner's business: one permission, `SALARY_MANAGE` (Admin by default), for reading and changing. */
@RestController
@RequestMapping("/api/v1/payroll")
class PayrollController(private val payroll: PayrollService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_SALARY_MANAGE)
    fun sheet(@RequestParam(required = false) month: String?): PayrollResponse {
        // No month: the server's current month (the PC's clock may be off at a month boundary).
        val s = payroll.sheet(month?.let(::monthOf) ?: payroll.currentMonth())
        return PayrollResponse(s.month.toString(), payroll.currentMonth().toString(), s.editable, s.lines.map(::PayslipResponse), s.adjustments.map(::AdjustmentResponse))
    }

    @GetMapping("/export")
    @PreAuthorize(Permissions.HAS_SALARY_MANAGE)
    fun export(@RequestParam month: String, @RequestParam(defaultValue = "uz-Latn") lang: String): ResponseEntity<ByteArray> {
        val m = monthOf(month)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("ish-haqi-$m.xlsx").build().toString())
            .body(PayrollWorkbook.build(payroll.sheet(m), lang))
    }

    @PutMapping("/staff/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_SALARY_MANAGE)
    fun setPay(@PathVariable staffId: UUID, @RequestBody body: PayRequest) = payroll.setPay(staffId, body.monthly, body.shareKind, body.shareValue, body.inpatientKind, body.inpatientValue)

    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_SALARY_MANAGE)
    fun addAdjustment(@Valid @RequestBody body: AdjustmentRequest): AdjustmentResponse {
        val staffId = body.staffId ?: throw ValidationException("staffId", "validation.not_null")
        return AdjustmentResponse(payroll.addAdjustment(staffId, monthOf(body.month), body.kind, body.amount, body.note))
    }

    @DeleteMapping("/adjustments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_SALARY_MANAGE)
    fun removeAdjustment(@PathVariable id: UUID) = payroll.removeAdjustment(id)

    private fun monthOf(value: String?): YearMonth =
        try {
            YearMonth.parse(value ?: "")
        } catch (_: DateTimeParseException) {
            throw ValidationException("month", "validation.invalid")
        }
}
