package uz.medclinic.clinic.reports

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.reports.domain.AdjustmentKind
import uz.medclinic.clinic.reports.domain.DoctorPayRule
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.reports.domain.PayslipLine
import uz.medclinic.clinic.reports.domain.SalaryAdjustment
import uz.medclinic.clinic.reports.domain.daysWorked
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

class PayrollDomainTest {
    private val id = UUID.randomUUID()

    private fun adj(kind: AdjustmentKind, amount: Long) =
        SalaryAdjustment(UUID.randomUUID(), id, YearMonth.of(2026, 11), kind, amount, "x", id, "Admin", Instant.EPOCH)

    @Test
    fun `fixed only by default, share by rule, advances can make the total negative`() {
        assertThat(PayslipLine.of(id, "A", 3_000_000, 30, 30, 10, 1_000_000, null, emptyList()).total).isEqualTo(3_000_000)
        val perService = DoctorPayRule(id, PayKind.FIXED, 20_000, Instant.EPOCH, 0)
        assertThat(PayslipLine.of(id, "A", 0, 30, 30, 10, 1_000_000, perService, emptyList()).share).isEqualTo(200_000)
        val line = PayslipLine.of(id, "A", 1_000_000, 31, 31, 0, 0, null, listOf(adj(AdjustmentKind.ADVANCE, 1_500_000), adj(AdjustmentKind.BONUS, 100_000)))
        assertThat(line.total).isEqualTo(-400_000)
    }

    @Test
    fun `days worked count both ends, run open periods to the month end, and prorate half up`() {
        val nov = YearMonth.of(2026, 11)
        fun d(day: Int) = LocalDate.of(2026, 11, day)
        assertThat(daysWorked(nov, listOf(d(21) to null))).isEqualTo(10)
        assertThat(daysWorked(nov, listOf(LocalDate.of(2026, 10, 3) to d(1)))).isEqualTo(1)
        assertThat(daysWorked(nov, listOf(d(1) to d(10), d(10) to null))).isEqualTo(30)
        assertThat(daysWorked(nov, listOf(LocalDate.of(2026, 12, 1) to null))).isZero()
        // 1 000 000 × 1 / 30 = 33 333.33 → 33 333; × 2 / 30 = 66 666.67 → 66 667.
        assertThat(PayslipLine.of(id, "A", 1_000_000, 1, 30, 0, 0, null, emptyList()).monthly).isEqualTo(33_333)
        assertThat(PayslipLine.of(id, "A", 1_000_000, 2, 30, 0, 0, null, emptyList()).monthly).isEqualTo(66_667)
    }

    @Test
    fun `a bonus needs no note, advances and fines do`() {
        assertThat(SalaryAdjustment.validated(AdjustmentKind.BONUS, 1, null).third).isEmpty()
        assertThatThrownBy { SalaryAdjustment.validated(AdjustmentKind.ADVANCE, 0, " ") }.isInstanceOf(ValidationException::class.java)
            .satisfies({ e -> assertThat((e as ValidationException).violations.map { it.field }).containsExactlyInAnyOrder("amount", "note") })
    }
}
