package uz.medclinic.clinic.inpatient

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import uz.medclinic.clinic.inpatient.domain.BedDays
import java.time.LocalDateTime
import java.time.ZoneId

class BedDaysTest {
    private val tashkent = ZoneId.of("Asia/Tashkent")

    @ParameterizedTest(name = "{0} → {1} = {2}")
    @CsvSource(
        // Owner's examples (bed-day changes at noon)
        "2026-11-27T09:00, 2026-11-28T11:00, 1",
        "2026-11-27T15:00, 2026-11-29T11:00, 2",
        "2026-11-27T15:00, 2026-11-27T18:00, 1",
        // Edges
        "2026-11-27T09:00, 2026-11-27T11:00, 1",
        "2026-11-27T09:00, 2026-11-28T12:00, 1",
        "2026-11-27T09:00, 2026-11-28T12:01, 2",
        "2026-11-27T12:00, 2026-12-04T12:00, 7",
        "2026-11-27T23:59, 2026-11-28T00:30, 1",
    )
    fun `bed-days follow the noon rule`(from: String, to: String, expected: Int) {
        val a = LocalDateTime.parse(from).atZone(tashkent).toInstant()
        val b = LocalDateTime.parse(to).atZone(tashkent).toInstant()
        assertThat(BedDays.count(a, b, tashkent)).isEqualTo(expected)
    }
}
