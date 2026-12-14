package uz.medclinic.clinic.cashier.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.clinic.cashier.domain.MethodCorrection
import uz.medclinic.clinic.cashier.domain.Payment
import uz.medclinic.clinic.cashier.domain.PaymentLine
import uz.medclinic.clinic.cashier.domain.PaymentMethod
import uz.medclinic.clinic.cashier.domain.PaymentPart
import uz.medclinic.clinic.cashier.domain.PaymentRepository
import uz.medclinic.clinic.shared.ClinicContext
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import uz.medclinic.platform.persistence.uuidOrNull
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcPaymentRepository(private val jdbc: JdbcClient, private val clinic: ClinicContext) : PaymentRepository {
    override fun insert(payment: Payment): Payment {
        val identity = clinic.current()
        val receiptNo = jdbc.sql(
            """
            insert into payment (id, clinic_id, branch_id, receipt_no, visit_id, visit_no, patient_id, amount, method, cashier_id,
                                 cashier_name, created_at, shift_id)
            values (:id, :clinicId, :branchId, nextval('receipt_no_seq'), :visitId, :visitNo, :patientId, :amount, :method,
                    :cashierId, :cashierName, :createdAt, :shiftId)
            returning receipt_no
            """,
        )
            .param("id", payment.id).param("clinicId", identity.clinicId).param("branchId", identity.branchId)
            .param("visitId", payment.visitId).param("visitNo", payment.visitNo).param("patientId", payment.patientId)
            .param("amount", payment.amount).param("method", payment.storedMethod).param("cashierId", payment.cashierId)
            .param("cashierName", payment.cashierName).param("createdAt", payment.createdAt.toDb()).param("shiftId", payment.shiftId)
            .query(Long::class.java).single()
        payment.parts.forEach { part ->
            jdbc.sql("insert into payment_part (payment_id, method, amount) values (:p, :m, :a)")
                .param("p", payment.id).param("m", part.method.name).param("a", part.amount).update()
        }
        payment.lines.forEachIndexed { i, line ->
            jdbc.sql(
                """
                insert into payment_line (payment_id, line_no, visit_item_id, service_name, doctor_name, price, discount, amount,
                                          service_id, group_name, doctor_id)
                values (:paymentId, :lineNo, :itemId, :serviceName, :doctorName, :price, :discount, :amount, :serviceId, :groupName, :doctorId)
                """,
            )
                .param("paymentId", payment.id).param("lineNo", i + 1).param("itemId", line.visitItemId)
                .param("serviceName", line.serviceName).param("doctorName", line.doctorName).param("price", line.price)
                .param("discount", line.discount).param("amount", line.amount).param("serviceId", line.serviceId)
                .param("groupName", line.groupName).param("doctorId", line.doctorId).update()
        }
        return payment.copy(receiptNo = receiptNo)
    }

    override fun changeMethod(paymentId: UUID, correction: MethodCorrection): Boolean {
        val rows = jdbc.sql("update payment set method = :to where id = :id and method = :from")
            .param("id", paymentId).param("from", correction.oldMethod.name).param("to", correction.newMethod.name).update()
        if (rows == 0) return false
        jdbc.sql("update payment_part set method = :to where payment_id = :id and method = :from")
            .param("id", paymentId).param("from", correction.oldMethod.name).param("to", correction.newMethod.name).update()
        jdbc.sql(
            """
            insert into payment_correction (id, payment_id, old_method, new_method, reason, by_id, by_name, created_at)
            values (:id, :p, :from, :to, :reason, :byId, :byName, :at)
            """,
        ).param("id", correction.id).param("p", paymentId).param("from", correction.oldMethod.name).param("to", correction.newMethod.name)
            .param("reason", correction.reason).param("byId", correction.byId).param("byName", correction.byName).param("at", correction.at.toDb()).update()
        return true
    }

    override fun findById(id: UUID): Payment? =
        withLines(jdbc.sql("select * from payment where id = :id").param("id", id).query(::header).list()).firstOrNull()

    override fun findByVisit(visitId: UUID): List<Payment> =
        withLines(jdbc.sql("select * from payment where visit_id = :visitId order by created_at, receipt_no").param("visitId", visitId).query(::header).list())

    override fun findLineByItem(visitItemId: UUID): Pair<Payment, PaymentLine>? {
        val paymentId = jdbc.sql("select payment_id from payment_line where visit_item_id = :id").param("id", visitItemId)
            .query { rs, _ -> rs.uuid("payment_id") }.optional().orElse(null) ?: return null
        val payment = findById(paymentId) ?: return null
        return payment to payment.lines.first { it.visitItemId == visitItemId }
    }

    /** A payment row before its lines are loaded. */
    private class Header(val id: UUID, val build: (List<PaymentLine>) -> Payment)

    private fun withLines(headers: List<Header>): List<Payment> {
        if (headers.isEmpty()) return emptyList()
        val lines = jdbc.sql("select * from payment_line where payment_id = any(:ids) order by payment_id, line_no")
            .param("ids", headers.map { it.id }.toTypedArray())
            .query { rs, _ ->
                rs.uuid("payment_id") to PaymentLine(
                    rs.uuid("visit_item_id"), rs.uuidOrNull("service_id"), rs.getString("group_name"), rs.uuidOrNull("doctor_id"),
                    rs.getString("service_name"), rs.getString("doctor_name"),
                    rs.getLong("price"), rs.getLong("discount"), rs.getLong("amount"),
                )
            }.list().groupBy({ it.first }, { it.second })
        val corrections = jdbc.sql("select * from payment_correction where payment_id = any(:ids) order by created_at, id")
            .param("ids", headers.map { it.id }.toTypedArray())
            .query { rs, _ ->
                rs.uuid("payment_id") to MethodCorrection(
                    rs.uuid("id"), PaymentMethod.valueOf(rs.getString("old_method")), PaymentMethod.valueOf(rs.getString("new_method")),
                    rs.getString("reason"), rs.uuid("by_id"), rs.getString("by_name"), rs.instant("created_at"),
                )
            }.list().groupBy({ it.first }, { it.second })
        val parts = jdbc.sql("select * from payment_part where payment_id = any(:ids)")
            .param("ids", headers.map { it.id }.toTypedArray())
            .query { rs, _ -> rs.uuid("payment_id") to PaymentPart(PaymentMethod.valueOf(rs.getString("method")), rs.getLong("amount")) }
            .list().groupBy({ it.first }, { it.second })
        return headers.map {
            it.build(lines[it.id].orEmpty()).copy(
                parts = parts[it.id].orEmpty().sortedBy { p -> p.method.ordinal },
                corrections = corrections[it.id].orEmpty(),
            )
        }
    }

    private fun header(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int): Header {
        val id = rs.uuid("id")
        val receiptNo = rs.getLong("receipt_no")
        val visitId = rs.uuid("visit_id")
        val visitNo = rs.getLong("visit_no")
        val patientId = rs.uuid("patient_id")
        val cashierId = rs.uuid("cashier_id")
        val cashierName = rs.getString("cashier_name")
        val createdAt = rs.instant("created_at")
        val shiftId = rs.uuidOrNull("shift_id")
        return Header(id) { lines -> Payment(id, receiptNo, visitId, visitNo, patientId, emptyList(), cashierId, cashierName, lines, createdAt, shiftId) }
    }
}
