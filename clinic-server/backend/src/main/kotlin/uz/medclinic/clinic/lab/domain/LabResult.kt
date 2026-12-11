package uz.medclinic.clinic.lab.domain

import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class ResultStatus { WAITING, DRAFT, READY }

/** One entered value; which field is used depends on the row kind. */
data class RowValue(val number: BigDecimal? = null, val choice: String? = null, val positive: Boolean? = null, val text: String? = null)

/** One job for the lab and one page for the patient: the services of a visit that use the same form. */
data class LabResult(
    val id: UUID,
    val visitId: UUID,
    val patientId: UUID,
    /** The paid services this result covers, in the order they were paid; never empty. */
    val items: List<ResultItem>,
    val templateId: UUID,
    /** Fixed when values are first saved; until then the form's current version is shown. */
    val templateVersionId: UUID?,
    val state: PhysioState,
    val customState: String?,
    val values: Map<UUID, RowValue>,
    val comment: String?,
    val status: ResultStatus,
    val enteredBy: UUID?,
    val readyBy: UUID?,
    val readyByName: String?,
    val readyAt: Instant?,
    val correctedAt: Instant?,
    val correctionReason: String?,
    /** When the sample was taken and by whom (nurse or lab); null = still to collect. */
    val collectedAt: Instant?,
    val collectedBy: UUID?,
    val collectedByName: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val version: Int,
) {
    init {
        require(items.isNotEmpty()) { "a result covers at least one service" }
    }

    /** "ALT, AST, Glyukoza": the services as the work list and the printout name them. */
    val serviceName: String get() = items.joinToString(", ") { it.serviceName }

    /**
     * Another paid service of the same visit and form joins this result while the lab is still on it. Once the form
     * version is fixed by a first save, only the same version can take it: rows of a newer one might not be there.
     */
    fun canTake(currentVersionId: UUID): Boolean =
        status != ResultStatus.READY && (templateVersionId == null || templateVersionId == currentVersionId)

    fun withItem(item: ResultItem, now: Instant): LabResult {
        if (status == ResultStatus.READY) throw DomainException("lab.result_ready")
        if (items.any { it.visitItemId == item.visitItemId }) return this
        return copy(items = items + item, updatedAt = now)
    }

    /** Values imply a sample: if nobody marked it collected, whoever enters the values took it. */
    fun saveDraft(entry: ResultEntry, versionId: UUID, by: UUID, byName: String, now: Instant): LabResult {
        if (status == ResultStatus.READY) throw DomainException("lab.result_ready")
        return withEntry(entry, versionId).collect(by, byName, now).copy(status = ResultStatus.DRAFT, enteredBy = by, updatedAt = now)
    }

    /** Marking twice keeps the first time and person. */
    fun collect(by: UUID, byName: String, now: Instant): LabResult {
        if (status == ResultStatus.READY) throw DomainException("lab.result_ready")
        if (collectedAt != null) return this
        return copy(collectedAt = now, collectedBy = by, collectedByName = byName, updatedAt = now)
    }

    /** A sample marked by mistake can be unmarked only while the lab has not started on it. */
    fun undoCollect(now: Instant): LabResult {
        if (status != ResultStatus.WAITING) throw DomainException("lab.sample_in_work", DomainException.Kind.CONFLICT)
        if (collectedAt == null) return this
        return copy(collectedAt = null, collectedBy = null, collectedByName = null, updatedAt = now)
    }

    fun ready(by: UUID, name: String, now: Instant): LabResult {
        when (status) {
            ResultStatus.READY -> throw DomainException("lab.result_ready")
            ResultStatus.WAITING -> throw DomainException("lab.result_empty")
            ResultStatus.DRAFT -> if (values.isEmpty()) throw DomainException("lab.result_empty")
        }
        return copy(status = ResultStatus.READY, readyBy = by, readyByName = name, readyAt = now, updatedAt = now)
    }

    /** After "ready" the result may already be printed: a correction needs a reason and is marked on the printout. */
    fun correct(entry: ResultEntry, reason: String?, now: Instant): LabResult {
        if (status != ResultStatus.READY) throw DomainException("lab.result_not_ready")
        val why = Text.clean(reason) ?: throw ValidationException("reason", "validation.not_blank")
        if (why.length > 500) throw ValidationException("reason", "validation.size", mapOf("max" to 500))
        if (entry.values.isEmpty()) throw DomainException("lab.result_empty")
        return withEntry(entry, templateVersionId!!).copy(correctedAt = now, correctionReason = why, updatedAt = now)
    }

    private fun withEntry(e: ResultEntry, versionId: UUID) =
        copy(templateVersionId = versionId, state = e.state, customState = e.customState, values = e.values, comment = e.comment)
}

