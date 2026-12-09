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

class PayrollApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var cardio: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        cardio = createStaff("cardio", RoleTemplate.DOCTOR)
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
        val service = json(post("/api/v1/catalog/services", """{"groupId":"$group","name":"Konsultatsiya","price":150000,"perDoctor":true}""")).path("id").asString()
        val patient = json(post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1950-01-01","phone":"901234567"}""", reception)).path("id").asString()
        val visit = json(post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service","doctorId":"${cardio.id}"}]}""", reception))
        post("/api/v1/cashier/payments", """{"visitId":"${visit.path("id").asString()}","itemIds":["${visit.path("items")[0].path("id").asString()}"],"method":"CASH","amount":150000}""", cashier)
            .andExpect { status { isCreated() } }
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
            assertThat(sh.getRow(0).getCell(8).stringCellValue).isEqualTo("К выплате")
            // Only people with money this month: the cashier and the cardiologist, then the total row.
            assertThat(sh.lastRowNum).isEqualTo(3)
            assertThat(sh.getRow(3).getCell(8).numericCellValue).isEqualTo((3_000_000 + 5_000_000 + 500_000 - 1_000_000).toDouble())
        }
        assertThat(jdbc.sql("select count(*) from audit_log where action like 'salary.%'").query(Long::class.java).single()).isEqualTo(7)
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
