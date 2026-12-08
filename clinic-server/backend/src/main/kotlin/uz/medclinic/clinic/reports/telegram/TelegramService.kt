package uz.medclinic.clinic.reports.telegram

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.identity.api.StaffDirectory
import uz.medclinic.clinic.reports.application.Period
import uz.medclinic.clinic.reports.application.ReportService
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.clinic.shared.SecretCipher
import uz.medclinic.common.Ids
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.NotFoundException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class TelegramStatus(
    val configured: Boolean,
    val botUsername: String?,
    val enabled: Boolean,
    val dailyTime: LocalTime,
    val lastOkAt: java.time.Instant?,
    val lastError: String?,
    val recipients: List<Recipient>,
)

/**
 * The Admins' report bot. Only totals are ever sent (money by method, refunds, expenses, visits, top services) — no
 * patient names or data leave the clinic server. Recipients are re-checked before every message: someone who lost
 * the reports permission or was deactivated stops receiving them.
 */
@Service
class TelegramService(
    private val repo: TelegramRepository,
    private val api: TelegramApi,
    private val cipher: SecretCipher,
    private val texts: BotTexts,
    private val reports: ReportService,
    private val staff: StaffDirectory,
    private val audit: AuditRecorder,
    private val clock: Clock,
    transactions: PlatformTransactionManager,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(transactions)
    private val random = SecureRandom()

    @Transactional(readOnly = true)
    fun status(): TelegramStatus {
        val s = repo.settings()
        return TelegramStatus(s.token != null, s.botUsername, s.enabled, s.dailyTime, s.lastOkAt, s.lastError, repo.recipients())
    }

    /** Checks the token with Telegram before storing it (encrypted); the token is never shown or logged again. */
    @Transactional
    fun setToken(raw: String?) {
        val token = raw?.trim().orEmpty()
        if (token.isEmpty()) throw ValidationException("token", "validation.not_blank")
        val username = try {
            api.botUsername(token)
        } catch (e: TelegramException) {
            throw ValidationException("token", e.code)
        }
        val now = clock.instant()
        repo.save(repo.settings().copy(token = cipher.encrypt(token), botUsername = username, lastUpdateId = 0, lastError = null, lastOkAt = now), now)
        audit.record(AuditEvent("telegram.token_set", ENTITY, null, after = mapOf("bot" to username)))
    }

    @Transactional
    fun removeToken() {
        val now = clock.instant()
        repo.save(repo.settings().copy(token = null, botUsername = null, lastError = null), now)
        audit.record(AuditEvent("telegram.token_removed", ENTITY, null))
    }

    @Transactional
    fun setSchedule(enabled: Boolean, time: LocalTime?) {
        val current = repo.settings()
        val next = current.copy(enabled = enabled, dailyTime = (time ?: current.dailyTime).withSecond(0).withNano(0))
        repo.save(next, clock.instant())
        audit.record(AuditEvent("telegram.schedule", ENTITY, null, before = mapOf("enabled" to current.enabled, "time" to current.dailyTime.toString()), after = mapOf("enabled" to next.enabled, "time" to next.dailyTime.toString())))
    }

    /** A one-time code (15 minutes) the signed-in person sends to the bot as `/start CODE`. */
    @Transactional
    fun linkCode(language: String?): Pair<LinkCode, String> {
        val settings = repo.settings()
        if (settings.token == null || settings.botUsername == null) throw DomainException("telegram.not_configured", DomainException.Kind.CONFLICT)
        val me = CurrentActor.staffId()
        val code = (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        val link = LinkCode(code, me, staff.find(me)?.fullName ?: CurrentActor.get().actorName, BotTexts.language(language), clock.instant().plus(CODE_TTL))
        repo.saveCode(link)
        return link to settings.botUsername
    }

    /** The Admin removes anyone; others only themselves. */
    @Transactional
    fun unlink(id: UUID, mayRemoveOthers: Boolean) {
        val target = repo.recipients().firstOrNull { it.id == id } ?: throw NotFoundException(ENTITY, id)
        if (!mayRemoveOthers && target.staffId != CurrentActor.staffId()) throw DomainException("telegram.not_yours", DomainException.Kind.FORBIDDEN)
        repo.removeRecipient(id)
        audit.record(AuditEvent("telegram.unlinked", ENTITY, id, before = mapOf("staff" to target.staffName)))
    }

    /** Sends the summary of [day] to everyone linked now (a test, or "send again"). */
    fun sendNow(day: LocalDate): Int {
        val token = token() ?: throw DomainException("telegram.not_configured", DomainException.Kind.CONFLICT)
        return deliver(token, Period(day, day))
    }

    // ---------- background work ----------

    /** Reads new messages to the bot: `/start CODE` links a chat; the report commands answer linked chats. */
    @Scheduled(fixedDelayString = "\${clinic.telegram.poll-interval:5s}", initialDelayString = "\${clinic.telegram.poll-initial-delay:20s}")
    fun poll() {
        val settings = repo.settings()
        val token = token(settings) ?: return
        val updates = try {
            api.updates(token, settings.lastUpdateId + 1)
        } catch (e: TelegramException) {
            remember(e.code)
            return
        }
        remember(null)
        if (updates.isEmpty()) return
        for (u in updates) {
            runCatching { handle(token, u) }.onFailure { log.warn("Telegram update {} not handled: {}", u.updateId, it.javaClass.simpleName) }
        }
        tx.executeWithoutResult { repo.save(repo.settings().copy(lastUpdateId = updates.maxOf { it.updateId }), clock.instant()) }
    }

    /** Once a day at the chosen time (or later, if the server was off then). */
    @Scheduled(cron = "0 * * * * *", zone = "Asia/Tashkent")
    fun daily() {
        val settings = repo.settings()
        val token = token(settings) ?: return
        val now = clock.instant()
        val today = TashkentTime.dateOf(now)
        val localTime = now.atZone(TashkentTime.ZONE).toLocalTime()
        if (!settings.enabled || settings.lastDailyDate == today || localTime < settings.dailyTime) return
        tx.executeWithoutResult { repo.save(repo.settings().copy(lastDailyDate = today), now) }
        runCatching { deliver(token, Period(today, today)) }.onFailure { remember((it as? TelegramException)?.code ?: "telegram.failed") }
    }

    private fun handle(token: String, u: BotUpdate) {
        // Reports go to private chats only, never to groups where others could read them.
        if (u.chatId <= 0) return
        val parts = u.text.trim().split(Regex("\\s+"), limit = 2)
        val command = parts.firstOrNull()?.substringBefore('@')?.lowercase().orEmpty()
        val recipient = repo.recipientByChat(u.chatId)
        val lang = recipient?.language ?: BotTexts.DEFAULT
        val today = TashkentTime.dateOf(clock.instant())
        when (command) {
            "/start" -> {
                val code = parts.getOrNull(1)?.trim()?.uppercase()
                if (code.isNullOrEmpty()) {
                    api.send(token, u.chatId, texts.text(lang, if (recipient == null) "not_linked" else "help"))
                    return
                }
                val linked = tx.execute { link(code, u.chatId) }
                if (linked == null) api.send(token, u.chatId, texts.text(lang, "bad_code"))
                else api.send(token, u.chatId, texts.text(linked.language, "linked", linked.staffName, repo.settings().dailyTime.format(HH_MM)))
            }
            "/bugun", "/today" -> answer(token, recipient, u.chatId, Period(today, today))
            "/kecha", "/yesterday" -> answer(token, recipient, u.chatId, today.minusDays(1).let { Period(it, it) })
            "/oy", "/month" -> answer(token, recipient, u.chatId, Period(today.withDayOfMonth(1), today))
            else -> api.send(token, u.chatId, texts.text(lang, if (recipient == null) "not_linked" else "help"))
        }
    }

    private fun link(code: String, chatId: Long): Recipient? {
        val c = repo.takeCode(code, clock.instant()) ?: return null
        if (!staff.holds(c.staffId, Permission.REPORTS_VIEW)) return null
        val r = Recipient(Ids.newId(), c.staffId, c.staffName, chatId, c.language, clock.instant())
        repo.addRecipient(r)
        audit.record(AuditEvent("telegram.linked", ENTITY, r.id, after = mapOf("staff" to r.staffName)))
        return r
    }

    private fun answer(token: String, recipient: Recipient?, chatId: Long, period: Period) {
        if (recipient == null || !allowed(recipient)) {
            api.send(token, chatId, texts.text(recipient?.language ?: BotTexts.DEFAULT, "not_linked"))
            return
        }
        api.send(token, chatId, summary(recipient.language, period))
    }

    private fun deliver(token: String, period: Period): Int {
        val (keep, drop) = repo.recipients().partition(::allowed)
        if (drop.isNotEmpty()) tx.executeWithoutResult { repo.removeRecipientsOf(drop.map { it.staffId }.toSet()) }
        keep.forEach { api.send(token, it.chatId, summary(it.language, period)) }
        return keep.size
    }

    private fun allowed(r: Recipient) = staff.holds(r.staffId, Permission.REPORTS_VIEW)

    /** Totals only — the same figures as the Reports page, nothing about individual patients. */
    fun summary(language: String, period: Period): String {
        val report = reports.report(period)
        val m = report.summary.totals
        val title = if (period.from == period.to) texts.text(language, "title.day", period.from.format(DATE))
        else texts.text(language, "title.period", period.from.format(DATE), period.to.format(DATE))
        val lines = mutableListOf(title, "")
        if (m.payments == 0 && m.refunds == 0L && m.expenses == 0L) {
            lines += texts.text(language, "none")
        } else {
            lines += texts.text(language, "income", money(m.income), m.payments)
            lines += texts.text(language, "methods", money(m.cash), money(m.card), money(m.transfer))
            if (m.discount > 0) lines += texts.text(language, "discounts", money(m.discount))
            if (m.refunds > 0) lines += texts.text(language, "refunds", money(m.refunds))
            if (m.expenses > 0) lines += texts.text(language, "expenses", money(m.expenses))
            lines += texts.text(language, "net", money(m.net))
        }
        lines += texts.text(language, "visits", report.summary.visits, report.summary.patients, report.summary.newPatients)
        val top = report.services.sortedByDescending { it.net }.take(5).filter { it.net > 0 }
        if (top.isNotEmpty()) {
            lines += ""
            lines += texts.text(language, "top")
            top.forEachIndexed { i, s -> lines += texts.text(language, "top.line", i + 1, s.serviceName, money(s.net), s.count) }
        }
        return lines.joinToString("\n")
    }

    private fun token(settings: TelegramSettings = repo.settings()): String? =
        settings.token?.let { runCatching { cipher.decrypt(it) }.getOrNull() }

    /** Keeps the last error (a code) and the last success time, without writing on every quiet poll. */
    private fun remember(error: String?) {
        val s = repo.settings()
        val now = clock.instant()
        val staleOk = s.lastOkAt == null || s.lastOkAt.isBefore(now.minus(Duration.ofMinutes(1)))
        if (error != s.lastError || (error == null && staleOk)) {
            tx.executeWithoutResult { repo.save(repo.settings().copy(lastError = error, lastOkAt = if (error == null) now else s.lastOkAt), now) }
        }
    }

    private companion object {
        const val ENTITY = "telegram"
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val CODE_TTL: Duration = Duration.ofMinutes(15)
        val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

        fun money(amount: Long): String = amount.toString().reversed().chunked(3).joinToString(" ").reversed()
    }
}
