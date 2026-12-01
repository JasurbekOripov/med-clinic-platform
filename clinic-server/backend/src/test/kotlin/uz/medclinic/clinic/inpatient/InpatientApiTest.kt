package uz.medclinic.clinic.inpatient

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest
import java.time.Duration
import java.time.Instant

class InpatientApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var doctor: StaffMember
    private lateinit var nurse: StaffMember
    private lateinit var ward: String
    private lateinit var patientId: String

    @BeforeEach
    fun setUp() {
        pairClinic()
        // 15:00 in Tashkent: afternoon admission
        clock.set(Instant.parse("2026-11-27T10:00:00Z"))
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        nurse = createStaff("nurse", RoleTemplate.NURSE)
        val group = id(post("/api/v1/catalog/groups", """{"name":"Statsionar"}""", admin))
        val bedDay = id(post("/api/v1/catalog/services", """{"groupId":"$group","name":"Palata standart — 1 kun","price":200000}""", admin))
        ward = id(post("/api/v1/inpatient/wards", """{"name":"3-palata","beds":2,"serviceId":"$bedDay"}""", admin).andExpect { status { isCreated() } })
        patientId = id(post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1960-01-01","phone":"901234567"}""", reception))
        post("/api/v1/cashier/shifts", "{}", cashier)
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun id(r: ResultActionsDsl): String = json(r).path("id").asString()

    private fun board(as_: StaffMember) = json(mockMvc.get("/api/v1/inpatient/board") { with(asStaff(as_)) })

    private fun payAll(visitId: String) {
        val visit = json(mockMvc.get("/api/v1/visits/$visitId") { with(asStaff(reception)) })
        val unpaid = (0 until visit.path("items").size()).map { visit.path("items")[it] }.filter { it.path("status").asString() == "UNPAID" }
        post(
            "/api/v1/cashier/payments",
            """{"visitId":"$visitId","itemIds":[${unpaid.joinToString { "\"${it.path("id").asString()}\"" }}],"method":"CASH","amount":${unpaid.sumOf { it.path("amount").asLong() }}}""",
            cashier,
        ).andExpect { status { isCreated() } }
    }

    @Test
    fun `reception admits, doctors see the patient after the first paid bed-day, discharge bills the noon-rule days`() {
        val stay = json(post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":1,"days":3}""", reception).andExpect { status { isCreated() } })
        post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":2}""", reception)
            .andExpect { jsonPath("$.code") { value("stay.already_admitted") } }
        assertThat(board(reception)[0].path("beds")[0].path("stay").path("patient").path("fullName").asString()).isEqualTo("Karimova Dilnoza")
        assertThat(board(doctor)[0].path("beds")[0].path("stay").isNull).isTrue()

        val visitId = stay.path("visitId").asString()
        payAll(visitId)
        assertThat(board(doctor)[0].path("beds")[0].path("stay").path("paidDays").asInt()).isEqualTo(3)

        val stayId = stay.path("id").asString()
        post("/api/v1/inpatient/stays/$stayId/notes", """{"kind":"INSTRUCTION","text":"Kuniga 2 marta AQB oʻlchash"}""", doctor).andExpect { status { isCreated() } }
        post("/api/v1/inpatient/stays/$stayId/notes", """{"kind":"INSTRUCTION","text":"x"}""", nurse).andExpect { status { isForbidden() } }
        post("/api/v1/inpatient/stays/$stayId/notes", """{"kind":"NURSE_NOTE","text":"Bajarildi 14:30"}""", nurse)
            .andExpect { jsonPath("$.notes.length()") { value(2) } }

        // Discharged two days later at 11:00 Tashkent → 2 bed-days used of 3 paid: nothing to cancel (the extra one is paid).
        clock.set(Instant.parse("2026-11-29T06:00:00Z"))
        post("/api/v1/inpatient/stays/$stayId/discharge", """{"version":0}""", reception).andExpect {
            jsonPath("$.status") { value("DISCHARGED") }
            jsonPath("$.usedDays") { value(2) }
            jsonPath("$.paidDays") { value(3) }
        }
        assertThat(board(reception)[0].path("beds")[0].path("stay").isNull).isTrue()
    }

    @Test
    fun `discharge adds missing days and cancels unpaid extra days`() {
        val stay = json(post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":2,"days":1}""", reception))
        val stayId = stay.path("id").asString()
        post("/api/v1/inpatient/stays/$stayId/days", """{"days":5,"version":0}""", reception).andExpect { jsonPath("$.billedDays") { value(6) } }
        clock.advance(Duration.ofDays(3)) // 30 Nov 15:00 → 4 bed-days by the noon rule
        post("/api/v1/inpatient/stays/$stayId/discharge", """{"version":1}""", reception).andExpect {
            jsonPath("$.usedDays") { value(4) }
            jsonPath("$.billedDays") { value(4) }
            jsonPath("$.unpaidDays") { value(4) }
        }
        val visit = json(mockMvc.get("/api/v1/visits/${stay.path("visitId").asString()}") { with(asStaff(reception)) })
        val cancelled = (0 until visit.path("items").size()).map { visit.path("items")[it] }.filter { it.path("status").asString() == "CANCELLED" }
        assertThat(cancelled).hasSize(2).allSatisfy { assertThat(it.path("cancelReason").asString()).isEqualTo("STAY_DISCHARGED") }
        assertThat(visit.path("total").asLong()).isEqualTo(800000)
    }

    @Test
    fun `a bed holds one patient, only the admin sets wards up`() {
        val other = id(post("/api/v1/patients", """{"lastName":"Aliyev","firstName":"Vali","gender":"MALE","birthDate":"1970-01-01","phone":"931112233"}""", reception))
        post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":1}""", reception)
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":1}""", reception).andExpect { jsonPath("$.code") { value("stay.bed_taken") } }
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":3}""", reception).andExpect { jsonPath("$.fieldErrors[0].code") { value("ward.unknown_bed") } }
        post("/api/v1/inpatient/wards", """{"name":"4-palata","beds":2,"serviceId":"$ward"}""", reception).andExpect { status { isForbidden() } }
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":2}""", doctor).andExpect { status { isForbidden() } }
    }
}
