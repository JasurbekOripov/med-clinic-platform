package uz.medclinic.clinic.lab.domain

import java.util.UUID

/** A price-list service filled in with a form: [rowIds] are the rows it fills; null = every row (a panel like "UAK"). */
data class ServiceLink(
    val serviceId: UUID,
    val rowIds: Set<UUID>? = null,
    /** A priced form's test: the row or heading it is priced on (see [PricePlan]); null for hand-made links. */
    val priceRow: UUID? = null,
)

/** What one paid service adds to a result: its name for the work list and printout, and the rows it asks for. */
data class ResultItem(val visitItemId: UUID, val serviceName: String, val rowIds: Set<UUID>?)

object RowSelection {
    /**
     * The rows a result shows for the services it covers: every row when one of them takes the whole form; otherwise
     * the chosen rows in the form's order, each under the heading it stands under. When none of the chosen rows exists
     * in the form version (rows were removed since), every row is shown, so an ordered test is never lost.
     */
    fun visible(rows: List<FormRow>, items: List<ResultItem>): List<FormRow> {
        if (items.isEmpty() || items.any { it.rowIds == null }) return rows
        val wanted = items.flatMapTo(mutableSetOf()) { it.rowIds!! }
        val out = mutableListOf<FormRow>()
        var heading: FormRow? = null
        for (row in rows) {
            if (row.kind == RowKind.HEADER) {
                heading = row
            } else if (row.id in wanted) {
                heading?.let(out::add)
                heading = null
                out += row
            }
        }
        return out.ifEmpty { rows }
    }
}
