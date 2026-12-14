package uz.medclinic.clinic.stock.domain

import uz.medclinic.platform.domain.FieldViolation
import uz.medclinic.platform.domain.Text
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** In from a supplier, out to a room or person, or a count that sets the real balance. */
enum class MoveKind { IN, OUT, COUNT }

const val MAX_QTY = 10_000_000L

data class StockItem(
    val id: UUID,
    val name: String,
    val unit: String,
    val minQty: Long,
    val balance: Long,
    val active: Boolean,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deletedAt: Instant?,
    val version: Int,
) {
    val low: Boolean get() = active && balance <= minQty && minQty > 0

    companion object {
        fun validated(name: String?, unit: String?, minQty: Long?): Triple<String, String, Long> {
            val errors = mutableListOf<FieldViolation>()
            val cleanName = Text.clean(name)
            if (cleanName == null) errors += FieldViolation("name", "validation.not_blank")
            else if (cleanName.length > 200) errors += FieldViolation("name", "validation.size", mapOf("max" to 200))
            val cleanUnit = Text.clean(unit)
            if (cleanUnit == null) errors += FieldViolation("unit", "validation.not_blank")
            else if (cleanUnit.length > 20) errors += FieldViolation("unit", "validation.size", mapOf("max" to 20))
            val min = minQty ?: 0
            if (min !in 0..MAX_QTY) errors += FieldViolation("minQty", "validation.range", mapOf("min" to 0, "max" to MAX_QTY))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return Triple(cleanName!!, cleanUnit!!, min)
        }
    }
}

data class StockMove(
    val id: UUID,
    val itemId: UUID,
    val kind: MoveKind,
    /** IN/OUT: how many (positive); COUNT: the difference to the old balance (may be negative). */
    val qty: Long,
    val balanceAfter: Long,
    val unitPrice: Long?,
    val note: String,
    val byId: UUID,
    val byName: String,
    val createdAt: Instant,
)

/** A movement as entered: checked before it touches the balance. */
data class MoveRequest(val kind: MoveKind, val qty: Long, val unitPrice: Long?, val note: String) {
    companion object {
        fun of(kind: MoveKind?, qty: Long?, unitPrice: Long?, note: String?): MoveRequest {
            val errors = mutableListOf<FieldViolation>()
            if (kind == null) errors += FieldViolation("kind", "validation.not_null")
            val minQty = if (kind == MoveKind.COUNT) 0L else 1L
            if (qty == null || qty !in minQty..MAX_QTY) errors += FieldViolation("qty", "validation.range", mapOf("min" to minQty, "max" to MAX_QTY))
            if (unitPrice != null && (kind != MoveKind.IN || unitPrice !in 0..1_000_000_000L)) errors += FieldViolation("unitPrice", "validation.invalid")
            // Out and counts always say where it went / why; a receipt may (supplier, invoice).
            val cleanNote = Text.clean(note)
            if (cleanNote == null && kind != MoveKind.IN) errors += FieldViolation("note", "validation.not_blank")
            if ((cleanNote?.length ?: 0) > 300) errors += FieldViolation("note", "validation.size", mapOf("max" to 300))
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return MoveRequest(kind!!, qty!!, unitPrice, cleanNote.orEmpty())
        }
    }
}

interface StockRepository {
    fun insert(item: StockItem)
    fun update(item: StockItem): StockItem
    fun findById(id: UUID): StockItem?
    fun findAll(): List<StockItem>

    /** Applies [delta] atomically; null when the balance would go below zero (or the item is gone). */
    fun applyDelta(itemId: UUID, delta: Long, now: Instant): Long?

    /** Sets the counted balance; returns the old balance, or null if the item is gone. */
    fun setBalance(itemId: UUID, balance: Long, now: Instant): Long?

    fun insertMove(move: StockMove)
    fun moves(itemId: UUID, limit: Int): List<StockMove>
}
