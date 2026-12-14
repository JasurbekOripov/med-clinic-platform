package uz.medclinic.clinic.reports

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.reports.telegram.BotUpdate
import uz.medclinic.clinic.reports.telegram.TelegramApi
import uz.medclinic.clinic.reports.telegram.TelegramException
import uz.medclinic.clinic.reports.telegram.TelegramService
import uz.medclinic.clinic.support.IntegrationTest

/** Telegram itself is replaced by an in-memory fake: no internet, and every message the bot sends is inspected. */
class FakeTelegram : TelegramApi {
    val inbox = ArrayDeque<BotUpdate>()
    val sent = mutableListOf<Pair<Long, String>>()
    private var nextId = 1L

    fun say(chatId: Long, text: String) = inbox.addLast(BotUpdate(nextId++, chatId, text))

    override fun botUsername(token: String): String = if (token.startsWith("123456:")) "clinic_test_bot" else throw TelegramException("telegram.unauthorized")

    override fun updates(token: String, offset: Long): List<BotUpdate> = inbox.filter { it.updateId >= offset }.also { inbox.clear() }

    override fun send(token: String, chatId: Long, text: String) {
        sent += chatId to text
    }
}

@TestConfiguration(proxyBeanMethods = false)
class FakeTelegramConfig {
    @Bean
    @Primary
    fun fakeTelegram() = FakeTelegram()
}

@Import(FakeTelegramConfig::class)
class TelegramBotTest : IntegrationTest() {
    @Autowired private lateinit var bot: TelegramService
    @Autowired private lateinit var telegram: FakeTelegram
    private lateinit var admin: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var reception: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        telegram.inbox.clear()
        telegram.sent.clear()
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private val token = "123456:" + "A".repeat(35)

    private fun connect() {
        mockMvc.put("/api/v1/reports/telegram/token") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"token":"$token"}""" }
            .andExpect { status { isOk() } }
    }

    @Test
    fun `the admin connects the bot, the token is checked, stored encrypted and never shown`() {
        mockMvc.put("/api/v1/reports/telegram/token") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"token":"999999:${"B".repeat(35)}"}""" }
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("telegram.unauthorized") } }
        mockMvc.put("/api/v1/reports/telegram/token") { with(asStaff(cashier)); contentType = MediaType.APPLICATION_JSON; content = """{"token":"$token"}""" }
            .andExpect { status { isForbidden() } }
        connect()
        val status = mockMvc.get("/api/v1/reports/telegram") { with(asStaff(admin)) }.andExpect {
            jsonPath("$.configured") { value(true) }
            jsonPath("$.botUsername") { value("clinic_test_bot") }
        }.andReturn().response.contentAsString
        assertThat(status).doesNotContain(token)
        val stored = jdbc.sql("select token from telegram_settings").query(ByteArray::class.java).single()
        assertThat(String(stored, Charsets.ISO_8859_1)).doesNotContain("AAAAAAAAAA")
        val audit = jdbc.sql("select coalesce(string_agg(cast(after as text), ''), '') from audit_log where action like 'telegram.%'").query(String::class.java).single()
        assertThat(audit).doesNotContain(token)
    }

    @Test
    fun `staff link with a one-time code, ask for today's totals, and receive the daily summary once`() {
        connect()
        post("/api/v1/reports/telegram/link-code", """{"language":"ru"}""", cashier).andExpect { status { isForbidden() } }
        val code = json(post("/api/v1/reports/telegram/link-code", """{"language":"ru"}""", admin)).path("code").asString()

        telegram.say(555, "/start $code")
        telegram.say(-100, "/bugun") // a group: ignored
        bot.poll()
        assertThat(telegram.sent.single().first).isEqualTo(555L)
        assertThat(telegram.sent.single().second).contains("Telegram подключён")

        // The code was one-time.
        telegram.say(777, "/start $code")
        bot.poll()
        // An unknown chat has no language yet: it is answered in the default one (Uzbek, Latin).
        assertThat(telegram.sent.last().first).isEqualTo(777L)
        assertThat(telegram.sent.last().second).startsWith("Kod notoʻgʻri yoki eskirgan")

        // A payment of 150 000 shows up in /bugun; an unlinked chat gets nothing but a hint.
        val group = json(post("/api/v1/catalog/groups", """{"name":"Xizmatlar"}""", admin)).path("id").asString()
        val service = json(post("/api/v1/catalog/services", """{"groupId":"$group","name":"UZI","price":150000}""", admin)).path("id").asString()
        val patient = json(post("/api/v1/patients", """{"lastName":"Karimov","firstName":"Aziz","gender":"MALE","birthDate":"1980-01-01","phone":"901234567"}""", reception)).path("id").asString()
        val visit = json(post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service"}]}""", reception))
        post("/api/v1/cashier/shifts", "{}", cashier)
        post(
            "/api/v1/cashier/payments",
            """{"visitId":"${visit.path("id").asString()}","itemIds":["${visit.path("items")[0].path("id").asString()}"],"method":"CARD","amount":150000}""",
            cashier,
        ).andExpect { status { isCreated() } }
        telegram.sent.clear()
        telegram.say(555, "/bugun")
        telegram.say(888, "/bugun")
        bot.poll()
        val (chat, text) = telegram.sent.first()
        assertThat(chat).isEqualTo(555L)
        assertThat(text).contains("150 000").contains("UZI").doesNotContain("Karimov")
        assertThat(telegram.sent[1].first).isEqualTo(888L)
        assertThat(telegram.sent[1].second).doesNotContain("150 000")

        // Daily: the test clock is 11:00 in Tashkent; a 10:00 schedule sends now, and only once that day.
        mockMvc.put("/api/v1/reports/telegram/schedule") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"enabled":true,"dailyTime":"10:00"}""" }
            .andExpect { status { isOk() } }
        telegram.sent.clear()
        bot.daily()
        bot.daily()
        assertThat(telegram.sent).hasSize(1)
        assertThat(telegram.sent.single().second).contains("150 000")
    }
}
