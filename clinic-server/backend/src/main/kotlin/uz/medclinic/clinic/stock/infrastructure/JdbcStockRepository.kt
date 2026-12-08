package uz.medclinic.clinic.stock.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.clinic.stock.domain.MoveKind
import uz.medclinic.clinic.stock.domain.StockItem
import uz.medclinic.clinic.stock.domain.StockMove
import uz.medclinic.clinic.stock.domain.StockRepository
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.requireVersionMatched
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.toDbOrNull
import uz.medclinic.platform.persistence.uuid
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

@Repository
class JdbcStockRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : StockRepository {
    override fun insert(item: StockItem) {
        val identity = clinic.current()
        unique {
            jdbc.sql(
                """
                insert into stock_item (id, clinic_id, branch_id, name, unit, min_qty, balance, active, created_at, updated_at, version)
                values (:id, :clinicId, :branchId, :name, :unit, :min, 0, :active, :at, :at, 0)
                """,
            ).param("id", item.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId).param("name", item.name)
                .param("unit", item.unit).param("min", item.minQty).param("active", item.active).param("at", item.createdAt.toDb()).update()
        }
    }

    /** Name, unit, minimum, active and deletion only: the balance changes through movements. */
    override fun update(item: StockItem): StockItem {
        val rows = unique {
            jdbc.sql(
                """
                update stock_item set name = :name, unit = :unit, min_qty = :min, active = :active, updated_at = :at, deleted_at = :deleted,
                       version = version + 1
                where id = :id and version = :version and deleted_at is null
                """,
            ).param("id", item.id).param("name", item.name).param("unit", item.unit).param("min", item.minQty).param("active", item.active)
                .param("at", item.updatedAt.toDb()).param("deleted", item.deletedAt.toDbOrNull()).param("version", item.version).update()
        }
        requireVersionMatched(rows, "stock_item", item.id)
        return item.copy(version = item.version + 1)
    }

    override fun findById(id: UUID): StockItem? =
        jdbc.sql("select * from stock_item where id = :id and deleted_at is null").param("id", id).query(::item).optional().orElse(null)

    override fun findAll(): List<StockItem> =
        jdbc.sql("select * from stock_item where deleted_at is null order by lower(name), id").query(::item).list()

    override fun applyDelta(itemId: UUID, delta: Long, now: Instant): Long? =
        jdbc.sql(
            """
            update stock_item set balance = balance + :d, updated_at = :at
            where id = :id and deleted_at is null and balance + :d >= 0
            returning balance
            """,
        ).param("id", itemId).param("d", delta).param("at", now.toDb()).query(Long::class.java).optional().orElse(null)

    override fun setBalance(itemId: UUID, balance: Long, now: Instant): Long? {
        val old = jdbc.sql("select balance from stock_item where id = :id and deleted_at is null for update")
            .param("id", itemId).query(Long::class.java).optional().orElse(null) ?: return null
        jdbc.sql("update stock_item set balance = :b, updated_at = :at where id = :id")
            .param("id", itemId).param("b", balance).param("at", now.toDb()).update()
        return old
    }

    override fun insertMove(move: StockMove) {
        jdbc.sql(
            """
            insert into stock_move (id, item_id, kind, qty, balance_after, unit_price, note, by_id, by_name, created_at)
            values (:id, :item, :kind, :qty, :after, :price, :note, :byId, :byName, :at)
            """,
        ).param("id", move.id).param("item", move.itemId).param("kind", move.kind.name).param("qty", move.qty).param("after", move.balanceAfter)
            .param("price", move.unitPrice).param("note", move.note).param("byId", move.byId).param("byName", move.byName)
            .param("at", move.createdAt.toDb()).update()
    }

    override fun moves(itemId: UUID, limit: Int): List<StockMove> =
        jdbc.sql("select * from stock_move where item_id = :id order by created_at desc, id desc limit :limit")
            .param("id", itemId).param("limit", limit)
            .query { rs, _ ->
                StockMove(
                    rs.uuid("id"), rs.uuid("item_id"), MoveKind.valueOf(rs.getString("kind")), rs.getLong("qty"), rs.getLong("balance_after"),
                    rs.getObject("unit_price") as Long?, rs.getString("note"), rs.uuid("by_id"), rs.getString("by_name"), rs.instant("created_at"),
                )
            }.list()

    private inline fun <T> unique(block: () -> T): T =
        try {
            block()
        } catch (_: DuplicateKeyException) {
            throw DomainException("stock.item_exists", DomainException.Kind.CONFLICT)
        }

    private fun item(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = StockItem(
        rs.uuid("id"), rs.getString("name"), rs.getString("unit"), rs.getLong("min_qty"), rs.getLong("balance"), rs.getBoolean("active"),
        rs.instant("created_at"), rs.instant("updated_at"), rs.instantOrNull("deleted_at"), rs.getInt("version"),
    )
}
