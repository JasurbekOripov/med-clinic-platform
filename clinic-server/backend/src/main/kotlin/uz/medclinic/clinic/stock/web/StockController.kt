package uz.medclinic.clinic.stock.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.clinic.stock.application.StockService
import uz.medclinic.clinic.stock.domain.MoveKind
import uz.medclinic.clinic.stock.domain.MoveRequest
import uz.medclinic.clinic.stock.domain.StockItem
import uz.medclinic.clinic.stock.domain.StockMove
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

data class StockItemResponse(
    val id: UUID,
    val name: String,
    val unit: String,
    val minQty: Long,
    val balance: Long,
    /** Active and at or below its minimum: time to order. */
    val low: Boolean,
    val active: Boolean,
    val version: Int,
) {
    constructor(i: StockItem) : this(i.id, i.name, i.unit, i.minQty, i.balance, i.low, i.active, i.version)
}

data class StockItemRequest(
    @field:Size(max = 200) val name: String?,
    @field:Size(max = 20) val unit: String?,
    val minQty: Long? = 0,
    val active: Boolean = true,
    val version: Int? = null,
)

data class StockMoveRequest(val kind: MoveKind?, val qty: Long?, val unitPrice: Long? = null, @field:Size(max = 300) val note: String? = null)

data class StockMoveResponse(
    val id: UUID,
    val kind: MoveKind,
    val qty: Long,
    val balanceAfter: Long,
    val unitPrice: Long?,
    val note: String,
    val byName: String,
    val createdAt: Instant,
) {
    constructor(m: StockMove) : this(m.id, m.kind, m.qty, m.balanceAfter, m.unitPrice, m.note, m.byName, m.createdAt)
}

/** Consumables: items with a balance, received in, given out and counted. */
@RestController
@RequestMapping("/api/v1/stock")
class StockController(private val stock: StockService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun items(): List<StockItemResponse> = stock.items().map(::StockItemResponse)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun create(@Valid @RequestBody body: StockItemRequest) = StockItemResponse(stock.create(body.name, body.unit, body.minQty))

    @PutMapping("/{id}")
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: StockItemRequest) =
        StockItemResponse(stock.update(id, versionOf(body.version), body.name, body.unit, body.minQty, body.active))

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun delete(@PathVariable id: UUID, @RequestParam version: Int) = stock.delete(id, version)

    @GetMapping("/{id}/moves")
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun moves(@PathVariable id: UUID): List<StockMoveResponse> = stock.moves(id).map(::StockMoveResponse)

    @PostMapping("/{id}/moves")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_STOCK_MANAGE)
    fun move(@PathVariable id: UUID, @Valid @RequestBody body: StockMoveRequest) =
        StockItemResponse(stock.move(id, MoveRequest.of(body.kind, body.qty, body.unitPrice, body.note)))

    private fun versionOf(version: Int?): Int = version ?: throw ValidationException("version", "validation.not_null")
}
