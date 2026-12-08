package uz.medclinic.clinic.cashier.domain

import uz.medclinic.platform.domain.ValidationException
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

/** One method's share of a payment (a split payment has several, at most one per method). */
data class PaymentPart(val method: PaymentMethod, val amount: Long)

data class Payment(
    val id: UUID,
    val receiptNo: Long,
    val visitId: UUID,
    val visitNo: Long,
    val patientId: UUID,
    /** How the money came in: one part for an ordinary payment, several for a split one. */
    val parts: List<PaymentPart>,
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
        require(parts.map { it.method }.toSet().size == parts.size) { "one part per method" }
    }

    val amount: Long get() = lines.sumOf { it.amount }

    /** The single method, or null for a split (or free) payment. */
    val method: PaymentMethod? get() = parts.singleOrNull()?.method

    /** Stored in payment.method: the method, 'MIXED' for a split payment; a free payment is filed as cash. */
    val storedMethod: String get() = method?.name ?: if (parts.isEmpty()) PaymentMethod.CASH.name else "MIXED"

    companion object {
        /**
         * Parts as the cashier entered them: positive amounts, one per method, adding up exactly to [total]. A free
         * (fully discounted) visit has no money parts at all.
         */
        fun parts(requested: List<PaymentPart>, total: Long): List<PaymentPart> {
            if (requested.isEmpty()) throw ValidationException("parts", "validation.not_empty")
            if (requested.map { it.method }.toSet().size != requested.size) throw ValidationException("parts", "payment.parts_duplicate")
            if (total == 0L) return emptyList()
            if (requested.any { it.amount <= 0 }) throw ValidationException("parts", "payment.parts_positive")
            if (requested.sumOf { it.amount } != total) {
                throw ValidationException("parts", "payment.parts_sum", mapOf("total" to total, "sum" to requested.sumOf { it.amount }))
            }
            return requested.sortedBy { it.method.ordinal }
        }
    }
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
