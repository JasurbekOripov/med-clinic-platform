package uz.medclinic.clinic.reports

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.reports.domain.AdjustmentKind
import uz.medclinic.clinic.reports.domain.DoctorPayRule
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.reports.domain.PayslipLine
import uz.medclinic.clinic.reports.domain.SalaryAdjustment
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.time.YearMonth
import java.util.UUID

class PayrollDomainTest {
    private val id = UUID.randomUUID()

    private fun adj(kind: AdjustmentKind, amount: Long) =
        SalaryAdjustment(UUID.randomUUID(), id, YearMonth.of(2026, 11), kind, amount, "x", id, "Admin", Instant.EPOCH)

    @Test
    fun `fixed only by default, share by rule, advances can make the total negative`() {
        assertThat(PayslipLine.of(id, "A", 3_000_000, 10, 1_000_000, null, emptyList()).total).isEqualTo(3_000_000)
        val perService = DoctorPayRule(id, PayKind.FIXED, 20_000, Instant.EPOCH, 0)
        assertThat(PayslipLine.of(id, "A", 0, 10, 1_000_000, perService, emptyList()).share).isEqualTo(200_000)
        val line = PayslipLine.of(id, "A", 1_000_000, 0, 0, null, listOf(adj(AdjustmentKind.ADVANCE, 1_500_000), adj(AdjustmentKind.BONUS, 100_000)))
        assertThat(line.total).isEqualTo(-400_000)
    }

    @Test
    fun `a bonus needs no note, advances and fines do`() {
        assertThat(SalaryAdjustment.validated(AdjustmentKind.BONUS, 1, null).third).isEmpty()
        assertThatThrownBy { SalaryAdjustment.validated(AdjustmentKind.ADVANCE, 0, " ") }.isInstanceOf(ValidationException::class.java)
            .satisfies({ e -> assertThat((e as ValidationException).violations.map { it.field }).containsExactlyInAnyOrder("amount", "note") })
    }
}
