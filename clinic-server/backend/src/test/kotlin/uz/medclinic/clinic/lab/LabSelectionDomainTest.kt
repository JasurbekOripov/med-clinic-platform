package uz.medclinic.clinic.lab

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.lab.domain.FormRow
import uz.medclinic.clinic.lab.domain.LabTemplate
import uz.medclinic.clinic.lab.domain.ResultItem
import uz.medclinic.clinic.lab.domain.RowKind
import uz.medclinic.clinic.lab.domain.RowSelection
import uz.medclinic.clinic.lab.domain.ServiceLink
import uz.medclinic.platform.domain.ValidationException
import java.util.UUID

class LabSelectionDomainTest {
    private fun row(kind: RowKind, name: String) = FormRow(UUID.randomUUID(), kind, name, null)

    private val liver = row(RowKind.HEADER, "Jigar")
    private val alt = row(RowKind.NUMBER, "ALT")
    private val ast = row(RowKind.NUMBER, "AST")
    private val sugar = row(RowKind.HEADER, "Qand")
    private val glu = row(RowKind.NUMBER, "Glyukoza")
    private val form = listOf(liver, alt, ast, sugar, glu)

    private fun item(vararg rows: FormRow) = ResultItem(UUID.randomUUID(), "x", rows.mapTo(mutableSetOf()) { it.id })

    private val wholeForm = ResultItem(UUID.randomUUID(), "x", null)

    @Test
    fun `only the ordered rows are shown, each under its heading, in the form's order`() {
        assertThat(RowSelection.visible(form, listOf(item(glu), item(alt)))).containsExactly(liver, alt, sugar, glu)
        assertThat(RowSelection.visible(form, listOf(item(ast)))).containsExactly(liver, ast)
    }

    @Test
    fun `a whole-form service shows every row, and rows removed since never hide an ordered test`() {
        assertThat(RowSelection.visible(form, listOf(item(alt), wholeForm))).isEqualTo(form)
        val gone = ResultItem(UUID.randomUUID(), "x", setOf(UUID.randomUUID()))
        assertThat(RowSelection.visible(form, listOf(gone))).isEqualTo(form)
    }

    @Test
    fun `a service's rows must be value rows of the form, a service is linked once`() {
        val s = UUID.randomUUID()
        LabTemplate.checkLinks(listOf(ServiceLink(s, setOf(alt.id)), ServiceLink(UUID.randomUUID())), form)
        assertThatThrownBy { LabTemplate.checkLinks(listOf(ServiceLink(s, setOf(liver.id))), form) }
            .isInstanceOfSatisfying(ValidationException::class.java) { assertThat(it.violations.single().code).isEqualTo("lab.service_row_missing") }
        assertThatThrownBy { LabTemplate.checkLinks(listOf(ServiceLink(s, emptySet())), form) }
            .isInstanceOfSatisfying(ValidationException::class.java) { assertThat(it.violations.single().field).isEqualTo("services[0].rowIds") }
        assertThatThrownBy { LabTemplate.checkLinks(listOf(ServiceLink(s), ServiceLink(s)), form) }
            .isInstanceOfSatisfying(ValidationException::class.java) { assertThat(it.violations.single().code).isEqualTo("lab.service_twice") }
    }
}
