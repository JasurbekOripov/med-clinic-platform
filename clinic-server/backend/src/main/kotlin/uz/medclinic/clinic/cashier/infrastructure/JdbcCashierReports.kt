package uz.medclinic.clinic.cashier.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.cashier.api.CashierReports
import uz.medclinic.clinic.cashier.api.DayMoney
import uz.medclinic.clinic.cashier.api.DoctorIncome
import uz.medclinic.clinic.cashier.api.MoneyTotals
import uz.medclinic.clinic.cashier.api.ServiceIncome
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.platform.persistence.uuidOrNull
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Aggregations in SQL (periods can hold tens of thousands of payments). Days are Tashkent dates. Service and doctor
 * income count lines paid in the period whose service was not refunded later.
 */
@Repository
@Transactional(readOnly = true)
class JdbcCashierReports(private val jdbc: JdbcClient) : CashierReports {
    override fun totals(from: Instant, to: Instant): MoneyTotals =
        jdbc.sql(
            """
            select
              (select count(*) from payment where created_at >= :f and created_at < :t) as payments,
              coalesce((select sum(pp.amount) from payment_part pp join payment p on p.id = pp.payment_id where pp.method = 'CASH' and p.created_at >= :f and p.created_at < :t), 0) as cash,
              coalesce((select sum(pp.amount) from payment_part pp join payment p on p.id = pp.payment_id where pp.method = 'CARD' and p.created_at >= :f and p.created_at < :t), 0) as card,
              coalesce((select sum(pp.amount) from payment_part pp join payment p on p.id = pp.payment_id where pp.method = 'TRANSFER' and p.created_at >= :f and p.created_at < :t), 0) as transfer,
              coalesce((select sum(l.price) from payment_line l join payment p on p.id = l.payment_id where p.created_at >= :f and p.created_at < :t), 0) as gross,
              coalesce((select sum(l.discount) from payment_line l join payment p on p.id = l.payment_id where p.created_at >= :f and p.created_at < :t), 0) as discount,
              coalesce((select sum(amount) from refund where status = 'PAID_OUT' and paid_out_at >= :f and paid_out_at < :t), 0) as refunds,
              coalesce((select sum(amount) from cash_expense where created_at >= :f and created_at < :t), 0) as expenses
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ ->
            MoneyTotals(
                rs.getInt("payments"), rs.getLong("cash"), rs.getLong("card"), rs.getLong("transfer"),
                rs.getLong("gross"), rs.getLong("discount"), rs.getLong("refunds"), rs.getLong("expenses"),
            )
        }.single()

    override fun byDay(from: Instant, to: Instant): List<DayMoney> =
        jdbc.sql(
            """
            with days as (
              select (p.created_at at time zone 'Asia/Tashkent')::date as d, pp.method, pp.amount, 0::bigint as refund, 0::bigint as expense
              from payment_part pp join payment p on p.id = pp.payment_id where p.created_at >= :f and p.created_at < :t
              union all
              select (paid_out_at at time zone 'Asia/Tashkent')::date, null, 0, amount, 0 from refund
              where status = 'PAID_OUT' and paid_out_at >= :f and paid_out_at < :t
              union all
              select (created_at at time zone 'Asia/Tashkent')::date, null, 0, 0, amount from cash_expense
              where created_at >= :f and created_at < :t
            )
            select d,
                   coalesce(sum(amount) filter (where method = 'CASH'), 0) as cash,
                   coalesce(sum(amount) filter (where method = 'CARD'), 0) as card,
                   coalesce(sum(amount) filter (where method = 'TRANSFER'), 0) as transfer,
                   sum(refund) as refunds, sum(expense) as expenses
            from days group by d order by d
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ ->
            DayMoney(rs.getObject("d", LocalDate::class.java), rs.getLong("cash"), rs.getLong("card"), rs.getLong("transfer"), rs.getLong("refunds"), rs.getLong("expenses"))
        }.list()

    override fun byService(from: Instant, to: Instant): List<ServiceIncome> =
        jdbc.sql(
            """
            select l.service_id, max(l.service_name) as service_name, max(l.group_name) as group_name,
                   count(*) as cnt, sum(l.price) as gross, sum(l.discount) as discount, sum(l.amount) as net
            from payment_line l
            join payment p on p.id = l.payment_id
            left join refund r on r.visit_item_id = l.visit_item_id
            where p.created_at >= :f and p.created_at < :t and r.id is null
            group by l.service_id, case when l.service_id is null then l.service_name end
            order by net desc, service_name
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ ->
            ServiceIncome(rs.uuidOrNull("service_id"), rs.getString("service_name"), rs.getString("group_name"), rs.getInt("cnt"), rs.getLong("gross"), rs.getLong("discount"), rs.getLong("net"))
        }.list()

    override fun byDoctor(from: Instant, to: Instant): List<DoctorIncome> =
        jdbc.sql(
            """
            select l.doctor_id, max(l.doctor_name) as doctor_name, count(*) as cnt, sum(l.amount) as net
            from payment_line l
            join payment p on p.id = l.payment_id
            left join refund r on r.visit_item_id = l.visit_item_id
            where p.created_at >= :f and p.created_at < :t and r.id is null and l.doctor_id is not null
            group by l.doctor_id
            order by net desc
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ ->
            DoctorIncome(rs.uuid("doctor_id"), rs.getString("doctor_name") ?: "", rs.getInt("cnt"), rs.getLong("net"))
        }.list()

    override fun paidItems(from: Instant, to: Instant, itemIds: Collection<UUID>): Map<UUID, Long> {
        if (itemIds.isEmpty()) return emptyMap()
        return itemIds.chunked(1000).flatMap { chunk ->
            jdbc.sql(
                """
                select l.visit_item_id, l.amount
                from payment_line l
                join payment p on p.id = l.payment_id
                left join refund r on r.visit_item_id = l.visit_item_id
                where p.created_at >= :f and p.created_at < :t and r.id is null and l.visit_item_id in (:ids)
                """,
            ).param("f", from.toDb()).param("t", to.toDb()).param("ids", chunk).query { rs, _ -> rs.uuid("visit_item_id") to rs.getLong("amount") }.list()
        }.toMap()
    }
}
