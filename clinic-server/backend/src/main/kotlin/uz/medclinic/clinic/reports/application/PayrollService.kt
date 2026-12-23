package uz.medclinic.clinic.reports.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.cashier.api.CashierReports
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.inpatient.api.InpatientQueries
import uz.medclinic.clinic.reports.domain.AdjustmentKind
import uz.medclinic.clinic.reports.domain.DoctorPayRule
import uz.medclinic.clinic.reports.domain.DoctorPayRuleRepository
import uz.medclinic.clinic.reports.domain.InpatientEarnings
import uz.medclinic.clinic.reports.domain.InpatientPayRuleRepository
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.reports.domain.PayrollRepository
import uz.medclinic.clinic.reports.domain.PayslipLine
import uz.medclinic.clinic.reports.domain.SalaryAdjustment
import uz.medclinic.clinic.reports.domain.StaffSalary
import uz.medclinic.clinic.reports.domain.daysWorked
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.YearMonth
import java.util.UUID

data class PayrollSheet(val month: YearMonth, val lines: List<PayslipLine>, val adjustments: List<SalaryAdjustment>, val editable: Boolean)

/**
 * Monthly salary: everyone has an agreed monthly amount (the default way of paying), paid for the days worked; a share of their services can be
 * added on top, as a percentage or a sum per service (the same pay rule the doctors' report uses). Bonuses, advances and
 * fines are entered per month. Only the current and the previous month can be changed; older months are history.
 */
