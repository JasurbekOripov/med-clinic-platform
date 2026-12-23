package uz.medclinic.clinic.inpatient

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
import java.time.Duration
import java.time.Instant
import java.util.UUID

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
        // The bed-day price is typed in the ward (owner, 2026-12-19): no service in the price list.
        ward = id(post("/api/v1/inpatient/wards", """{"name":"3-palata","beds":2,"price":200000}""", admin).andExpect { status { isCreated() } })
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
    fun `the admin adds floors and puts rooms on them, a floor with rooms cannot be deleted`() {
        post("/api/v1/inpatient/floors", """{"name":"1-qavat","sortOrder":0}""", reception).andExpect { status { isForbidden() } }
        val second = id(post("/api/v1/inpatient/floors", """{"name":"2-qavat","sortOrder":1}""", admin).andExpect { status { isCreated() } })
        val first = id(post("/api/v1/inpatient/floors", """{"name":"1-qavat","sortOrder":0}""", admin))
        post("/api/v1/inpatient/floors", """{"name":"1-QAVAT"}""", admin).andExpect { jsonPath("$.code") { value("floor.name_taken") } }
        post("/api/v1/inpatient/floors", """{"name":" "}""", admin).andExpect { jsonPath("$.fieldErrors[0].field") { value("name") } }
        mockMvc.get("/api/v1/inpatient/floors") { with(asStaff(reception)) }.andExpect {
            jsonPath("$[0].name") { value("1-qavat") }
            jsonPath("$[1].name") { value("2-qavat") }
        }

        post("/api/v1/inpatient/wards", """{"name":"201","beds":2,"price":1,"floorId":"${UUID.randomUUID()}"}""", admin)
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("floor.unknown") } }
        val room = json(post("/api/v1/inpatient/wards", """{"name":"201","beds":2,"price":150000,"floorId":"$second"}""", admin).andExpect { status { isCreated() } })
        assertThat(room.path("floorId").asString()).isEqualTo(second)
        // The ward made before floors moves onto the first floor.
        mockMvc.put("/api/v1/inpatient/wards/$ward") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"3-palata","beds":2,"price":200000,"floorId":"$first","version":0}"""
        }.andExpect { jsonPath("$.floorId") { value(first) } }
        val board = board(reception)
        val floorOf = (0 until board.size()).map { board[it].path("ward") }.associate { it.path("name").asString() to it.path("floorId").asString() }
        assertThat(floorOf).containsEntry("201", second).containsEntry("3-palata", first)

        mockMvc.delete("/api/v1/inpatient/floors/$second?version=0") { with(asStaff(admin)) }.andExpect { jsonPath("$.code") { value("floor.not_empty") } }
        val empty = id(post("/api/v1/inpatient/floors", """{"name":"3-qavat","sortOrder":2}""", admin))
        mockMvc.delete("/api/v1/inpatient/floors/$empty?version=0") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }
        val audited = jdbc.sql("select action from audit_log where entity_type = 'floor'").query(String::class.java).list()
        assertThat(audited).containsExactlyInAnyOrder("floor.created", "floor.created", "floor.created", "floor.deleted")
    }

    @Test
    fun `a bed holds one patient, only the admin sets wards up`() {
        val other = id(post("/api/v1/patients", """{"lastName":"Aliyev","firstName":"Vali","gender":"MALE","birthDate":"1970-01-01","phone":"931112233"}""", reception))
        post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":1}""", reception)
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":1}""", reception).andExpect { jsonPath("$.code") { value("stay.bed_taken") } }
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":3}""", reception).andExpect { jsonPath("$.fieldErrors[0].code") { value("ward.unknown_bed") } }
        post("/api/v1/inpatient/wards", """{"name":"4-palata","beds":2,"price":1}""", reception).andExpect { status { isForbidden() } }
        post("/api/v1/inpatient/stays", """{"patientId":"$other","wardId":"$ward","bedNo":2}""", doctor).andExpect { status { isForbidden() } }
    }

    @Test
    fun `the admin types the bed-day price in the ward, the price list and reception never show it`() {
        mockMvc.get("/api/v1/inpatient/wards") { with(asStaff(admin)) }.andExpect { jsonPath("$[0].price") { value(200000) } }
        val services = json(mockMvc.get("/api/v1/catalog/services") { with(asStaff(reception)) })
        assertThat((0 until services.size()).map { services[it].path("name").asString() }).doesNotContain("3-palata")
        val groups = json(mockMvc.get("/api/v1/catalog/groups") { with(asStaff(admin)) })
        assertThat((0 until groups.size()).map { groups[it].path("area").asString() }).doesNotContain("INPATIENT")
        post("/api/v1/catalog/groups", """{"name":"X","area":"INPATIENT"}""", admin).andExpect { status { isBadRequest() } }

        val stay = json(post("/api/v1/inpatient/stays", """{"patientId":"$patientId","wardId":"$ward","bedNo":1,"days":1}""", reception))
        // A new price applies to the days billed from now on.
        mockMvc.put("/api/v1/inpatient/wards/$ward") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"3-palata","beds":2,"price":250000,"version":0}"""
        }.andExpect { jsonPath("$.price") { value(250000) } }
        post("/api/v1/inpatient/stays/${stay.path("id").asString()}/days", """{"days":1,"version":0}""", reception).andExpect { jsonPath("$.billedDays") { value(2) } }
        val visit = json(mockMvc.get("/api/v1/visits/${stay.path("visitId").asString()}") { with(asStaff(reception)) })
        assertThat((0 until visit.path("items").size()).map { visit.path("items")[it].path("price").asLong() }).containsExactly(200000L, 250000L)
        post("/api/v1/inpatient/wards", """{"name":"5-palata","beds":1}""", admin).andExpect { jsonPath("$.fieldErrors[0].field") { value("price") } }
    }
}
