package uz.medclinic.clinic.reports.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.cashier.api.CashierReports
import uz.medclinic.clinic.cashier.api.DayMoney
import uz.medclinic.clinic.cashier.api.MoneyTotals
import uz.medclinic.clinic.cashier.api.ServiceIncome
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.patients.api.PatientQueries
import uz.medclinic.clinic.reports.domain.DoctorPayRule
import uz.medclinic.clinic.reports.domain.DoctorPayRuleRepository
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.clinic.visits.api.AgentReferral
import uz.medclinic.clinic.visits.api.VisitReports
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.ValidationException
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

data class Period(val from: LocalDate, val to: LocalDate) {
    init {
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) throw ValidationException("to", "validation.invalid")
    }

    val start get() = TashkentTime.startOfDay(from)
    val end get() = TashkentTime.endOfDayExclusive(to)
}

data class DoctorPayLine(val doctorId: UUID, val doctorName: String, val services: Int, val net: Long, val rule: DoctorPayRule?, val earnings: Long)

data class Summary(val totals: MoneyTotals, val newPatients: Int, val visits: Int, val patients: Int)

data class FullReport(
    val period: Period,
    val summary: Summary,
    val days: List<DayMoney>,
    val services: List<ServiceIncome>,
    val doctors: List<DoctorPayLine>,
    val agents: List<AgentReferral>,
)

@Service
class ReportService(
    private val money: CashierReports,
    private val visits: VisitReports,
    private val patients: PatientQueries,
    private val staff: StaffDirectory,
    private val rules: DoctorPayRuleRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun report(period: Period): FullReport {
        val s = period.start
        val e = period.end
        val visitStats = visits.stats(s, e)
        val ruleByDoctor = rules.findAll().associateBy { it.staffId }
        val doctors = money.byDoctor(s, e).map { d ->
            val rule = ruleByDoctor[d.doctorId]
            DoctorPayLine(d.doctorId, d.doctorName, d.count, d.net, rule, rule?.earnings(d.count, d.net) ?: 0)
        }
        return FullReport(
            period,
            Summary(money.totals(s, e), patients.countRegistered(s, e), visitStats.visits, visitStats.patients),
            money.byDay(s, e), money.byService(s, e), doctors, visits.agentReferrals(s, e),
        )
    }

    /** Doctors who can have a pay rule (staff allowed to write consultations) with their current rule. */
    @Transactional(readOnly = true)
    fun payRules(): List<Pair<UUID, String>> = staff.activeWith(Permission.CONSULTATION_WRITE).map { it.id to it.fullName }

    @Transactional(readOnly = true)
    fun rules(): Map<UUID, DoctorPayRule> = rules.findAll().associateBy { it.staffId }

    @Transactional
    fun setRule(staffId: UUID, kind: PayKind?, value: Long?) {
        if (staff.find(staffId) == null) throw ValidationException("staffId", "catalog.unknown_doctor")
        val (k, v) = DoctorPayRule.validated(kind, value)
        val before = rules.findAll().firstOrNull { it.staffId == staffId }
        rules.save(DoctorPayRule(staffId, k, v, clock.instant(), 0))
        audit.record(AuditEvent("doctor_pay_rule.saved", "doctor_pay_rule", staffId, before = before?.let { mapOf("kind" to it.kind, "value" to it.value) }, after = mapOf("kind" to k, "value" to v)))
    }

    @Transactional
    fun removeRule(staffId: UUID) {
        rules.delete(staffId)
        audit.record(AuditEvent("doctor_pay_rule.removed", "doctor_pay_rule", staffId))
    }
}
