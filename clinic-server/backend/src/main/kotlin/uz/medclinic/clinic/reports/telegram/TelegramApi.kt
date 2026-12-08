package uz.medclinic.clinic.reports.telegram

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** A message sent to the bot. */
data class BotUpdate(val updateId: Long, val chatId: Long, val text: String)

/** Why a call to Telegram failed, as a stable code (never the token or the URL, which contains it). */
class TelegramException(val code: String) : RuntimeException(code)

/** The few Telegram Bot API calls the clinic needs. */
interface TelegramApi {
    /** The bot's @username; fails with `telegram.unauthorized` for a wrong token. */
    fun botUsername(token: String): String
    fun updates(token: String, offset: Long): List<BotUpdate>
    fun send(token: String, chatId: Long, text: String)
}

/**
 * Plain HTTPS calls to the Bot API (short polling: no open long-lived connection, works behind proxies). The clinic
 * server needs outbound access to api.telegram.org; when the internet is down the bot just waits.
 */
@Component
class HttpTelegramApi(
    private val json: JsonMapper,
    @Value("\${clinic.telegram.api-url:https://api.telegram.org}") private val baseUrl: String,
) : TelegramApi {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()

    override fun botUsername(token: String): String = call(token, "getMe", emptyMap()).path("username").asString()

    override fun updates(token: String, offset: Long): List<BotUpdate> =
        call(token, "getUpdates", mapOf("offset" to offset.toString(), "timeout" to "0", "allowed_updates" to "[\"message\"]"))
            .mapNotNull { u ->
                val message = u.path("message")
                if (message.isMissingNode || message.path("chat").isMissingNode) null
                else BotUpdate(u.path("update_id").asLong(), message.path("chat").path("id").asLong(), message.path("text").asString(""))
            }

    override fun send(token: String, chatId: Long, text: String) {
        call(token, "sendMessage", mapOf("chat_id" to chatId.toString(), "text" to text, "disable_web_page_preview" to "true"))
    }

    private fun call(token: String, method: String, params: Map<String, String>): JsonNode {
        if (!TOKEN.matches(token)) throw TelegramException("telegram.bad_token")
        val form = params.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
        val request = HttpRequest.newBuilder(URI.create("$baseUrl/bot$token/$method"))
            .timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(form))
            .build()
        val response = try {
            http.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (_: IOException) {
            throw TelegramException("telegram.unreachable")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw TelegramException("telegram.unreachable")
        }
        when (response.statusCode()) {
            401, 404 -> throw TelegramException("telegram.unauthorized")
            403 -> throw TelegramException("telegram.blocked")
            in 200..299 -> {}
            else -> throw TelegramException("telegram.failed")
        }
        val body = json.readTree(response.body())
        if (!body.path("ok").asBoolean(false)) throw TelegramException("telegram.failed")
        return body.path("result")
    }

    private companion object {
        /** "123456:ABC-..." as issued by @BotFather; anything else is refused before it reaches a URL. */
        val TOKEN = Regex("^\\d{5,15}:[A-Za-z0-9_-]{30,64}$")
    }
}
