package uz.medclinic.clinic.stock.application

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.stock.domain.MoveKind
import uz.medclinic.clinic.stock.domain.MoveRequest
import uz.medclinic.clinic.stock.domain.StockItem
import uz.medclinic.clinic.stock.domain.StockMove
import uz.medclinic.clinic.stock.domain.StockRepository
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.VersionConflictException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.util.UUID

/**
 * Consumables kept simple: an item has a balance that only movements change. In adds, out takes (never below zero),
 * and a count sets the balance found on the shelf, recording the difference.
 */
@Service
class StockService(
    private val stock: StockRepository,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun items(): List<StockItem> = stock.findAll()

    @Transactional(readOnly = true)
    fun item(id: UUID): StockItem = load(id)

    @Transactional(readOnly = true)
    fun moves(id: UUID): List<StockMove> = stock.moves(load(id).id, HISTORY_LIMIT)

    @Transactional
    fun create(name: String?, unit: String?, minQty: Long?): StockItem {
        val (cleanName, cleanUnit, min) = StockItem.validated(name, unit, minQty)
        val now = clock.instant()
        val item = StockItem(Ids.newId(), cleanName, cleanUnit, min, 0, true, now, now, null, 0)
        stock.insert(item)
        audit.record(AuditEvent("stock.item_created", ITEM, item.id, after = item))
        return item
    }

    @Transactional
    fun update(id: UUID, version: Int, name: String?, unit: String?, minQty: Long?, active: Boolean): StockItem {
        val current = loadVersion(id, version)
        val (cleanName, cleanUnit, min) = StockItem.validated(name, unit, minQty)
        val updated = stock.update(current.copy(name = cleanName, unit = cleanUnit, minQty = min, active = active, updatedAt = clock.instant()))
        audit.record(AuditEvent("stock.item_updated", ITEM, id, before = current, after = updated))
        return updated
    }

    /** Only an empty item can be deleted; one still on the shelf is set inactive or counted to zero first. */
    @Transactional
    fun delete(id: UUID, version: Int) {
        val current = loadVersion(id, version)
        if (current.balance != 0L) throw DomainException("stock.not_empty", DomainException.Kind.CONFLICT)
        val now = clock.instant()
        stock.update(current.copy(deletedAt = now, updatedAt = now))
        audit.record(AuditEvent("stock.item_deleted", ITEM, id, before = current))
    }

    @Transactional
    fun move(id: UUID, request: MoveRequest): StockItem {
        val item = load(id)
        if (!item.active && request.kind != MoveKind.COUNT) throw DomainException("stock.item_inactive")
        val now = clock.instant()
        val (qty, after) = when (request.kind) {
            MoveKind.IN -> request.qty to (stock.applyDelta(id, request.qty, now) ?: throw NotFoundException(ITEM, id))
            MoveKind.OUT -> request.qty to (
                stock.applyDelta(id, -request.qty, now)
                    ?: throw DomainException("stock.not_enough", DomainException.Kind.CONFLICT, mapOf("balance" to load(id).balance))
                )
            MoveKind.COUNT -> {
                val old = stock.setBalance(id, request.qty, now) ?: throw NotFoundException(ITEM, id)
                (request.qty - old) to request.qty
            }
        }
        val by = CurrentActor.staffId()
        val move = StockMove(Ids.newId(), id, request.kind, qty, after, request.unitPrice, request.note, by, staff.find(by)?.fullName ?: "", now)
        stock.insertMove(move)
        audit.record(AuditEvent("stock.${request.kind.name.lowercase()}", ITEM, id, after = move))
        return load(id)
    }

    private fun load(id: UUID): StockItem = stock.findById(id) ?: throw NotFoundException(ITEM, id)

    private fun loadVersion(id: UUID, version: Int): StockItem =
        load(id).also { if (it.version != version) throw VersionConflictException(ITEM, id) }

    companion object {
        const val ITEM = "stock_item"
        const val HISTORY_LIMIT = 200
    }
}
