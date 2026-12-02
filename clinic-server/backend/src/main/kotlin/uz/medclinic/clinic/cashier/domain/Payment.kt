package uz.medclinic.clinic.cashier.domain

import java.time.Instant
import java.util.UUID

/** Card terminals (Uzcard, Humo, Visa…) are all "card" here; the bank statement is the place to tell them apart. */
enum class PaymentMethod { CASH, CARD, TRANSFER }

data class PaymentLine(
    val visitItemId: UUID,
    /** Report fields; null only on lines paid before they were recorded. */
    val serviceId: UUID?,
    val groupName: String?,
    val doctorId: UUID?,
    val serviceName: String,
    val doctorName: String?,
    val price: Long,
    val discount: Long,
    val amount: Long,
)

data class Payment(
    val id: UUID,
    val receiptNo: Long,
    val visitId: UUID,
    val visitNo: Long,
    val patientId: UUID,
    val method: PaymentMethod,
    val cashierId: UUID,
    val cashierName: String,
    val lines: List<PaymentLine>,
    val createdAt: Instant,
    /** The cashier's open shift the money went into (null only for payments made before shifts existed). */
    val shiftId: UUID? = null,
    /** Method changes made by the Admin, oldest first. */
    val corrections: List<MethodCorrection> = emptyList(),
) {
    init {
        require(lines.isNotEmpty())
    }

    val amount: Long get() = lines.sumOf { it.amount }
}

data class MethodCorrection(
    val id: UUID,
    val oldMethod: PaymentMethod,
    val newMethod: PaymentMethod,
    val reason: String,
    val byId: UUID,
    val byName: String,
    val at: Instant,
)

interface PaymentRepository {
    /** Sets the method if it is still [MethodCorrection.oldMethod] and records the change; false if it changed meanwhile. */
    fun changeMethod(paymentId: UUID, correction: MethodCorrection): Boolean

    /** Assigns the receipt number. */
    fun insert(payment: Payment): Payment
    fun findById(id: UUID): Payment?
    fun findByVisit(visitId: UUID): List<Payment>

    /** The payment and line that paid for one ordered service. */
    fun findLineByItem(visitItemId: UUID): Pair<Payment, PaymentLine>?
}
