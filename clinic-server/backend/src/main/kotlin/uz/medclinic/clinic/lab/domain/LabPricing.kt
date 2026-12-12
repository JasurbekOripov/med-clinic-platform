package uz.medclinic.clinic.lab.domain

import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.ValidationException
import java.util.UUID

/** How the lab sells a form (owner's decision, 2026-12-12: the lab chooses per form). */
enum class PriceMode {
    /** One service for the whole form ("Umumiy siydik tahlili"). */
    FORM,

    /** A service per priced row ("ALT", "AST") or heading (all rows under it, e.g. "TORCH"). */
    ROWS,
}

/** A form's name, rows and columns after cleaning and validation. */
data class ValidForm(val name: String, val rows: List<FormRow>, val columns: List<FormColumn>)

/**
 * One test the lab sells from a form: the row (or heading) it is priced on — null for the whole form —, the rows it
 * fills (null = every row), and the name and price the price list shows.
 */
data class PricedTest(val priceRow: UUID?, val rowIds: Set<UUID>?, val name: String, val price: Long)

/** A link that survives a change of the form's rows, with the name its service should now have. */
data class KeptLink(val link: ServiceLink, val name: String)

data class Resync(val kept: List<KeptLink>, val dropped: List<UUID>)

object PricePlan {
    /** Same upper bound as every price in the price list (catches a mistyped extra digit). */
    const val MAX_PRICE: Long = 1_000_000_000
    const val MAX_TESTS = 200

    /** The tests a form is sold as; throws with every problem at once (fields `formPrice`, `rowPrices.<rowId>`). */
    fun of(mode: PriceMode, form: ValidForm, formPrice: Long?, rowPrices: Map<UUID, Long>): List<PricedTest> {
        val errors = mutableListOf<FieldViolation>()
        fun price(field: String, p: Long?) {
            if (p == null) errors += FieldViolation(field, "validation.not_null")
            else if (p < 0 || p > MAX_PRICE) errors += FieldViolation(field, "validation.range", mapOf("min" to 0, "max" to MAX_PRICE))
        }
        val tests = when (mode) {
            PriceMode.FORM -> {
                price("formPrice", formPrice)
                listOf(PricedTest(null, null, form.name, formPrice ?: 0))
            }
            PriceMode.ROWS -> {
                if (rowPrices.size > MAX_TESTS) errors += FieldViolation("rowPrices", "validation.size", mapOf("max" to MAX_TESTS))
                // In the form's order, so the price list reads like the form.
                val byId = form.rows.associateBy { it.id }
                rowPrices.keys.filter { it !in byId }.forEach { errors += FieldViolation("rowPrices.$it", "lab.service_row_missing") }
                form.rows.filter { it.id in rowPrices }.mapNotNull { row ->
                    val at = "rowPrices.${row.id}"
                    price(at, rowPrices[row.id])
                    val filled = rowsOf(row.id, form.rows)
                    if (filled == null) {
                        errors += FieldViolation(at, "lab.header_empty")
                        null
                    } else {
                        PricedTest(row.id, filled, row.name, rowPrices[row.id] ?: 0)
                    }
                }
            }
        }
        // The price list holds one service per name in a category: "Leykotsitlar" twice would be one service.
        tests.groupBy { it.name.lowercase() }.values.filter { it.size > 1 }.flatten()
            .forEach { errors += FieldViolation("rowPrices.${it.priceRow}", "lab.price_name_twice") }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return tests
    }

    /**
     * The rows a test priced on [priceRow] fills: the row itself, or for a heading every value row under it up to the
     * next heading. Null when the row is gone or the heading has no rows under it.
     */
    fun rowsOf(priceRow: UUID, rows: List<FormRow>): Set<UUID>? {
        val at = rows.indexOfFirst { it.id == priceRow }
        if (at < 0) return null
        if (rows[at].kind != RowKind.HEADER) return setOf(priceRow)
        val under = rows.drop(at + 1).takeWhile { it.kind != RowKind.HEADER }.mapTo(mutableSetOf()) { it.id }
        return under.ifEmpty { null }
    }

    /**
     * Keeps a priced form's services in step with an edit of its rows or name: a renamed row renames its service, a
     * heading's service follows the rows now under it, and the service of a removed row is dropped (taken off sale).
     */
    fun resync(mode: PriceMode, form: ValidForm, links: List<ServiceLink>): Resync {
        val kept = mutableListOf<KeptLink>()
        val dropped = mutableListOf<UUID>()
        links.forEach { link ->
            val priceRow = link.priceRow
            when {
                mode == PriceMode.FORM && priceRow == null && link.rowIds == null && kept.isEmpty() -> kept += KeptLink(link, form.name)
                mode == PriceMode.ROWS && priceRow != null -> {
                    val filled = rowsOf(priceRow, form.rows)
                    if (filled == null) dropped += link.serviceId
                    else kept += KeptLink(link.copy(rowIds = filled), form.rows.first { it.id == priceRow }.name)
                }
                else -> dropped += link.serviceId
            }
        }
        return Resync(kept, dropped)
    }
}
