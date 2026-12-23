package uz.medclinic.clinic.reports.domain

import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

enum class PayKind { PERCENT, FIXED }

/** Owner's rule: a doctor earns either a percentage of what patients paid for their services, or a fixed sum per paid service. */
data class DoctorPayRule(val staffId: UUID, val kind: PayKind, val value: Long, val updatedAt: Instant, val version: Int) {
    /** Earnings for [count] paid services worth [net] UZS; percent rounds half up to whole sum. */
    fun earnings(count: Int, net: Long): Long = when (kind) {
        PayKind.PERCENT -> Math.addExact(Math.multiplyExact(net, value), 50) / 100
        PayKind.FIXED -> Math.multiplyExact(value, count.toLong())
    }

    companion object {
        fun validated(kind: PayKind?, value: Long?): Pair<PayKind, Long> {
            val k = kind ?: throw ValidationException("kind", "validation.not_null")
            val max = if (k == PayKind.PERCENT) 100L else 1_000_000_000L
            if (value == null || value < 0 || value > max) throw ValidationException("value", "validation.range", mapOf("min" to 0, "max" to max))
            return k to value
        }
    }
}

interface DoctorPayRuleRepository {
    fun findAll(): List<DoctorPayRule>
    fun save(rule: DoctorPayRule)
    fun delete(staffId: UUID)
}

/**
 * A doctor's pay for the bed-days of the stays they sent in (owner, 2026-12-23), separate from [DoctorPayRule]: a
 * percentage of each paid bed-day, or a fixed sum per paid bed-day. Set by the Admin on the salary page.
 */
interface InpatientPayRuleRepository {
    fun findAll(): List<DoctorPayRule>
    fun save(rule: DoctorPayRule)
    fun delete(staffId: UUID)
}
