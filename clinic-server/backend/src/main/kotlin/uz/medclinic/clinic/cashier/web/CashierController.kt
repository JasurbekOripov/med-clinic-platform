package uz.medclinic.clinic.cashier.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.cashier.application.PaymentService
import uz.medclinic.clinic.cashier.domain.Payment
import uz.medclinic.clinic.cashier.domain.PaymentMethod
import uz.medclinic.clinic.cashier.domain.PaymentPart
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.patients.api.PatientSummary
import uz.medclinic.clinic.queues.api.TicketQueries
import uz.medclinic.clinic.queues.api.TicketSlip
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.clinic.visits.api.BillableItem
import uz.medclinic.platform.domain.PageQuery
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.web.PageResponse
import java.time.Instant
import java.util.UUID

data class PatientRef(val id: UUID, val cardNo: Long, val fullName: String) {
    constructor(p: PatientSummary) : this(p.id, p.cardNo, p.fullName)
}

data class UnpaidVisitResponse(
    val visitId: UUID,
    val visitNo: Long,
    val patient: PatientRef?,
    val createdAt: Instant,
    val items: List<BillableItem>,
    val total: Long,
)

data class PaymentLineResponse(val serviceName: String, val doctorName: String?, val price: Long, val discount: Long, val amount: Long)

data class MethodCorrectionResponse(val oldMethod: PaymentMethod, val newMethod: PaymentMethod, val reason: String, val byName: String, val at: Instant)

data class ChangeMethodRequest(val from: PaymentMethod?, val to: PaymentMethod?, @field:Size(max = 500) val reason: String?)

data class PaymentResponse(
    val id: UUID,
    val receiptNo: Long,
    val visitId: UUID,
    val visitNo: Long,
    val patient: PatientRef?,
    val amount: Long,
    /** The single method; null for a split payment (see [parts]). */
    val method: PaymentMethod?,
    val parts: List<PaymentPartDto>,
    val cashierName: String,
    val lines: List<PaymentLineResponse>,
    /** One slip per room with its queue number, printed together with the receipt. */
    val slips: List<TicketSlip>,
    val createdAt: Instant,
    /** The Admin's method changes, oldest first (the receipt shows the current method). */
    val corrections: List<MethodCorrectionResponse>,
)

data class PaymentPartDto(val method: PaymentMethod, val amount: Long)

data class PaymentRequest(
    val visitId: UUID?,
    @field:Size(min = 1, max = 100) val itemIds: Set<UUID> = emptySet(),
    /** One method for the whole amount... */
    val method: PaymentMethod? = null,
    /** ...or the split between methods (takes precedence). */
    @field:Size(max = 3) val parts: List<PaymentPartDto>? = null,
    /** The total shown to the cashier; guards against paying for a visit someone changed meanwhile. */
    val amount: Long?,
)

@RestController
@RequestMapping("/api/v1/cashier")
class CashierController(private val payments: PaymentService, private val patients: PatientQueries, private val tickets: TicketQueries) {
    @GetMapping("/unpaid")
    @PreAuthorize(Permissions.HAS_PAYMENT_ACCEPT)
    fun unpaid(@RequestParam(required = false) page: Int?, @RequestParam(required = false) size: Int?): PageResponse<UnpaidVisitResponse> {
        val result = payments.unpaid(PageQuery.of(page, size))
        val people = patients.findAll(result.items.map { it.patientId })
        return PageResponse.of(result) { v ->
            UnpaidVisitResponse(v.visitId, v.visitNo, people[v.patientId]?.let(::PatientRef), v.createdAt, v.items, v.total)
        }
    }

    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_PAYMENT_ACCEPT)
    fun pay(@Valid @RequestBody body: PaymentRequest): PaymentResponse {
        val payment = payments.pay(
            body.visitId ?: throw ValidationException("visitId", "validation.not_null"),
            body.itemIds,
            body.parts?.map { PaymentPart(it.method, it.amount) }
                ?: listOf(PaymentPart(body.method ?: throw ValidationException("method", "validation.not_null"), body.amount ?: 0)),
            body.amount ?: throw ValidationException("amount", "validation.not_null"),
        )
        return response(payment)
    }

    @GetMapping("/payments/{id}")
    @PreAuthorize(Permissions.HAS_RECEIPT_REPRINT)
    fun get(@PathVariable id: UUID) = response(payments.get(id))

    @GetMapping("/payments")
    @PreAuthorize(Permissions.HAS_RECEIPT_REPRINT)
    fun byVisit(@RequestParam visitId: UUID) = payments.byVisit(visitId).map(::response)

    @PostMapping("/payments/{id}/method")
    @PreAuthorize(Permissions.HAS_PAYMENT_CORRECT)
    fun changeMethod(@PathVariable id: UUID, @Valid @RequestBody body: ChangeMethodRequest) = response(
        payments.changeMethod(
            id,
            body.from ?: throw ValidationException("from", "validation.not_null"),
            body.to ?: throw ValidationException("method", "validation.not_null"),
            body.reason,
        ),
    )

    /** Records the reprint (audited) and returns the payment; the printout is marked as a copy. */
    @PostMapping("/payments/{id}/reprint")
    @PreAuthorize(Permissions.HAS_RECEIPT_REPRINT)
    fun reprint(@PathVariable id: UUID) = response(payments.reprint(id))

    private fun response(p: Payment) = PaymentResponse(
        p.id, p.receiptNo, p.visitId, p.visitNo, patients.find(p.patientId)?.let(::PatientRef), p.amount, p.method, p.parts.map { PaymentPartDto(it.method, it.amount) }, p.cashierName,
        p.lines.map { PaymentLineResponse(it.serviceName, it.doctorName, it.price, it.discount, it.amount) }, tickets.byPayment(p.id), p.createdAt,
        p.corrections.map { MethodCorrectionResponse(it.oldMethod, it.newMethod, it.reason, it.byName, it.at) },
    )
}
