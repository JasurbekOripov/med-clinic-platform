package uz.medclinic.clinic.reports.web

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.cashier.api.DayMoney
import uz.medclinic.clinic.reports.application.Dashboard
import uz.medclinic.clinic.reports.application.DashboardService
import uz.medclinic.clinic.cashier.api.MoneyTotals
import uz.medclinic.clinic.cashier.api.ServiceIncome
import uz.medclinic.clinic.reports.application.Period
import uz.medclinic.clinic.reports.application.ReportService
import uz.medclinic.clinic.reports.application.ReportWorkbook
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.clinic.visits.api.AgentReferral
import java.time.LocalDate
import java.util.UUID

data class TotalsResponse(
    val payments: Int, val cash: Long, val card: Long, val transfer: Long, val income: Long, val gross: Long, val discount: Long,
    val refunds: Long, val expenses: Long, val net: Long, val newPatients: Int, val visits: Int, val patients: Int,
) {
    constructor(t: MoneyTotals, newPatients: Int, visits: Int, patients: Int) :
        this(t.payments, t.cash, t.card, t.transfer, t.income, t.gross, t.discount, t.refunds, t.expenses, t.net, newPatients, visits, patients)
}

data class DayResponse(val day: LocalDate, val cash: Long, val card: Long, val transfer: Long, val income: Long, val refunds: Long, val expenses: Long) {
    constructor(d: DayMoney) : this(d.day, d.cash, d.card, d.transfer, d.income, d.refunds, d.expenses)
}

data class DoctorPayResponse(val doctorId: UUID, val doctorName: String, val services: Int, val net: Long, val kind: PayKind?, val value: Long?, val earnings: Long)

data class ReportResponse(
    val from: LocalDate,
    val to: LocalDate,
    val totals: TotalsResponse,
    val days: List<DayResponse>,
    val services: List<ServiceIncome>,
    val doctors: List<DoctorPayResponse>,
    val agents: List<AgentReferral>,
)

data class PayRuleResponse(val staffId: UUID, val fullName: String, val kind: PayKind?, val value: Long?)

data class PayRuleRequest(val kind: PayKind?, val value: Long?)

/** The Admin's money control (`REPORTS_VIEW`); doctors' pay rules are changed with `PRICE_LIST_MANAGE`. */
@RestController
@RequestMapping("/api/v1/reports")
class ReportController(private val reports: ReportService, private val dashboards: DashboardService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun report(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
    ): ReportResponse {
        val r = reports.report(Period(from, to))
        return ReportResponse(
            from, to, TotalsResponse(r.summary.totals, r.summary.newPatients, r.summary.visits, r.summary.patients),
            r.days.map(::DayResponse), r.services,
            r.doctors.map { DoctorPayResponse(it.doctorId, it.doctorName, it.services, it.net, it.rule?.kind, it.rule?.value, it.earnings) },
            r.agents,
        )
    }

    /** The owner's dashboard (home page). */
    @GetMapping("/dashboard")
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun dashboard(): Dashboard = dashboards.dashboard()

    @GetMapping("/export")
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun export(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate,
        @RequestParam(defaultValue = "uz-Latn") lang: String,
    ): ResponseEntity<ByteArray> {
        val bytes = ReportWorkbook.build(reports.report(Period(from, to)), lang)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("hisobot-$from-$to.xlsx").build().toString())
            .body(bytes)
    }

    @GetMapping("/doctor-pay")
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun payRules(): List<PayRuleResponse> {
        val rules = reports.rules()
        return reports.payRules().map { (id, name) -> PayRuleResponse(id, name, rules[id]?.kind, rules[id]?.value) }
    }

    @PutMapping("/doctor-pay/{staffId}")
    @PreAuthorize(Permissions.HAS_PRICE_LIST_MANAGE)
    fun setRule(@PathVariable staffId: UUID, @RequestBody body: PayRuleRequest) {
        reports.setRule(staffId, body.kind, body.value)
    }

    @DeleteMapping("/doctor-pay/{staffId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_PRICE_LIST_MANAGE)
    fun removeRule(@PathVariable staffId: UUID) = reports.removeRule(staffId)
}