@Service
class PayrollService(
    private val payroll: PayrollRepository,
    private val rules: DoctorPayRuleRepository,
    private val inpatientRules: InpatientPayRuleRepository,
    private val money: CashierReports,
    private val inpatient: InpatientQueries,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun sheet(month: YearMonth): PayrollSheet {
        checkMonth(month)
        val from = TashkentTime.startOfDay(month.atDay(1))
        val to = TashkentTime.endOfDayExclusive(month.atEndOfMonth())
        val income = money.byDoctor(from, to).associateBy { it.doctorId }
        val salaries = payroll.salaries().associateBy { it.staffId }
        val ruleBy = rules.findAll().associateBy { it.staffId }
        val inpatientRuleBy = inpatientRules.findAll().associateBy { it.staffId }
        // Bed-days of the stays each doctor sent in, paid in this month and not refunded (owner, 2026-12-23).
        val bedDays = inpatient.bedDaysByDoctor()
        val paid = money.paidItems(from, to, bedDays.flatMap { it.itemIds })
        val inpatientBy = bedDays.associate { d ->
            val amounts = d.itemIds.mapNotNull { paid[it] }
            d.doctorId to InpatientEarnings(amounts.size, amounts.sum(), inpatientRuleBy[d.doctorId])
        }.filterValues { it.days > 0 }
        val adjustments = payroll.adjustments(month)
        val byStaff = adjustments.groupBy { it.staffId }
        // Pay runs from the registration day; deactivation stops it, re-activation starts a new period.
        val periods = staff.employment(from, to).groupBy({ it.staffId }) { TashkentTime.dateOf(it.from) to it.to?.let(TashkentTime::dateOf) }
        // Everyone who worked in this month, plus anyone else who still has money in it.
        val names = staff.active().associate { it.id to it.fullName }.filterKeys { it in periods }.toMutableMap()
        (periods.keys + income.keys + inpatientBy.keys + byStaff.keys).filter { it !in names }.forEach { id -> names[id] = staff.find(id)?.fullName ?: income[id]?.doctorName ?: "—" }
        val daysInMonth = month.lengthOfMonth()
        val lines = names.map { (id, name) ->
            val i = income[id]
            PayslipLine.of(
                id, name, salaries[id]?.monthly ?: 0, daysWorked(month, periods[id].orEmpty()), daysInMonth, i?.count ?: 0, i?.net ?: 0, ruleBy[id],
                byStaff[id].orEmpty(), inpatientBy[id] ?: InpatientEarnings(0, 0, inpatientRuleBy[id]),
            )
        }.sortedWith(compareBy({ it.fullName.lowercase() }, { it.staffId }))
        return PayrollSheet(month, lines, adjustments, isEditable(month))
    }

    /**
     * The fixed amount, optionally a share of services, and optionally the inpatient pay for the stays the person sent in;
     * a null kind removes that share.
     */
    @Transactional
    fun setPay(staffId: UUID, monthly: Long?, shareKind: PayKind?, shareValue: Long?, inpatientKind: PayKind? = null, inpatientValue: Long? = null) {
        if (staff.find(staffId) == null) throw ValidationException("staffId", "salary.unknown_staff")
        val amount = StaffSalary.validatedMonthly(monthly)
        val now = clock.instant()
        val beforeSalary = payroll.salaries().firstOrNull { it.staffId == staffId }
        val beforeRule = rules.findAll().firstOrNull { it.staffId == staffId }
        val beforeInpatient = inpatientRules.findAll().firstOrNull { it.staffId == staffId }
        payroll.saveSalary(StaffSalary(staffId, amount, now, 0))
        val rule = shareKind?.let { DoctorPayRule.validated(it, shareValue) }
        if (rule == null) rules.delete(staffId) else rules.save(DoctorPayRule(staffId, rule.first, rule.second, now, 0))
        val inpatientRule = inpatientKind?.let {
            try {
                DoctorPayRule.validated(it, inpatientValue)
            } catch (e: ValidationException) {
                throw ValidationException(e.violations.map { v -> v.copy(field = if (v.field == "value") "inpatientValue" else "inpatientKind") })
            }
        }
        if (inpatientRule == null) inpatientRules.delete(staffId) else inpatientRules.save(DoctorPayRule(staffId, inpatientRule.first, inpatientRule.second, now, 0))
        audit.record(
            AuditEvent(
                "salary.updated", "staff_salary", staffId,
                before = mapOf(
                    "monthly" to beforeSalary?.monthly, "shareKind" to beforeRule?.kind, "shareValue" to beforeRule?.value,
                    "inpatientKind" to beforeInpatient?.kind, "inpatientValue" to beforeInpatient?.value,
                ),
                after = mapOf(
                    "monthly" to amount, "shareKind" to rule?.first, "shareValue" to rule?.second,
                    "inpatientKind" to inpatientRule?.first, "inpatientValue" to inpatientRule?.second,
                ),
            ),
        )
    }

    @Transactional
    fun addAdjustment(staffId: UUID, month: YearMonth, kind: AdjustmentKind?, amount: Long?, note: String?): SalaryAdjustment {
        checkEditable(month)
        if (staff.find(staffId) == null) throw ValidationException("staffId", "salary.unknown_staff")
        val (k, a, n) = SalaryAdjustment.validated(kind, amount, note)
        val by = CurrentActor.staffId()
        val adjustment = SalaryAdjustment(Ids.newId(), staffId, month, k, a, n, by, staff.find(by)?.fullName ?: "", clock.instant())
        payroll.insertAdjustment(adjustment)
        audit.record(AuditEvent("salary.adjustment_added", "salary_adjustment", adjustment.id, after = adjustment))
        return adjustment
    }

    @Transactional
    fun removeAdjustment(id: UUID) {
        val adjustment = payroll.findAdjustment(id) ?: throw NotFoundException("salary_adjustment", id)
        checkEditable(adjustment.month)
        payroll.deleteAdjustment(id, clock.instant())
        audit.record(AuditEvent("salary.adjustment_removed", "salary_adjustment", id, before = adjustment))
    }

    fun currentMonth(): YearMonth = YearMonth.from(TashkentTime.dateOf(clock.instant()))

    private fun isEditable(month: YearMonth): Boolean = month == currentMonth() || month == currentMonth().minusMonths(1)

    private fun checkMonth(month: YearMonth) {
        if (month.isAfter(currentMonth()) || month.isBefore(YearMonth.of(2020, 1))) throw ValidationException("month", "validation.invalid")
    }

    private fun checkEditable(month: YearMonth) {
        checkMonth(month)
        if (!isEditable(month)) throw DomainException("salary.month_closed")
    }
}
