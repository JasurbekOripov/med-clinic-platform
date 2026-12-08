package uz.medclinic.clinic.operations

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

class OperationApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var surgeon: StaffMember
    private lateinit var doctor: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var room: String
    private lateinit var patientId: String

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        surgeon = createStaff("surgeon", RoleTemplate.SURGEON)
        doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        room = id(post("/api/v1/operations/rooms", """{"name":"1-operatsion xona"}""", admin).andExpect { status { isCreated() } })
        patientId = id(post("/api/v1/patients", """{"lastName":"Karimov","firstName":"Aziz","gender":"MALE","birthDate":"1980-01-01","phone":"901234567"}""", reception))
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun id(r: ResultActionsDsl): String = json(r).path("id").asString()

    // The test clock is 2026-11-25T06:00Z (11:00 in Tashkent).
    private fun plan(at: String, minutes: Int = 60, procedure: String = "Appendektomiya") =
        """{"patientId":"$patientId","roomId":"$room","plannedAt":"$at","durationMin":$minutes,"procedure":"$procedure",
            "surgeonId":"${surgeon.id}","assistants":"Aliyev B.","anesthesiologistId":"${doctor.id}","anesthesia":"GENERAL"}"""

    @Test
    fun `reception plans, the room cannot be double-booked, the surgeon closes it with a protocol`() {
        val op = json(post("/api/v1/operations", plan("2026-11-25T05:00:00Z"), reception).andExpect { status { isCreated() } })
        assertThat(op.path("surgeonName").asString()).isEqualTo("Test Surgeon")
        assertThat(op.path("roomName").asString()).isEqualTo("1-operatsion xona")
        assertThat(op.path("status").asString()).isEqualTo("PLANNED")
        post("/api/v1/operations", plan("2026-11-25T05:30:00Z", procedure = "Xolesistektomiya"), reception).andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("operation.room_busy") }
            jsonPath("$.params.procedure") { value("Appendektomiya") }
        }
        // Back to back is fine.
        post("/api/v1/operations", plan("2026-11-25T06:00:00Z", procedure = "Gerniotomiya"), reception).andExpect { status { isCreated() } }
        post("/api/v1/operations", plan("2026-11-25T08:00:00Z"), cashier).andExpect { status { isForbidden() } }

        val opId = op.path("id").asString()
        // Only someone with OPERATIONS_WORK closes it; times and the protocol are required.
        post("/api/v1/operations/$opId/done", """{"startedAt":"2026-11-25T05:05:00Z","endedAt":"2026-11-25T05:50:00Z","protocol":"Bayonnoma","version":0}""", reception)
            .andExpect { status { isForbidden() } }
        post("/api/v1/operations/$opId/done", """{"startedAt":"2026-11-25T05:50:00Z","endedAt":"2026-11-25T05:05:00Z","protocol":" ","version":0}""", surgeon).andExpect {
            jsonPath("$.fieldErrors[*].field") { value(org.hamcrest.Matchers.containsInAnyOrder("endedAt", "protocol")) }
        }
        post("/api/v1/operations/$opId/done", """{"startedAt":"2026-11-25T05:05:00Z","endedAt":"2026-11-25T05:50:00Z","protocol":"Kesim, olib tashlandi, tikildi.","version":0}""", surgeon)
            .andExpect {
                status { isOk() }
                jsonPath("$.status") { value("DONE") }
                jsonPath("$.protocolEditable") { value(true) }
            }
        // Done is a record: no re-planning, no cancelling; the protocol can still be corrected the same day.
        mockMvc.put("/api/v1/operations/$opId") { with(asStaff(reception)); contentType = MediaType.APPLICATION_JSON; content = plan("2026-11-26T05:00:00Z").dropLast(1) + ""","version":1}""" }
            .andExpect { jsonPath("$.code") { value("operation.not_planned") } }
        post("/api/v1/operations/$opId/cancel", """{"reason":"Xato","version":1}""", reception).andExpect { jsonPath("$.code") { value("operation.not_planned") } }
        mockMvc.put("/api/v1/operations/$opId/protocol") { with(asStaff(surgeon)); contentType = MediaType.APPLICATION_JSON; content = """{"protocol":"Tuzatilgan bayonnoma","version":1}""" }
            .andExpect { status { isOk() }; jsonPath("$.protocol") { value("Tuzatilgan bayonnoma") } }

        mockMvc.get("/api/v1/operations?from=2026-11-25&to=2026-11-25") { with(asStaff(surgeon)) }.andExpect { jsonPath("$.length()") { value(2) } }
        mockMvc.get("/api/v1/operations?patientId=$patientId") { with(asStaff(reception)) }.andExpect { jsonPath("$[0].patient.fullName") { value("Karimov Aziz") } }
        val audited = jdbc.sql("select count(*) from audit_log where entity_type = 'operation'").query(Long::class.java).single()
        assertThat(audited).isEqualTo(4) // planned ×2, done, protocol edited
    }

    @Test
    fun `cancelling needs a reason and frees the room, a room with planned operations cannot be deleted`() {
        val op = json(post("/api/v1/operations", plan("2026-11-26T05:00:00Z"), reception))
        mockMvc.delete("/api/v1/operations/rooms/$room?version=0") { with(asStaff(admin)) }.andExpect { jsonPath("$.code") { value("operation.room_in_use") } }
        post("/api/v1/operations/${op.path("id").asString()}/cancel", """{"reason":" ","version":0}""", reception).andExpect { jsonPath("$.fieldErrors[0].field") { value("reason") } }
        post("/api/v1/operations/${op.path("id").asString()}/cancel", """{"reason":"Bemor kelmadi","version":0}""", reception).andExpect { jsonPath("$.status") { value("CANCELLED") } }
        post("/api/v1/operations", plan("2026-11-26T05:00:00Z"), reception).andExpect { status { isCreated() } }
        post("/api/v1/operations/rooms", """{"name":"2-xona"}""", reception).andExpect { status { isForbidden() } }
    }
}
