package uz.medclinic.clinic.catalog

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest

class CatalogApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var doctor: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        doctor = createStaff("cardiologist", RoleTemplate.DOCTOR)
    }

    private fun post(path: String, json: String, as_: StaffMember = admin) = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun createGroup(name: String) = body(post("/api/v1/catalog/groups", """{"name":"$name"}""").andReturn().response.contentAsString).path("id").asString()

    @Test
    fun `admin builds a price list with an own consultation price per doctor, every change audited`() {
        val group = createGroup("Konsultatsiyalar")
        // No general price for a consultation: every ticked doctor needs their own (owner, 2026-12-23).
        post("/api/v1/catalog/services", """{"groupId":"$group","name":"Nevrolog","perDoctor":true,"doctorIds":["${doctor.id}"]}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].field") { value("doctorPrices.${doctor.id}") }
            jsonPath("$.fieldErrors[0].code") { value("catalog.doctor_price_required") }
        }
        val created = post(
            "/api/v1/catalog/services",
            """{"groupId":"$group","code":"K-1","name":"Kardiolog","price":150000,"perDoctor":true,
               "doctorPrices":[{"staffId":"${doctor.id}","price":200000}],"doctorIds":["${doctor.id}"]}""",
        ).andExpect {
            status { isCreated() }
            jsonPath("$.price") { value(0) }
            jsonPath("$.doctorPrices[0].price") { value(200000) }
        }.andReturn()
        val id = body(created.response.contentAsString).path("id").asString()

        mockMvc.put("/api/v1/catalog/services/$id") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"groupId":"$group","code":"K-1","name":"Kardiolog","price":160000,"perDoctor":true,"doctorPrices":[],"version":0}"""
        }.andExpect {
            jsonPath("$.price") { value(0) }
            jsonPath("$.doctorPrices.length()") { value(0) }
        }
        mockMvc.get("/api/v1/catalog/doctors") { with(asStaff(admin)) }.andExpect {
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].id") { value(doctor.id.toString()) }
        }
        val audited = jdbc.sql("select action from audit_log where entity_type in ('service', 'service_group') order by occurred_at, id")
            .query(String::class.java).list()
        assertThat(audited).containsExactlyInAnyOrder("service_group.created", "service.created", "service.updated")
    }

    @Test
    fun `reception can choose only the doctors the admin ticked for a consultation, an unticked doctor's price is kept`() {
        val group = createGroup("Konsultatsiyalar")
        val support = createStaff("support", RoleTemplate.DOCTOR)
        val reception = createStaff("reception", RoleTemplate.RECEPTION)
        post("/api/v1/catalog/services", """{"groupId":"$group","name":"Y","price":1,"doctorIds":["${doctor.id}"]}""")
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.doctors_not_per_doctor") } }
        post("/api/v1/catalog/services", """{"groupId":"$group","name":"Z","perDoctor":true,"doctorPrices":[{"staffId":"${admin.id}","price":1}],"doctorIds":["${admin.id}"]}""")
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.unknown_doctor") } }
        val created = body(
            post(
                "/api/v1/catalog/services",
                """{"groupId":"$group","name":"Kardiolog","price":150000,"perDoctor":true,
                   "doctorPrices":[{"staffId":"${support.id}","price":90000},{"staffId":"${doctor.id}","price":150000}],"doctorIds":["${doctor.id}"]}""",
            ).andExpect {
                status { isCreated() }
                jsonPath("$.doctorIds.length()") { value(1) }
                jsonPath("$.doctorIds[0]") { value(doctor.id.toString()) }
                jsonPath("$.doctorPrices.length()") { value(2) }
            }.andReturn().response.contentAsString,
        )
        val service = created.path("id").asString()
        val patient = body(
            post("/api/v1/patients", """{"lastName":"Karimova","firstName":"Dilnoza","gender":"FEMALE","birthDate":"1955-04-12","phone":"901234567"}""", reception)
                .andReturn().response.contentAsString,
        ).path("id").asString()
        post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service","doctorId":"${support.id}"}]}""", reception)
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.doctor_not_assigned") } }
        post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service","doctorId":"${doctor.id}"}]}""", reception)
            .andExpect {
                status { isCreated() }
                jsonPath("$.items[0].price") { value(150000) }
            }

        // Ticking the other doctor brings their own price back.
        mockMvc.put("/api/v1/catalog/services/$service") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"groupId":"$group","name":"Kardiolog","price":150000,"perDoctor":true,
                "doctorPrices":[{"staffId":"${support.id}","price":90000},{"staffId":"${doctor.id}","price":150000}],"doctorIds":["${doctor.id}","${support.id}"],"version":0}"""
        }.andExpect { jsonPath("$.doctorIds.length()") { value(2) } }
        post("/api/v1/visits", """{"patientId":"$patient","services":[{"serviceId":"$service","doctorId":"${support.id}"}]}""", reception)
            .andExpect {
                status { isCreated() }
                jsonPath("$.items[0].price") { value(90000) }
            }
        val audited = jdbc.sql("select after::text from audit_log where action = 'service.updated'").query(String::class.java).single()
        assertThat(audited).contains(support.id.toString())
    }

    @Test
    fun `groups sit in a department - consultations, laboratory or one the admin adds, which empties before it goes`() {
        val consult = body(post("/api/v1/catalog/groups", """{"name":"Konsultatsiyalar","area":"CONSULTATION"}""").andReturn().response.contentAsString)
        assertThat(consult.path("area").asString()).isEqualTo("CONSULTATION")
        // A consultation is always sold with a doctor: no flat-priced service there, nor a group of them moved in.
        post("/api/v1/catalog/services", """{"groupId":"${consult.path("id").asString()}","name":"Terapevt","price":100000}""")
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.consultation_needs_doctors") } }
        val flat = createGroup("Boshqa")
        post("/api/v1/catalog/services", """{"groupId":"$flat","name":"Massaj","price":50000}""").andExpect { status { isCreated() } }
        mockMvc.put("/api/v1/catalog/groups/$flat") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"name":"Boshqa","area":"CONSULTATION","version":0}"""
        }.andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.consultation_needs_doctors") } }
        val physio = body(post("/api/v1/catalog/departments", """{"name":"Fizioterapiya"}""").andExpect { status { isCreated() } }.andReturn().response.contentAsString)
        val physioId = physio.path("id").asString()
        post("/api/v1/catalog/departments", """{"name":"fizioterapiya"}""").andExpect { jsonPath("$.code") { value("catalog.department_name_taken") } }
        post("/api/v1/catalog/groups", """{"name":"X","area":"DEPARTMENT"}""").andExpect { jsonPath("$.fieldErrors[0].field") { value("departmentId") } }

        val procedures = body(post("/api/v1/catalog/groups", """{"name":"Muolajalar","area":"DEPARTMENT","departmentId":"$physioId"}""").andReturn().response.contentAsString)
        assertThat(procedures.path("departmentId").asString()).isEqualTo(physioId)
        // A rename alone keeps the department; the department cannot go while it holds a group.
        mockMvc.put("/api/v1/catalog/groups/${procedures.path("id").asString()}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"name":"Muolaja","version":0}"""
        }.andExpect { jsonPath("$.departmentId") { value(physioId) } }
        mockMvc.delete("/api/v1/catalog/departments/$physioId?version=0") { with(asStaff(admin)) }
            .andExpect { jsonPath("$.code") { value("catalog.department_not_empty") } }
        val moved = body(mockMvc.put("/api/v1/catalog/groups/${procedures.path("id").asString()}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"name":"Muolaja","noDepartment":true,"version":1}"""
        }.andReturn().response.contentAsString)
        assertThat(moved.path("area").isMissingNode || moved.path("area").isNull).isTrue()
        mockMvc.delete("/api/v1/catalog/departments/$physioId?version=0") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }
        post("/api/v1/catalog/departments", """{"name":"UZI"}""", as_ = createStaff("reception", RoleTemplate.RECEPTION)).andExpect { status { isForbidden() } }
    }

    @Test
    fun `only price list managers change prices, reception and cashier read them`() {
        val reception = createStaff("reception", RoleTemplate.RECEPTION)
        val cashier = createStaff("cashier", RoleTemplate.CASHIER)
        val group = createGroup("Laboratoriya")
        post("/api/v1/catalog/services", """{"groupId":"$group","name":"Qon tahlili","price":50000}""", as_ = reception)
            .andExpect { status { isForbidden() } }
        post("/api/v1/catalog/discounts", """{"name":"Nafaqaxoʻr","percent":20}""", as_ = cashier).andExpect { status { isForbidden() } }
        mockMvc.get("/api/v1/catalog/groups") { with(asStaff(reception)) }.andExpect { status { isOk() } }
        mockMvc.get("/api/v1/catalog/services") { with(asStaff(cashier)) }.andExpect { status { isOk() } }
        mockMvc.get("/api/v1/catalog/services") { with(asStaff(createStaff("lab", RoleTemplate.LAB))) }.andExpect { status { isOk() } }
        mockMvc.get("/api/v1/catalog/services") { with(asStaff(createStaff("doctor", RoleTemplate.DOCTOR))) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `names and codes are unique, non-empty groups cannot be deleted, unknown doctors are rejected`() {
        val group = createGroup("Laboratoriya")
        post("/api/v1/catalog/groups", """{"name":"laboratoriya"}""").andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("catalog.group_name_taken") }
        }
        post("/api/v1/catalog/services", """{"groupId":"$group","code":"L1","name":"Qon tahlili","price":50000}""").andExpect { status { isCreated() } }
        post("/api/v1/catalog/services", """{"groupId":"$group","code":"l1","name":"Siydik tahlili","price":40000}""").andExpect { status { isConflict() } }
        post("/api/v1/catalog/services", """{"groupId":"$group","name":"X","price":1,"perDoctor":true,"doctorPrices":[{"staffId":"${admin.id}","price":1}]}""")
            .andExpect { jsonPath("$.fieldErrors[0].code") { value("catalog.unknown_doctor") } }
        mockMvc.delete("/api/v1/catalog/groups/$group?version=0") { with(asStaff(admin)) }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("catalog.group_not_empty") }
        }
    }

    @Test
    fun `admin manages discount types`() {
        val id = body(post("/api/v1/catalog/discounts", """{"name":"Nafaqaxoʻr","percent":20}""").andExpect { status { isCreated() } }
            .andReturn().response.contentAsString).path("id").asString()
        post("/api/v1/catalog/discounts", """{"name":"Nogironlik","percent":150}""").andExpect { status { isBadRequest() } }
        mockMvc.put("/api/v1/catalog/discounts/$id") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Nafaqaxoʻr","percent":25,"active":false,"version":0}"""
        }.andExpect { jsonPath("$.percent") { value(25) } }
        mockMvc.delete("/api/v1/catalog/discounts/$id?version=1") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/catalog/discounts") { with(asStaff(admin)) }.andExpect { jsonPath("$.length()") { value(0) } }
    }
}
