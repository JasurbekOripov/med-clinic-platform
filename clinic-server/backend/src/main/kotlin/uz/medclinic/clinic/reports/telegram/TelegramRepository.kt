package uz.medclinic.clinic.reports.telegram

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import uz.medclinic.platform.persistence.instant
import uz.medclinic.platform.persistence.instantOrNull
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class TelegramSettings(
    val token: ByteArray?,
    val botUsername: String?,
    val enabled: Boolean,
    val dailyTime: LocalTime,
    val lastUpdateId: Long,
    val lastDailyDate: LocalDate?,
    val lastOkAt: Instant?,
    val lastError: String?,
) {
    companion object {
        val DEFAULT = TelegramSettings(null, null, true, LocalTime.of(21, 0), 0, null, null, null)
    }
}

data class Recipient(val id: UUID, val staffId: UUID, val staffName: String, val chatId: Long, val language: String, val linkedAt: Instant)

data class LinkCode(val code: String, val staffId: UUID, val staffName: String, val language: String, val expiresAt: Instant)

@Repository
class TelegramRepository(private val jdbc: JdbcClient) {
    /** The single settings row; a missing row (fresh install, test truncation) reads as the defaults. */
    fun settings(): TelegramSettings =
        jdbc.sql("select * from telegram_settings where id = 1").query { rs, _ ->
            TelegramSettings(
                rs.getBytes("token"), rs.getString("bot_username"), rs.getBoolean("enabled"), rs.getObject("daily_time", LocalTime::class.java),
                rs.getLong("last_update_id"), rs.getObject("last_daily_date", LocalDate::class.java), rs.instantOrNull("last_ok_at"), rs.getString("last_error"),
            )
        }.optional().orElse(TelegramSettings.DEFAULT)

    fun save(s: TelegramSettings, now: Instant) {
        jdbc.sql(
            """
            insert into telegram_settings (id, token, bot_username, enabled, daily_time, last_update_id, last_daily_date, last_ok_at, last_error, updated_at)
            values (1, :token, :bot, :enabled, :time, :updateId, :dailyDate, :okAt, :error, :now)
            on conflict (id) do update set token = excluded.token, bot_username = excluded.bot_username, enabled = excluded.enabled,
                daily_time = excluded.daily_time, last_update_id = excluded.last_update_id, last_daily_date = excluded.last_daily_date,
                last_ok_at = excluded.last_ok_at, last_error = excluded.last_error, updated_at = excluded.updated_at
            """,
        ).param("token", s.token).param("bot", s.botUsername).param("enabled", s.enabled).param("time", s.dailyTime)
            .param("updateId", s.lastUpdateId).param("dailyDate", s.lastDailyDate).param("okAt", s.lastOkAt?.toDb()).param("error", s.lastError)
            .param("now", now.toDb()).update()
    }

    fun recipients(): List<Recipient> = jdbc.sql("select * from telegram_recipient order by linked_at, id").query(::recipient).list()

    fun recipientByChat(chatId: Long): Recipient? =
        jdbc.sql("select * from telegram_recipient where chat_id = :c").param("c", chatId).query(::recipient).optional().orElse(null)

    fun addRecipient(r: Recipient) {
        jdbc.sql("delete from telegram_recipient where chat_id = :c").param("c", r.chatId).update()
        jdbc.sql(
            "insert into telegram_recipient (id, staff_id, staff_name, chat_id, language, linked_at) values (:id, :staff, :name, :chat, :lang, :at)",
        ).param("id", r.id).param("staff", r.staffId).param("name", r.staffName).param("chat", r.chatId).param("lang", r.language)
            .param("at", r.linkedAt.toDb()).update()
    }

    fun removeRecipient(id: UUID): Recipient? {
        val r = jdbc.sql("select * from telegram_recipient where id = :id").param("id", id).query(::recipient).optional().orElse(null) ?: return null
        jdbc.sql("delete from telegram_recipient where id = :id").param("id", id).update()
        return r
    }

    fun removeRecipientsOf(staffIds: Collection<UUID>): Int =
        if (staffIds.isEmpty()) 0 else jdbc.sql("delete from telegram_recipient where staff_id = any(:ids)").param("ids", staffIds.toTypedArray()).update()

    fun saveCode(c: LinkCode) {
        jdbc.sql("delete from telegram_link_code where staff_id = :s or expires_at < :at").param("s", c.staffId).param("at", c.expiresAt.minusSeconds(3600).toDb()).update()
        jdbc.sql("insert into telegram_link_code (code, staff_id, staff_name, language, expires_at) values (:c, :s, :n, :l, :e)")
            .param("c", c.code).param("s", c.staffId).param("n", c.staffName).param("l", c.language).param("e", c.expiresAt.toDb()).update()
    }

    /** One-time: the code is removed when used. */
    fun takeCode(code: String, now: Instant): LinkCode? {
        val c = jdbc.sql("select * from telegram_link_code where code = :c and expires_at > :now").param("c", code).param("now", now.toDb())
            .query { rs, _ -> LinkCode(rs.getString("code"), rs.uuid("staff_id"), rs.getString("staff_name"), rs.getString("language"), rs.instant("expires_at")) }
            .optional().orElse(null) ?: return null
        jdbc.sql("delete from telegram_link_code where code = :c").param("c", code).update()
        return c
    }

    private fun recipient(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) =
        Recipient(rs.uuid("id"), rs.uuid("staff_id"), rs.getString("staff_name"), rs.getLong("chat_id"), rs.getString("language"), rs.instant("linked_at"))
}
