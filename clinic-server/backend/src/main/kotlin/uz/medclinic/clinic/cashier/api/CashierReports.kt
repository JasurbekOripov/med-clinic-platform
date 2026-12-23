package uz.medclinic.clinic.cashier.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Money of one day (Tashkent date). Refunds are cash paid back that day; expenses are cash paid out. */
data class DayMoney(val day: LocalDate, val cash: Long, val card: Long, val transfer: Long, val refunds: Long, val expenses: Long) {
    val income: Long get() = cash + card + transfer
}

/** One service's income in a period: what the price list says (gross), discounts, and what was actually paid (net). */
data class ServiceIncome(val serviceId: UUID?, val serviceName: String, val groupName: String?, val count: Int, val gross: Long, val discount: Long, val net: Long)

/** Paid, not refunded services performed by one doctor. */
data class DoctorIncome(val doctorId: UUID, val doctorName: String, val count: Int, val net: Long)

data class MoneyTotals(
    val payments: Int,
    val cash: Long,
    val card: Long,
    val transfer: Long,
    val gross: Long,
    val discount: Long,
    val refunds: Long,
    val expenses: Long,
) {
    val income: Long get() = cash + card + transfer

    /** Cash that stayed in the clinic: all income minus cash refunds and cash expenses. */
    val net: Long get() = income - refunds - expenses
}

/** Read-only money reports over the cashier's own records; [from] inclusive, [to] exclusive. */
interface CashierReports {
    fun totals(from: Instant, to: Instant): MoneyTotals
    fun byDay(from: Instant, to: Instant): List<DayMoney>
    fun byService(from: Instant, to: Instant): List<ServiceIncome>
    fun byDoctor(from: Instant, to: Instant): List<DoctorIncome>

    /** What was paid for each of [itemIds] (visit item ids) in the period, leaving out services refunded later. */
    fun paidItems(from: Instant, to: Instant, itemIds: Collection<UUID>): Map<UUID, Long>
}
