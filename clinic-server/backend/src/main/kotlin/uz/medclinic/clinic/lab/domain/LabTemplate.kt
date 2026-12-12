package uz.medclinic.clinic.lab.domain

import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

data class LabTemplate(
    val id: UUID,
    val name: String,
    /** The lab section that runs this test (IXLA, IFA...); null = not assigned. */
    val sectionId: UUID?,
    /** The tube (or container) the sample goes into; null = not set, collected without a tube group. */
    val tubeTypeId: UUID?,
    /** Price-list services filled in with this form, each with the rows it fills (null = the whole form). */
    val services: List<ServiceLink>,
    val rows: List<FormRow>,
    /** Result columns of a multi-column form; empty = one value per row. Part of the version, like the rows. */
    val columns: List<FormColumn>,
    /**
     * How the lab prices this form (null: services are linked by hand from the price list). FORM: one service for the
     * whole form; ROWS: a service per priced row or heading. The lab's services are made and kept in step here.
     */
    val priceMode: PriceMode?,
    /** Number of the current rows version (1, 2, ...); results reference a specific version. */
    val versionNo: Int,
    /** Id of the current version row. */
    val versionId: UUID,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    val serviceIds: Set<UUID> get() = services.mapTo(mutableSetOf()) { it.serviceId }

    fun linkOf(serviceId: UUID): ServiceLink? = services.firstOrNull { it.serviceId == serviceId }

    companion object {
        /**
         * A service may fill only some rows (ALT → the ALT row of "Biokimyo"); those rows must exist and hold values.
         * Errors point at `services[i].rowIds` so the editor can show them next to the service.
         */
        fun checkLinks(links: List<ServiceLink>, rows: List<FormRow>) {
            val valueRows = rows.filter { it.kind != RowKind.HEADER }.mapTo(mutableSetOf()) { it.id }
            val errors = mutableListOf<FieldViolation>()
            if (links.map { it.serviceId }.toSet().size != links.size) errors += FieldViolation("services", "lab.service_twice")
            links.forEachIndexed { i, link ->
                val chosen = link.rowIds ?: return@forEachIndexed
                if (chosen.isEmpty()) errors += FieldViolation("services[$i].rowIds", "validation.not_empty")
                else if (!valueRows.containsAll(chosen)) errors += FieldViolation("services[$i].rowIds", "lab.service_row_missing")
            }
            if (errors.isNotEmpty()) throw ValidationException(errors)
        }

        /** Cleans names and validates the whole form; throws with every problem at once. */
        fun validated(name: String?, rows: List<FormRow>, columns: List<FormColumn> = emptyList()): ValidForm {
            val errors = mutableListOf<FieldViolation>()
            val cleanName = Text.clean(name)
            if (cleanName == null) errors += FieldViolation("name", "validation.not_blank")
            else if (cleanName.length > 200) errors += FieldViolation("name", "validation.size", mapOf("max" to 200))
            val cleanColumns = columns.map { it.copy(name = Text.clean(it.name) ?: "") }
            val cleanRows = rows.map { r ->
                r.copy(
                    // A norm per column only in a form with columns and only for text rows; empty norms are dropped.
                    columnNorms = if (columns.isEmpty() || r.kind != RowKind.TEXT) emptyMap()
                    else r.columnNorms.mapNotNull { (k, v) -> Text.clean(v)?.let { k to it } }.toMap(),
                    name = Text.clean(r.name) ?: "",
                    unit = Text.clean(r.unit),
                    // Only a text row has a written normal result; numbers use ranges, lists mark normal answers.
                    normalText = if (r.kind == RowKind.TEXT && columns.isEmpty()) Text.clean(r.normalText) else null,
                    defaultText = if (r.kind == RowKind.TEXT) Text.clean(r.defaultText) else null,
                    options = r.options.map { it.copy(label = Text.clean(it.label) ?: "") },
                    ranges = r.ranges.map { it.copy(customState = Text.clean(it.customState), text = Text.clean(it.text)) },
                )
            }
            errors += FormValidator.validate(cleanRows, cleanColumns)
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return ValidForm(cleanName!!, cleanRows, cleanColumns)
        }
    }
}

interface LabTemplateRepository {
    fun insert(template: LabTemplate)
    fun findById(id: UUID): LabTemplate?
    fun findAll(): List<LabTemplate>

    /** Saves name, services and active flag; when [newRows] is true also stores a new rows version. */
    fun update(template: LabTemplate, newRows: Boolean, by: UUID?): LabTemplate

    /** Rows and columns of a specific (possibly older) version, for results entered with it. */
    fun formOfVersion(versionId: UUID): FormVersion?
}
