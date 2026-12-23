package uz.medclinic.clinic.reports

import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest

class ReportApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var cardio: StaffMember
    private lateinit var neuro: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        cardio = createStaff("cardio", RoleTemplate.DOCTOR)
        neuro = createStaff("neuro", RoleTemplate.DOCTOR)
        post("/api/v1/cashier/shifts", "{}", cashier)
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun id(r: ResultActionsDsl): String = json(r).path("id").asString()

    private fun pay(visit: JsonNode, method: String) {
        val items = (0 until visit.path("items").size()).joinToString { "\"${visit.path("items")[it].path("id").asString()}\"" }
        post("/api/v1/cashier/payments", """{"visitId":"${visit.path("id").asString()}","itemIds":[$items],"method":"$method","amount":${visit.path("total").asLong()}}""", cashier)
            .andExpect { status { isCreated() } }
    }

    @Test
    fun `money, doctors' pay and agents' fees for a period, and the Excel file`() {
        val cons = id(post("/api/v1/catalog/groups", """{"name":"Konsultatsiyalar"}""", admin))
        val lab = id(post("/api/v1/catalog/groups", """{"name":"Laboratoriya"}""", admin))
        val consultation = id(post("/api/v1/catalog/services", """{"groupId":"$cons","name":"Konsultatsiya","price":150000,"perDoctor":true,"doctorPrices":[{"staffId":"${cardio.id}","price":150000},{"staffId":"${neuro.id}","price":150000}],"doctorIds":["${cardio.id}","${neuro.id}"]}""", admin))
        val blood = id(post("/api/v1/catalog/services", """{"groupId":"$lab","name":"Qon tahlili","price":40000}""", admin))
        val discount = id(post("/api/v1/catalog/discounts", """{"name":"Nafaqaxoʻr","percent":10}""", admin))
        val agent = id(post("/api/v1/agents", """{"name":"Dr. Rahimov","fee":50000}""", admin))
        val p1 = id(post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1950-01-01","phone":"901234567"}""", reception))
        val p2 = id(post("/api/v1/patients", """{"lastName":"Aliyev","firstName":"Vali","gender":"MALE","birthDate":"1980-01-01","phone":"931112233"}""", reception))

        // Visit 1: agent + 10% discount, cardiologist 150 000 → 135 000, blood 40 000 → 36 000, paid in cash.
        pay(json(post("/api/v1/visits", """{"patientId":"$p1","discountTypeId":"$discount","agentId":"$agent","services":[{"serviceId":"$consultation","doctorId":"${cardio.id}"},{"serviceId":"$blood"}]}""", reception)), "CASH")
        // Visit 2: neurologist 150 000 by card, then refunded (Admin) and paid out in cash.
        val v2 = json(post("/api/v1/visits", """{"patientId":"$p2","services":[{"serviceId":"$consultation","doctorId":"${neuro.id}"}]}""", reception))
        pay(v2, "CARD")
        val refund = id(post("/api/v1/cashier/refunds", """{"visitItemId":"${v2.path("items")[0].path("id").asString()}","reason":"Shifokor kelmadi"}""", admin))
        post("/api/v1/cashier/refunds/$refund/pay-out", """{"version":0}""", cashier)
        post("/api/v1/cashier/shifts/current/expenses", """{"recipientName":"Suv","amount":20000,"comment":"Ichimlik suvi"}""", cashier)

        mockMvc.put("/api/v1/reports/doctor-pay/${cardio.id}") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"kind":"PERCENT","value":30}""" }
            .andExpect { status { isOk() } }
        mockMvc.put("/api/v1/reports/doctor-pay/${neuro.id}") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"kind":"FIXED","value":50000}""" }
        mockMvc.put("/api/v1/reports/doctor-pay/${neuro.id}") { with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"kind":"PERCENT","value":150}""" }
            .andExpect { status { isBadRequest() } }

        mockMvc.get("/api/v1/reports?from=2026-11-25&to=2026-11-25") { with(asStaff(admin)) }.andExpect {
            jsonPath("$.totals.payments") { value(2) }
            jsonPath("$.totals.cash") { value(171000) }
            jsonPath("$.totals.card") { value(150000) }
            jsonPath("$.totals.gross") { value(340000) }
            jsonPath("$.totals.discount") { value(19000) }
            jsonPath("$.totals.refunds") { value(150000) }
            jsonPath("$.totals.expenses") { value(20000) }
            jsonPath("$.totals.net") { value(151000) }
            jsonPath("$.totals.newPatients") { value(2) }
            jsonPath("$.days[0].income") { value(321000) }
            // Refunded services are not income of the service or the doctor.
            jsonPath("$.services.length()") { value(2) }
            jsonPath("$.services[0].serviceName") { value("Konsultatsiya") }
            jsonPath("$.services[0].net") { value(135000) }
            jsonPath("$.doctors.length()") { value(1) }
            jsonPath("$.doctors[0].doctorName") { value("Test Cardio") }
            jsonPath("$.doctors[0].earnings") { value(40500) }
            jsonPath("$.agents[0].agentName") { value("Dr. Rahimov") }
            jsonPath("$.agents[0].paidVisits") { value(1) }
            jsonPath("$.agents[0].owed") { value(50000) }
        }
        mockMvc.get("/api/v1/reports?from=2026-11-26&to=2026-11-30") { with(asStaff(admin)) }.andExpect { jsonPath("$.totals.payments") { value(0) } }

        val xlsx = mockMvc.get("/api/v1/reports/export?from=2026-11-25&to=2026-11-25&lang=ru") { with(asStaff(admin)) }.andReturn().response
        assertThat(xlsx.contentType).contains("spreadsheetml")
        XSSFWorkbook(xlsx.contentAsByteArray.inputStream()).use { wb ->
            assertThat((0 until wb.numberOfSheets).map(wb::getSheetName)).containsExactly("Итого", "Дни", "Услуги", "Врачи", "Агенты")
            assertThat(wb.getSheet("Врачи").getRow(1).getCell(4).numericCellValue).isEqualTo(40500.0)
        }
    }

    @Test
    fun `only the admin sees reports`() {
        mockMvc.get("/api/v1/reports?from=2026-11-25&to=2026-11-25") { with(asStaff(cashier)) }.andExpect { status { isForbidden() } }
        mockMvc.get("/api/v1/reports?from=2026-11-25&to=2026-11-25") { with(asStaff(cardio)) }.andExpect { status { isForbidden() } }
        mockMvc.get("/api/v1/reports?from=2026-11-25&to=2024-11-25") { with(asStaff(admin)) }.andExpect { status { isBadRequest() } }
        mockMvc.get("/api/v1/reports/doctor-pay") { with(asStaff(admin)) }.andExpect { jsonPath("$.length()") { value(2) } }
    }

    @Test
    fun `the owner's dashboard shows today, the month, rankings, beds and operations`() {
        val group = id(post("/api/v1/catalog/groups", """{"name":"Xizmatlar"}""", admin))
        val uzi = id(post("/api/v1/catalog/services", """{"groupId":"$group","name":"UZI","price":120000}""", admin))
        post("/api/v1/inpatient/wards", """{"name":"1-palata","beds":4,"price":200000}""", admin).andExpect { status { isCreated() } }
        val patient = id(post("/api/v1/patients", """{"lastName":"Karimov","firstName":"Aziz","gender":"MALE","birthDate":"1980-01-01","phone":"901234567"}""", reception))
        pay(json(post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$uzi"}]}""", reception)), "CARD")

        mockMvc.get("/api/v1/reports/dashboard") { with(asStaff(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.today") { value("2026-11-25") }
            jsonPath("$.todayTotals.income") { value(120000) }
            jsonPath("$.todayTotals.card") { value(120000) }
            jsonPath("$.yesterdayIncome") { value(0) }
            jsonPath("$.todayNewPatients") { value(1) }
            jsonPath("$.monthTotals.income") { value(120000) }
            jsonPath("$.last30Days.length()") { value(30) }
            jsonPath("$.last30Days[29].income") { value(120000) }
            jsonPath("$.topServices[0].name") { value("UZI") }
            jsonPath("$.beds.total") { value(4) }
            jsonPath("$.beds.occupied") { value(0) }
            jsonPath("$.operations.planned") { value(0) }
        }
        mockMvc.get("/api/v1/reports/dashboard") { with(asStaff(cashier)) }.andExpect { status { isForbidden() } }
    }
}

