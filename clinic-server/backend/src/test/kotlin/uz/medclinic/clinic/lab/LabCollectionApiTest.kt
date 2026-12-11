package uz.medclinic.clinic.lab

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

/** Tube names and colours are arbitrary test data; the lab chooses its own. */
class LabCollectionApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var lab: StaffMember
    private lateinit var nurse: StaffMember
    private lateinit var serum: String
    private lateinit var edta: String
    private lateinit var alt: String
    private lateinit var ast: String
    private lateinit var cbc: String
    private lateinit var patientId: String

    private val altRow = "00000000-0000-7000-8000-000000000011"
    private val astRow = "00000000-0000-7000-8000-000000000012"
    private val hbRow = "00000000-0000-7000-8000-000000000021"

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        lab = createStaff("lab", RoleTemplate.LAB)
        nurse = createStaff("nurse", RoleTemplate.NURSE)
        val group = id(post("/api/v1/catalog/groups", """{"name":"Laboratoriya"}""", admin))
        alt = service(group, "ALT")
        ast = service(group, "AST")
        cbc = service(group, "Umumiy qon tahlili")
        serum = id(post("/api/v1/lab/tubes", """{"name":"Zardob","color":"GOLD"}""", lab).andExpect { status { isCreated() } })
        edta = id(post("/api/v1/lab/tubes", """{"name":"EDTA","color":"LAVENDER"}""", lab))
        post(
            "/api/v1/lab/templates",
            """{"name":"Biokimyo","tubeTypeId":"$serum","services":[{"serviceId":"$alt","rowIds":["$altRow"]},{"serviceId":"$ast","rowIds":["$astRow"]}],
                "rows":[{"id":"$altRow","kind":"NUMBER","name":"ALT"},{"id":"$astRow","kind":"NUMBER","name":"AST"}]}""",
            lab,
        ).andExpect { status { isCreated() } }
        post(
            "/api/v1/lab/templates",
            """{"name":"UAK","tubeTypeId":"$edta","services":[{"serviceId":"$cbc"}],"rows":[{"id":"$hbRow","kind":"NUMBER","name":"Gemoglobin"}]}""",
            lab,
        ).andExpect { status { isCreated() } }
        patientId = id(post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1990-03-01","phone":"901234567"}""", reception))
        post("/api/v1/cashier/shifts", "{}", cashier).andExpect { status { isCreated() } }
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun id(r: ResultActionsDsl): String = json(r).path("id").asString()

    private fun service(group: String, name: String) = id(post("/api/v1/catalog/services", """{"groupId":"$group","name":"$name","price":30000}""", admin))

    private fun JsonNode.strings(f: (JsonNode) -> JsonNode): List<String> = (0 until size()).map { f(this[it]).asString() }

    private fun collection(): JsonNode = json(mockMvc.get("/api/v1/lab/collection") { with(asStaff(nurse)) })

    private fun payVisit(vararg services: String) {
        val v = json(post("/api/v1/visits", """{"patientId":"$patientId","services":[${services.joinToString { """{"serviceId":"$it"}""" }}]}""", reception))
        val items = (0 until v.path("items").size()).joinToString { "\"${v.path("items")[it].path("id").asString()}\"" }
        post("/api/v1/cashier/payments", """{"visitId":"${v.path("id").asString()}","itemIds":[$items],"method":"CASH","amount":${v.path("total").asLong()}}""", cashier)
            .andExpect { status { isCreated() } }
    }

    @Test
    fun `the lab names its tubes, only the lab manages them, a form takes only a live tube`() {
        post("/api/v1/lab/tubes", """{"name":"zardob","color":"RED"}""", lab).andExpect { jsonPath("$.code") { value("lab.tube_exists") } }
        post("/api/v1/lab/tubes", """{"name":"Siydik"}""", lab).andExpect { jsonPath("$.fieldErrors[0].field") { value("color") } }
        post("/api/v1/lab/tubes", """{"name":"Siydik","color":"WHITE"}""", nurse).andExpect { status { isForbidden() } }
        post("/api/v1/lab/templates", """{"name":"X","tubeTypeId":"$patientId","rows":[{"id":"$hbRow","kind":"NUMBER","name":"X"}]}""", lab)
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("lab.unknown_tube") } }
        mockMvc.delete("/api/v1/lab/tubes/$serum?version=0") { with(asStaff(lab)) }.andExpect { jsonPath("$.code") { value("lab.tube_in_use") } }
    }

    @Test
    fun `tests of a visit are grouped by tube, the nurse marks a tube and every test in it is collected`() {
        payVisit(alt, ast, cbc)
        mockMvc.get("/api/v1/lab/collection") { with(asStaff(cashier)) }.andExpect { status { isForbidden() } }

        val visit = collection().also { assertThat(it.size()).isEqualTo(1) }[0]
        assertThat(visit.path("patient").path("fullName").asString()).contains("Karimova")
        val tubes = visit.path("tubes")
        assertThat(tubes.strings { it.path("tubeName") }).containsExactly("EDTA", "Zardob")
        assertThat(tubes[1].path("services").strings { it }).containsExactly("ALT", "AST")
        assertThat(tubes[1].path("color").asString()).isEqualTo("GOLD")

        val serumResults = tubes[1].path("resultIds").toString()
        val after = json(post("/api/v1/lab/collection", """{"resultIds":$serumResults}""", nurse))[0].path("tubes")
        assertThat(after.strings { it.path("collected") }).containsExactly("false", "true")
        assertThat(after[1].path("collectedByName").asString()).isEqualTo("Test Nurse")
        assertThat(after[1].path("canUndo").asBoolean()).isTrue()
        // Marking again keeps the first time.
        post("/api/v1/lab/collection", """{"resultIds":$serumResults}""", nurse).andExpect { status { isOk() } }

        val work = json(mockMvc.get("/api/v1/lab/work") { with(asStaff(lab)) })
        val bio = (0 until work.size()).map { work[it] }.single { it.path("serviceName").asString() == "ALT, AST" }
        assertThat(bio.path("collectedAt").isNull).isFalse()

        // The lab enters the blood count without anyone marking its tube: entering values marks it collected.
        val uak = (0 until work.size()).map { work[it] }.single { it.path("serviceName").asString() == "Umumiy qon tahlili" }
        mockMvc.put("/api/v1/lab/results/${uak.path("id").asString()}") {
            with(asStaff(lab)); contentType = MediaType.APPLICATION_JSON
            content = """{"values":{"$hbRow":{"number":130}},"version":${uak.path("version").asInt()}}"""
        }.andExpect { jsonPath("$.collectedByName") { value("Test Lab") } }

        // Undo is for mistakes before the lab starts: fine for the serum tube, refused for the blood count.
        val now = collection()[0].path("tubes")
        assertThat(now.strings { it.path("canUndo") }).containsExactly("false", "true")
        post("/api/v1/lab/collection/undo", """{"resultIds":${now[0].path("resultIds")}}""", nurse).andExpect { jsonPath("$.code") { value("lab.sample_in_work") } }
        val undone = json(post("/api/v1/lab/collection/undo", """{"resultIds":$serumResults}""", nurse))[0].path("tubes")
        // The serum tube is to collect again and comes first.
        assertThat(undone.strings { it.path("tubeName") }).containsExactly("Zardob", "EDTA")
        assertThat(undone[0].path("collected").asBoolean()).isFalse()
        post("/api/v1/lab/collection", """{"resultIds":[]}""", nurse).andExpect { status { isBadRequest() } }
        val audited = jdbc.sql("select count(*) from audit_log where action = 'lab_result.collected'").query(Long::class.java).single()
        assertThat(audited).isEqualTo(1) // the ALT+AST result once; marking again and marking by entering values add none
    }
}
