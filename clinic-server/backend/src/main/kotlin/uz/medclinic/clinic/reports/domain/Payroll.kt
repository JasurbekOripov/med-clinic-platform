package uz.medclinic.clinic.reports.domain

import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

const val MAX_SALARY_AMOUNT = 1_000_000_000L

/** Bonus adds to the month's pay; an advance (already paid out) and a fine are taken off. */
enum class AdjustmentKind(val sign: Int) { BONUS(1), ADVANCE(-1), FINE(-1) }

data class StaffSalary(val staffId: UUID, val monthly: Long, val updatedAt: Instant, val version: Int) {
    companion object {
        fun validatedMonthly(monthly: Long?): Long {
            if (monthly == null || monthly !in 0..MAX_SALARY_AMOUNT) {
                throw ValidationException("monthly", "validation.range", mapOf("min" to 0, "max" to MAX_SALARY_AMOUNT))
            }
            return monthly
        }
    }
}

data class SalaryAdjustment(
    val id: UUID,
    val staffId: UUID,
    val month: YearMonth,
    val kind: AdjustmentKind,
    val amount: Long,
    val note: String,
    val createdBy: UUID,
    val createdByName: String,
    val createdAt: Instant,
) {
    val signed: Long get() = kind.sign * amount

    companion object {
        /** Checks what the Admin typed; a fine or an advance must say why. */
        fun validated(kind: AdjustmentKind?, amount: Long?, note: String?): Triple<AdjustmentKind, Long, String> {
            val errors = mutableListOf<FieldViolation>()
            if (kind == null) errors += FieldViolation("kind", "validation.not_null")
            if (amount == null || amount !in 1..MAX_SALARY_AMOUNT) errors += FieldViolation("amount", "validation.range", mapOf("min" to 1, "max" to MAX_SALARY_AMOUNT))
            val clean = Text.clean(note)
            if (clean == null && kind != AdjustmentKind.BONUS) errors += FieldViolation("note", "validation.not_blank")
            if ((clean?.length ?: 0) > 300) errors += FieldViolation("note", "validation.size", mapOf("max" to 300))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return Triple(kind!!, amount!!, clean.orEmpty())
        }
    }
}

/**
 * One person's pay for a month: the fixed amount, plus their share of services (from their pay rule), plus bonuses,
 * minus advances and fines. A negative total (advances larger than the pay) is shown as it is, never hidden.
 */
data class PayslipLine(
    val staffId: UUID,
    val fullName: String,
    /** The agreed monthly amount. */
    val agreed: Long,
    val daysWorked: Int,
    val daysInMonth: Int,
    /** The agreed amount for the days worked: agreed × daysWorked ÷ daysInMonth, rounded to whole sum. */
    val monthly: Long,
    val services: Int,
    val servicesNet: Long,
    val rule: DoctorPayRule?,
    val share: Long,
    val bonus: Long,
    val advance: Long,
    val fine: Long,
    /** Paid bed-days of the stays this doctor sent in, what was paid for them, the inpatient rule and its earnings. */
    val inpatientDays: Int = 0,
    val inpatientNet: Long = 0,
    val inpatientRule: DoctorPayRule? = null,
    val inpatientShare: Long = 0,
) {
    val total: Long get() = monthly + share + inpatientShare + bonus - advance - fine

    companion object {
        fun of(
            staffId: UUID, fullName: String, agreed: Long, daysWorked: Int, daysInMonth: Int, services: Int, servicesNet: Long, rule: DoctorPayRule?,
            adjustments: List<SalaryAdjustment>, inpatient: InpatientEarnings = InpatientEarnings.NONE,
        ): PayslipLine {
            require(daysWorked in 0..daysInMonth) { "days worked out of range" }
            fun sum(kind: AdjustmentKind) = adjustments.filter { it.kind == kind }.sumOf { it.amount }
            val prorated = if (daysWorked == daysInMonth) agreed else (Math.multiplyExact(agreed, daysWorked.toLong()) * 2 + daysInMonth) / (2L * daysInMonth)
            return PayslipLine(
                staffId, fullName, agreed, daysWorked, daysInMonth, prorated, services, servicesNet, rule, rule?.earnings(services, servicesNet) ?: 0,
                sum(AdjustmentKind.BONUS), sum(AdjustmentKind.ADVANCE), sum(AdjustmentKind.FINE),
                inpatient.days, inpatient.net, inpatient.rule, inpatient.rule?.earnings(inpatient.days, inpatient.net) ?: 0,
            )
        }
    }
}

/** Paid bed-days of a doctor's stays in the month, what was paid for them, and the doctor's inpatient rule. */
data class InpatientEarnings(val days: Int, val net: Long, val rule: DoctorPayRule?) {
    companion object {
        val NONE = InpatientEarnings(0, 0, null)
    }
}

fun YearMonth.firstDay(): LocalDate = atDay(1)

/**
 * Calendar days of [month] inside the work periods (Tashkent dates, both ends included: the registration day and the
 * deactivation day count). An open period runs to the end of the month. Overlaps are counted once.
 */
fun daysWorked(month: YearMonth, periods: List<Pair<LocalDate, LocalDate?>>): Int {
    val days = sortedSetOf<LocalDate>()
    for ((from, to) in periods) {
        var d = maxOf(from, month.atDay(1))
        val last = minOf(to ?: month.atEndOfMonth(), month.atEndOfMonth())
        while (!d.isAfter(last)) {
            days += d
            d = d.plusDays(1)
        }
    }
    return days.size
}

interface PayrollRepository {
    fun salaries(): List<StaffSalary>
    fun saveSalary(salary: StaffSalary)
    fun adjustments(month: YearMonth): List<SalaryAdjustment>
    fun findAdjustment(id: UUID): SalaryAdjustment?
    fun insertAdjustment(adjustment: SalaryAdjustment)
    fun deleteAdjustment(id: UUID, at: Instant): Boolean
}
