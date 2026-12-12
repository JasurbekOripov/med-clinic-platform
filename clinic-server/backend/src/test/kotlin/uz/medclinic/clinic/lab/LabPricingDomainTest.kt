package uz.medclinic.clinic.lab

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.lab.domain.FormColumn
import uz.medclinic.clinic.lab.domain.FormRow
import uz.medclinic.clinic.lab.domain.FormValidator
import uz.medclinic.clinic.lab.domain.LabTemplate
import uz.medclinic.clinic.lab.domain.PhysioState
import uz.medclinic.clinic.lab.domain.PriceMode
import uz.medclinic.clinic.lab.domain.PricePlan
import uz.medclinic.clinic.lab.domain.ResultEntry
import uz.medclinic.clinic.lab.domain.RowKind
import uz.medclinic.clinic.lab.domain.RowValue
import uz.medclinic.clinic.lab.domain.ServiceLink
import uz.medclinic.clinic.lab.domain.ValidForm
import uz.medclinic.platform.domain.ValidationException
import java.util.UUID

/** Prices and names below are arbitrary test values. */
class LabPricingDomainTest {
    private val torch = FormRow(UUID.randomUUID(), RowKind.HEADER, "TORCH")
    private val toxoG = FormRow(UUID.randomUUID(), RowKind.TEXT, "TOXO IgG")
    private val toxoM = FormRow(UUID.randomUUID(), RowKind.TEXT, "TOXO IgM")
    private val other = FormRow(UUID.randomUUID(), RowKind.HEADER, "Boshqa")
    private val alt = FormRow(UUID.randomUUID(), RowKind.TEXT, "ALT")
    private val form = ValidForm("IFA", listOf(torch, toxoG, toxoM, other, alt), emptyList())

    @Test
    fun `whole form is one test named like the form`() {
        assertThat(PricePlan.of(PriceMode.FORM, form, 50_000, emptyMap()).map { Triple(it.priceRow, it.rowIds, it.name) })
            .containsExactly(Triple(null, null, "IFA"))
    }

    @Test
    fun `a heading sells the rows under it and a row sells itself, in the form's order`() {
        val tests = PricePlan.of(PriceMode.ROWS, form, null, mapOf(alt.id to 10, torch.id to 20))
        assertThat(tests.map { it.name to it.rowIds }).containsExactly("TORCH" to setOf(toxoG.id, toxoM.id), "ALT" to setOf(alt.id))
    }

    @Test
    fun `bad prices are reported per field`() {
        assertThatThrownBy { PricePlan.of(PriceMode.FORM, form, null, emptyMap()) }
            .isInstanceOfSatisfying(ValidationException::class.java) { e -> assertThat(e.violations.map { it.field }).containsExactly("formPrice") }
        val unknown = UUID.randomUUID()
        assertThatThrownBy { PricePlan.of(PriceMode.ROWS, form, null, mapOf(other.id to 5, alt.id to -1, unknown to 5)) }
            .isInstanceOfSatisfying(ValidationException::class.java) { e ->
                assertThat(e.violations.map { it.field to it.code }).containsExactlyInAnyOrder(
                    "rowPrices.$unknown" to "lab.service_row_missing",
                    "rowPrices.${alt.id}" to "validation.range",
                )
            }
    }

    @Test
    fun `a heading with no rows under it cannot be sold, nor two tests of one name`() {
        val empty = FormRow(UUID.randomUUID(), RowKind.HEADER, "Bo'sh")
        val twin = FormRow(UUID.randomUUID(), RowKind.TEXT, "alt")
        val f = form.copy(rows = form.rows + twin + empty)
        assertThatThrownBy { PricePlan.of(PriceMode.ROWS, f, null, mapOf(empty.id to 1, alt.id to 1, twin.id to 1)) }
            .isInstanceOfSatisfying(ValidationException::class.java) { e ->
                assertThat(e.violations.map { it.code }).containsExactlyInAnyOrder("lab.header_empty", "lab.price_name_twice", "lab.price_name_twice")
            }
    }

    @Test
    fun `an edit renames kept services, follows the heading and drops removed rows`() {
        val links = listOf(
            ServiceLink(UUID.randomUUID(), setOf(toxoG.id, toxoM.id), torch.id),
            ServiceLink(UUID.randomUUID(), setOf(alt.id), alt.id),
            ServiceLink(UUID.randomUUID(), null, null),
        )
        val edited = form.copy(rows = listOf(torch.copy(name = "TORCH IFA"), toxoG, other))
        val plan = PricePlan.resync(PriceMode.ROWS, edited, links)
        assertThat(plan.kept.map { it.name to it.link.rowIds }).containsExactly("TORCH IFA" to setOf(toxoG.id))
        assertThat(plan.dropped).containsExactly(links[1].serviceId, links[2].serviceId)

        val whole = PricePlan.resync(PriceMode.FORM, edited.copy(name = "IFA 2"), listOf(links[2]))
        assertThat(whole.kept.map { it.name }).containsExactly("IFA 2")
    }

    @Test
    fun `a form with columns holds text rows and keeps a norm per known column`() {
        val uretra = FormColumn(UUID.randomUUID(), " Uretra ")
        val vagina = FormColumn(UUID.randomUUID(), "Vagina")
        val row = FormRow(UUID.randomUUID(), RowKind.TEXT, "Leykotsitlar", normalText = "x", columnNorms = mapOf(uretra.id to " 0-5 ", vagina.id to " "), defaultText = " abs ")
        val valid = LabTemplate.validated("Mazok", listOf(row), listOf(uretra, vagina))
        assertThat(valid.columns.map { it.name }).containsExactly("Uretra", "Vagina")
        assertThat(valid.rows.single().columnNorms).isEqualTo(mapOf(uretra.id to "0-5"))
        assertThat(valid.rows.single().normalText).isNull()
        assertThat(valid.rows.single().defaultText).isEqualTo("abs")

        val number = FormRow(UUID.randomUUID(), RowKind.NUMBER, "pH", columnNorms = mapOf(UUID.randomUUID() to "x"))
        assertThat(FormValidator.validate(listOf(number), listOf(uretra)).map { it.field to it.code }).containsExactlyInAnyOrder(
            "columns" to "lab.columns_count",
            "rows[0].kind" to "lab.columns_text_only",
            "rows[0].columnNorms" to "lab.unknown_column",
        )
    }

    @Test
    fun `values of a form with columns are cells of known columns`() {
        val a = FormColumn(UUID.randomUUID(), "I")
        val b = FormColumn(UUID.randomUUID(), "II")
        val row = FormRow(UUID.randomUUID(), RowKind.TEXT, "Epiteliy")
        val entry = ResultEntry.of(listOf(row), PhysioState.NONE, null, mapOf(row.id to RowValue(cells = mapOf(a.id to " 2-3 ", b.id to ""))), null, listOf(a, b))
        assertThat(entry.values[row.id]).isEqualTo(RowValue(cells = mapOf(a.id to "2-3")))
        assertThatThrownBy { ResultEntry.of(listOf(row), null, null, mapOf(row.id to RowValue(cells = mapOf(UUID.randomUUID() to "1"))), null, listOf(a, b)) }
            .isInstanceOf(ValidationException::class.java)
    }
}
