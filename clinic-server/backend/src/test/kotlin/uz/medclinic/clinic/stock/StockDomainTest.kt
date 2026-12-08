package uz.medclinic.clinic.stock

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.stock.domain.MoveKind
import uz.medclinic.clinic.stock.domain.MoveRequest
import uz.medclinic.clinic.stock.domain.StockItem
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

class StockDomainTest {
    private fun fields(block: () -> Unit) =
        (runCatching(block).exceptionOrNull() as ValidationException).violations.map { it.field }

    @Test
    fun `a receipt needs no note, out and count do, and only a count may be zero`() {
        assertThat(MoveRequest.of(MoveKind.IN, 5, 100, null).note).isEmpty()
        assertThat(fields { MoveRequest.of(MoveKind.OUT, 0, null, " ") }).containsExactlyInAnyOrder("qty", "note")
        assertThat(MoveRequest.of(MoveKind.COUNT, 0, null, "Hisobdan chiqarildi").qty).isZero()
        assertThat(fields { MoveRequest.of(MoveKind.OUT, 1, 10, "x") }).containsExactly("unitPrice")
        assertThatThrownBy { MoveRequest.of(null, 1, null, "x") }.isInstanceOf(ValidationException::class.java)
    }

    @Test
    fun `an item is low only when active, with a minimum, at or below it`() {
        val now = Instant.EPOCH
        val item = StockItem(UUID.randomUUID(), "Bint", "dona", 10, 10, true, now, now, null, 0)
        assertThat(item.low).isTrue()
        assertThat(item.copy(balance = 11).low).isFalse()
        assertThat(item.copy(active = false).low).isFalse()
        assertThat(item.copy(minQty = 0, balance = 0).low).isFalse()
        assertThat(StockItem.validated("  Shprits   5 ml ", " dona ", null)).isEqualTo(Triple("Shprits 5 ml", "dona", 0L))
    }
}
