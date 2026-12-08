package uz.medclinic.clinic.reports.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.cashier.api.CashierReports
import uz.medclinic.clinic.cashier.api.MoneyTotals
import uz.medclinic.clinic.inpatient.api.BedOccupancy
import uz.medclinic.clinic.inpatient.api.InpatientQueries
import uz.medclinic.clinic.operations.api.OperationCounts
import uz.medclinic.clinic.operations.api.OperationQueries
import uz.medclinic.common.TashkentTime
import java.time.Clock
import java.time.LocalDate

data class DayIncome(val day: LocalDate, val income: Long)

data class RankedLine(val name: String, val count: Int, val amount: Long)

/** The owner's first screen: today against yesterday, the month so far, who and what earns, beds and operations. */
data class Dashboard(
    val today: LocalDate,
    val todayTotals: MoneyTotals,
    val yesterdayIncome: Long,
    val todayVisits: Int,
    val todayNewPatients: Int,
    val monthTotals: MoneyTotals,
    val monthVisits: Int,
    val last30Days: List<DayIncome>,
    val topDoctors: List<RankedLine>,
    val topServices: List<RankedLine>,
    val beds: BedOccupancy,
    val operations: OperationCounts,
)

@Service
class DashboardService(
    private val reports: ReportService,
    private val money: CashierReports,
    private val inpatient: InpatientQueries,
    private val operations: OperationQueries,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun dashboard(): Dashboard {
        val today = TashkentTime.dateOf(clock.instant())
        val todayReport = reports.report(Period(today, today))
        val month = reports.report(Period(today.withDayOfMonth(1), today))
        val yesterday = today.minusDays(1)
        val from30 = today.minusDays(29)
        val byDay = money.byDay(TashkentTime.startOfDay(from30), TashkentTime.endOfDayExclusive(today)).associateBy { it.day }
        return Dashboard(
            today = today,
            todayTotals = todayReport.summary.totals,
            yesterdayIncome = money.totals(TashkentTime.startOfDay(yesterday), TashkentTime.endOfDayExclusive(yesterday)).income,
            todayVisits = todayReport.summary.visits,
            todayNewPatients = todayReport.summary.newPatients,
            monthTotals = month.summary.totals,
            monthVisits = month.summary.visits,
            // Every day of the 30, zero when nothing was paid, so the chart has no gaps.
            last30Days = (0L..29L).map { from30.plusDays(it) }.map { d -> DayIncome(d, byDay[d]?.let { it.cash + it.card + it.transfer } ?: 0) },
            topDoctors = month.doctors.sortedByDescending { it.net }.take(5).map { RankedLine(it.doctorName, it.services, it.net) },
            topServices = month.services.sortedByDescending { it.net }.take(5).map { RankedLine(it.serviceName, it.count, it.net) },
            beds = inpatient.occupancy(),
            operations = operations.countsOn(today),
        )
    }
}
