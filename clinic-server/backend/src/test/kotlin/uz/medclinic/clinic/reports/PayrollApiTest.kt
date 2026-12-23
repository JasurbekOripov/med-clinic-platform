package uz.medclinic.clinic.reports

import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest
import java.time.Instant

class PayrollApiTest : IntegrationTest() {
    private val NOW = Instant.parse("2026-11-25T06:00:00Z")

    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var cardio: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        // Everyone registered on 1 November (08:00 Tashkent), so November is a full month for them.
        clock.set(Instant.parse("2026-11-01T03:00:00Z"))
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        cardio = createStaff("cardio", RoleTemplate.DOCTOR)
        clock.set(NOW)
        post("/api/v1/cashier/shifts", "{}", cashier)
    }

    private fun post(path: String, json: String, as_: StaffMember = admin): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun setPay(staff: StaffMember, json: String) = mockMvc.put("/api/v1/payroll/staff/${staff.id}") {
        with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun sheet(month: String = "2026-11"): JsonNode = json(mockMvc.get("/api/v1/payroll?month=$month") { with(asStaff(admin)) }.andExpect { status { isOk() } })

    private fun line(sheet: JsonNode, staff: StaffMember): JsonNode = sheet.path("lines").first { it.path("staffId").asString() == staff.id.toString() }

    /** A paid 150 000 consultation by the cardiologist on the test day (2026-11-25). */
    private fun paidConsultation() {
        val group = json(post("/api/v1/catalog/groups", """{"name":"Konsultatsiyalar"}""")).path("id").asString()
        val service = json(post("/api/v1/catalog/services", """{"groupId":"$group","name":"Konsultatsiya","price":150000,"perDoctor":true,"doctorPrices":[{"staffId":"${cardio.id}","price":150000}],"doctorIds":["${cardio.id}"]}""")).path("id").asString()
        val patient = json(post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1950-01-01","phone":"901234567"}""", reception)).path("id").asString()
        val visit = json(post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service","doctorId":"${cardio.id}"}]}""", reception))
        post("/api/v1/cashier/payments", """{"visitId":"${visit.path("id").asString()}","itemIds":["${visit.path("items")[0].path("id").asString()}"],"method":"CASH","amount":150000}""", cashier)
            .andExpect { status { isCreated() } }
    }

    @Test
    fun `the doctor who sent a patient to the ward earns their own inpatient rule on the paid bed-days, apart from consultations`() {
        paidConsultation()
        val ward = json(post("/api/v1/inpatient/wards", """{"name":"3-palata","beds":2,"price":200000}""")).path("id").asString()
        val patient = json(post("/api/v1/patients", """{"lastName":"Aliyev","firstName":"Vali","gender":"MALE","birthDate":"1955-01-01","phone":"901112233"}""", reception)).path("id").asString()
        // An unknown doctor is refused; the doctor may also be left empty and chosen later.
        post("/api/v1/inpatient/stays", """{"patientId":"$patient","wardId":"$ward","bedNo":1,"days":3,"doctorId":"${cashier.id}"}""", reception)
            .andExpect { jsonPath("$.fieldErrors[0].field") { value("doctorId") } }
        val stay = json(post("/api/v1/inpatient/stays", """{"patientId":"$patient","wardId":"$ward","bedNo":1,"days":3}""", reception).andExpect { status { isCreated() } })
        assertThat(stay.path("doctorId").isNull).isTrue()

        // Two of the three bed-days are paid.
        val visit = json(mockMvc.get("/api/v1/visits/${stay.path("visitId").asString()}") { with(asStaff(reception)) })
        val two = (0 until 2).map { visit.path("items")[it].path("id").asString() }
        post("/api/v1/cashier/payments", """{"visitId":"${visit.path("id").asString()}","itemIds":[${two.joinToString { "\"$it\"" }}],"method":"CASH","amount":400000}""", cashier)
            .andExpect { status { isCreated() } }

        setPay(cardio, """{"monthly":5000000,"shareKind":"PERCENT","shareValue":30,"inpatientKind":"PERCENT","inpatientValue":101}""")
            .andExpect { jsonPath("$.fieldErrors[0].field") { value("inpatientValue") } }
        setPay(cardio, """{"monthly":5000000,"shareKind":"PERCENT","shareValue":30,"inpatientKind":"FIXED","inpatientValue":50000}""").andExpect { status { isNoContent() } }
        // No doctor on the stay yet: no inpatient pay.
        assertThat(line(sheet(), cardio).path("inpatientShare").asLong()).isZero()

        mockMvc.put("/api/v1/inpatient/stays/${stay.path("id").asString()}/doctor") {
            with(asStaff(reception)); contentType = MediaType.APPLICATION_JSON; content = """{"doctorId":"${cardio.id}","version":0}"""
        }.andExpect { jsonPath("$.doctorName") { value(cardio.profile.fullName) } }

        var c = line(sheet(), cardio)
        assertThat(c.path("inpatientDays").asInt()).isEqualTo(2)
        assertThat(c.path("inpatientNet").asLong()).isEqualTo(400_000)
        assertThat(c.path("inpatientShare").asLong()).isEqualTo(100_000)
        // The consultation share is unchanged: bed-days are not counted as the doctor's services.
        assertThat(c.path("services").asInt()).isEqualTo(1)
        assertThat(c.path("share").asLong()).isEqualTo(45_000)
        assertThat(c.path("total").asLong()).isEqualTo(5_000_000 + 45_000 + 100_000)

        setPay(cardio, """{"monthly":5000000,"inpatientKind":"PERCENT","inpatientValue":10}""")
        c = line(sheet(), cardio)
        assertThat(c.path("inpatientShare").asLong()).isEqualTo(40_000)
        assertThat(c.path("share").asLong()).isZero()

        val xlsx = mockMvc.get("/api/v1/payroll/export?month=2026-11&lang=uz-Latn") { with(asStaff(admin)) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
        XSSFWorkbook(xlsx.inputStream()).use { wb ->
            val sh = wb.getSheetAt(0)
            assertThat(sh.getRow(0).getCell(9).stringCellValue).isEqualTo("Statsionar ulushi")
            assertThat(sh.getRow(sh.lastRowNum).getCell(9).numericCellValue).isEqualTo(40_000.0)
        }
    }

    @Test
    fun `fixed monthly pay by default, a share of services on top, bonus minus advance and fine, and the Excel sheet`() {
        paidConsultation()
        // Everyone is on the sheet from the start, at zero.
        assertThat(line(sheet(), cashier).path("total").asLong()).isZero()

        setPay(cashier, """{"monthly":3000000}""").andExpect { status { isNoContent() } }
        setPay(cardio, """{"monthly":5000000,"shareKind":"PERCENT","shareValue":30}""").andExpect { status { isNoContent() } }
        setPay(cardio, """{"monthly":-1}""").andExpect { status { isBadRequest() } }
        setPay(cardio, """{"monthly":5000000,"shareKind":"PERCENT","shareValue":101}""").andExpect { status { isBadRequest() } }

        post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-11","kind":"BONUS","amount":500000}""").andExpect { status { isCreated() } }
        post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-11","kind":"ADVANCE","amount":1000000,"note":"15-noyabr"}""")
        val fine = json(post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-11","kind":"FINE","amount":100000,"note":"Kechikish"}"""))
        // An advance or a fine must say why.
        post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-11","kind":"FINE","amount":100000}""").andExpect {
            jsonPath("$.fieldErrors[0].field") { value("note") }
        }

        val s = sheet()
        assertThat(s.path("editable").asBoolean()).isTrue()
        val c = line(s, cardio)
        assertThat(c.path("monthly").asLong()).isEqualTo(5_000_000)
        assertThat(c.path("daysWorked").asInt()).isEqualTo(30)
        assertThat(c.path("services").asInt()).isEqualTo(1)
        assertThat(c.path("share").asLong()).isEqualTo(45_000)
        assertThat(c.path("total").asLong()).isEqualTo(5_000_000 + 45_000 + 500_000 - 1_000_000 - 100_000)
        assertThat(line(s, cashier).path("total").asLong()).isEqualTo(3_000_000)
        // The share is the same rule the doctors' report uses.
        mockMvc.get("/api/v1/reports?from=2026-11-25&to=2026-11-25") { with(asStaff(admin)) }.andExpect { jsonPath("$.doctors[0].earnings") { value(45000) } }

        mockMvc.delete("/api/v1/payroll/adjustments/${fine.path("id").asString()}") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }
        assertThat(line(sheet(), cardio).path("fine").asLong()).isZero()

        // Removing the share leaves the fixed pay only.
        setPay(cardio, """{"monthly":5000000}""")
        assertThat(line(sheet(), cardio).path("share").asLong()).isZero()

        val xlsx = mockMvc.get("/api/v1/payroll/export?month=2026-11&lang=ru") { with(asStaff(admin)) }.andExpect { status { isOk() } }.andReturn().response.contentAsByteArray
        XSSFWorkbook(xlsx.inputStream()).use { wb ->
            val sh = wb.getSheetAt(0)
            assertThat(sh.getRow(0).getCell(13).stringCellValue).isEqualTo("К выплате")
            // Only people with money this month: the cashier and the cardiologist, then the total row.
            assertThat(sh.lastRowNum).isEqualTo(3)
            assertThat(sh.getRow(3).getCell(13).numericCellValue).isEqualTo((3_000_000 + 5_000_000 + 500_000 - 1_000_000).toDouble())
        }
        assertThat(jdbc.sql("select count(*) from audit_log where action like 'salary.%'").query(Long::class.java).single()).isEqualTo(7)
    }

    private fun staffPost(path: String, version: Int) = post(path, """{"version":$version}""").andExpect { status { isOk() } }

    @Test
    fun `pay is for the days worked from registration, stops at deactivation and restarts on re-activation`() {
        // Registered on 21 November: 10 of 30 days.
        clock.set(Instant.parse("2026-11-21T05:00:00Z"))
        val newcomer = createStaff("newcomer", RoleTemplate.NURSE)
        clock.set(NOW)
        setPay(newcomer, """{"monthly":3000000}""")
        // Worked 1–10 November, left, came back on 20 November: 10 + 11 = 21 days.
        clock.set(Instant.parse("2026-11-01T03:00:00Z"))
        val returning = createStaff("returning", RoleTemplate.NURSE)
        clock.set(Instant.parse("2026-11-10T12:00:00Z"))
        staffPost("/api/v1/staff/${returning.id}/deactivate", 0)
        clock.set(Instant.parse("2026-11-20T04:00:00Z"))
        staffPost("/api/v1/staff/${returning.id}/activate", 1)
        clock.set(NOW)
        setPay(returning, """{"monthly":3000000}""")
        // The cashier left on 25 November: 1–25 = 25 days.
        staffPost("/api/v1/staff/${cashier.id}/deactivate", 0)
        setPay(cashier, """{"monthly":3000000}""")

        val s = sheet()
        line(s, newcomer).let {
            assertThat(it.path("daysWorked").asInt()).isEqualTo(10)
            assertThat(it.path("daysInMonth").asInt()).isEqualTo(30)
            assertThat(it.path("agreed").asLong()).isEqualTo(3_000_000)
            assertThat(it.path("monthly").asLong()).isEqualTo(1_000_000)
        }
        assertThat(line(s, returning).path("daysWorked").asInt()).isEqualTo(21)
        assertThat(line(s, returning).path("monthly").asLong()).isEqualTo(2_100_000)
        // Gone, but still on November's sheet for the days worked.
        assertThat(line(s, cashier).path("daysWorked").asInt()).isEqualTo(25)
        assertThat(line(s, cashier).path("monthly").asLong()).isEqualTo(2_500_000)
        // Before registration there is nothing to pay.
        assertThat(sheet("2026-10").path("lines").none { it.path("staffId").asString() == newcomer.id.toString() }).isTrue()
    }

    @Test
    fun `old months are history, future months do not exist, and only SALARY_MANAGE sees pay`() {
        post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-09","kind":"BONUS","amount":1}""").andExpect {
            jsonPath("$.code") { value("salary.month_closed") }
        }
        post("/api/v1/payroll/adjustments", """{"staffId":"${cardio.id}","month":"2026-10","kind":"BONUS","amount":1}""").andExpect { status { isCreated() } }
        assertThat(sheet("2026-09").path("editable").asBoolean()).isFalse()
        mockMvc.get("/api/v1/payroll?month=2026-12") { with(asStaff(admin)) }.andExpect { status { isBadRequest() } }
        // Without a month: the server's current month.
        mockMvc.get("/api/v1/payroll") { with(asStaff(admin)) }.andExpect {
            jsonPath("$.month") { value("2026-11") }
            jsonPath("$.currentMonth") { value("2026-11") }
        }
        mockMvc.get("/api/v1/payroll?month=noyabr") { with(asStaff(admin)) }.andExpect { status { isBadRequest() } }
        mockMvc.get("/api/v1/payroll?month=2026-11") { with(asStaff(cashier)) }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/v1/payroll/staff/${cashier.id}") {
            with(asStaff(cardio)); contentType = MediaType.APPLICATION_JSON; content = """{"monthly":99000000}"""
        }.andExpect { status { isForbidden() } }
    }
}