/** What the lab worker enters, validated against the form's rows. */
data class ResultEntry(val state: PhysioState, val customState: String?, val values: Map<UUID, RowValue>, val comment: String?) {
    companion object {
        private val MAX_ABS = BigDecimal("1000000000")

        fun of(rows: List<FormRow>, state: PhysioState?, customState: String?, raw: Map<UUID, RowValue>, comment: String?): ResultEntry {
            val errors = mutableListOf<FieldViolation>()
            val byId = rows.associateBy { it.id }
            val cleanState = state ?: PhysioState.NONE
            val cleanCustom = Text.clean(customState)
            if (cleanState == PhysioState.CUSTOM && cleanCustom == null) errors += FieldViolation("customState", "validation.not_blank")
            val values = mutableMapOf<UUID, RowValue>()
            raw.forEach { (rowId, v) ->
                val row = byId[rowId]
                val at = "values.$rowId"
                if (row == null || row.kind == RowKind.HEADER) {
                    errors += FieldViolation(at, "lab.unknown_row")
                    return@forEach
                }
                when (row.kind) {
                    RowKind.NUMBER -> v.number?.let { n ->
                        if (n.abs() >= MAX_ABS || n.scale() > 6) errors += FieldViolation(at, "lab.value_invalid") else values[rowId] = RowValue(number = n)
                    }
                    RowKind.CHOICE -> Text.clean(v.choice)?.let { c ->
                        if (row.options.none { it.label == c }) errors += FieldViolation(at, "lab.value_invalid") else values[rowId] = RowValue(choice = c)
                    }
                    RowKind.POS_NEG -> v.positive?.let { values[rowId] = RowValue(positive = it) }
                    RowKind.TEXT -> Text.cleanMultiline(v.text)?.let { t ->
                        if (t.length > 2000) errors += FieldViolation(at, "validation.size", mapOf("max" to 2000)) else values[rowId] = RowValue(text = t)
                    }
                    RowKind.HEADER -> Unit
                }
            }
            val cleanComment = Text.cleanMultiline(comment)
            if (cleanComment != null && cleanComment.length > 2000) errors += FieldViolation("comment", "validation.size", mapOf("max" to 2000))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return ResultEntry(cleanState, if (cleanState == PhysioState.CUSTOM) cleanCustom else null, values, cleanComment)
        }
    }
}

interface LabResultRepository {
    fun insert(result: LabResult)
    fun findById(id: UUID): LabResult?

    /** Saves the result and adds items it does not have yet; bumps the version (an open entry screen must reload). */
    fun update(result: LabResult): LabResult

    /** True when this paid service already has a result (events may repeat: allowed, then paid). */
    fun covers(visitItemId: UUID): Boolean

    /** Results of this visit and form the lab has not finished, locked for adding a service. */
    fun lockOpen(visitId: UUID, templateId: UUID): List<LabResult>

    /** Not yet ready (any day) plus everything created on [day]. */
    fun workList(dayStart: Instant, dayEnd: Instant): List<LabResult>

    /** Samples still to take (any day, not ready) plus those taken in the given period. */
    fun collection(dayStart: Instant, dayEnd: Instant): List<LabResult>
    fun findByPatient(patientId: UUID, readyOnly: Boolean): List<LabResult>
}
