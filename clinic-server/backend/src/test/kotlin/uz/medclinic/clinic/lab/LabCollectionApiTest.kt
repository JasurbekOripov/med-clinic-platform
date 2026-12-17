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

    @Test
    fun `tests of one section without a tube type share one number, even when taken at different moments`() {
        val bio = id(post("/api/v1/lab/sections", """{"name":"Bioximiya"}""", lab).andExpect { status { isCreated() } })
        val group = json(mockMvc.get("/api/v1/catalog/services") { with(asStaff(admin)) })[0].path("groupId").asString()
        val calcium = service(group, "Kalsiy")
        val rf = service(group, "Revmatoid faktor")
        val caRow = "00000000-0000-7000-8000-000000000041"
        val rfRow = "00000000-0000-7000-8000-000000000042"
        post("/api/v1/lab/templates", """{"name":"Kalsiy","sectionId":"$bio","services":[{"serviceId":"$calcium"}],"rows":[{"id":"$caRow","kind":"NUMBER","name":"Ca"}]}""", lab)
            .andExpect { status { isCreated() } }
        post("/api/v1/lab/templates", """{"name":"RF","sectionId":"$bio","services":[{"serviceId":"$rf"}],"rows":[{"id":"$rfRow","kind":"NUMBER","name":"RF"}]}""", lab)
            .andExpect { status { isCreated() } }
        payVisit(calcium, rf)

        // The lab enters each test on its own, a minute apart: each is marked taken at its own moment.
        val work = json(mockMvc.get("/api/v1/lab/work") { with(asStaff(lab)) })
        val ids = (0 until work.size()).map { work[it] }.associate { it.path("serviceName").asString() to (it.path("id").asString() to it.path("version").asInt()) }
        for ((name, row) in listOf("Kalsiy" to caRow, "Revmatoid faktor" to rfRow)) {
            val (id, version) = ids.getValue(name)
            mockMvc.put("/api/v1/lab/results/$id") {
                with(asStaff(lab)); contentType = MediaType.APPLICATION_JSON
                content = """{"values":{"$row":{"number":2}},"version":$version}"""
            }.andExpect { status { isOk() } }
            clock.advance(java.time.Duration.ofMinutes(1))
        }

        val both = ids.values.joinToString(prefix = "[", postfix = "]") { "\"${it.first}\"" }
        val labels = json(post("/api/v1/lab/collection/labels", """{"resultIds":$both}""", nurse))
        assertThat(labels.size()).isEqualTo(1)
        assertThat(labels[0].path("sectionName").asString()).isEqualTo("Bioximiya")
        assertThat(labels[0].path("services").strings { it }).containsExactlyInAnyOrder("Kalsiy", "Revmatoid faktor")
    }

    @Test
    fun `one barcode per section for the patient's day, across visits, and another section gets its own`() {
        val bio = id(post("/api/v1/lab/sections", """{"name":"Bioximiya"}""", lab).andExpect { status { isCreated() } })
        val urine = id(post("/api/v1/lab/sections", """{"name":"Siydik"}""", lab).andExpect { status { isCreated() } })
        val group = json(mockMvc.get("/api/v1/catalog/services") { with(asStaff(admin)) })[0].path("groupId").asString()
        val calcium = service(group, "Kalsiy")
        val rf = service(group, "Revmatoid faktor")
        val oam = service(group, "Umumiy siydik")
        val rows = { id: String -> """[{"id":"$id","kind":"NUMBER","name":"X"}]""" }
        post("/api/v1/lab/templates", """{"name":"Kalsiy","sectionId":"$bio","services":[{"serviceId":"$calcium"}],"rows":${rows("00000000-0000-7000-8000-000000000051")}}""", lab)
        post("/api/v1/lab/templates", """{"name":"RF","sectionId":"$bio","services":[{"serviceId":"$rf"}],"rows":${rows("00000000-0000-7000-8000-000000000052")}}""", lab)
        post("/api/v1/lab/templates", """{"name":"OAM","sectionId":"$urine","services":[{"serviceId":"$oam"}],"rows":${rows("00000000-0000-7000-8000-000000000053")}}""", lab)

        // Two visits a minute apart (Reception added a test afterwards), each labelled on its own.
        payVisit(calcium)
        val first = json(mockMvc.get("/api/v1/lab/work") { with(asStaff(lab)) })[0].path("id").asString()
        val firstLabels = json(post("/api/v1/lab/collection/labels", """{"resultIds":["$first"]}""", nurse))
        clock.advance(java.time.Duration.ofMinutes(1))
        payVisit(rf, oam)
        val work = json(mockMvc.get("/api/v1/lab/work") { with(asStaff(lab)) })
        val later = (0 until work.size()).map { work[it].path("id").asString() }.filter { it != first }
        val laterLabels = json(post("/api/v1/lab/collection/labels", """{"resultIds":${later.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }}}""", nurse))

        val bioNo = firstLabels[0].path("sampleNo").asLong()
        val bySection = (0 until laterLabels.size()).associate { laterLabels[it].path("sectionName").asString() to laterLabels[it].path("sampleNo").asLong() }
        assertThat(bySection["Bioximiya"]).isEqualTo(bioNo)
        assertThat(bySection["Siydik"]).isNotEqualTo(bioNo)
    }

    @Test
    fun `one number per tube with a label per section, a reprint keeps it, a retake gets a new one, a scan finds the tests`() {
        // A second section shares the serum tube: the tube keeps one number, and each section gets its own label with it.
        val bio = id(post("/api/v1/lab/sections", """{"name":"Biokimyo"}""", lab).andExpect { status { isCreated() } })
        val ifa = id(post("/api/v1/lab/sections", """{"name":"IFA"}""", lab).andExpect { status { isCreated() } })
        val tsh = service(json(mockMvc.get("/api/v1/catalog/services") { with(asStaff(admin)) })[0].path("groupId").asString(), "TTG")
        val tshRow = "00000000-0000-7000-8000-000000000031"
        post(
            "/api/v1/lab/templates",
            """{"name":"Gormonlar","sectionId":"$ifa","tubeTypeId":"$serum","services":[{"serviceId":"$tsh"}],"rows":[{"id":"$tshRow","kind":"NUMBER","name":"TTG"}]}""",
            lab,
        ).andExpect { status { isCreated() } }
        val forms = json(mockMvc.get("/api/v1/lab/templates") { with(asStaff(lab)) })
        val biokimyo = (0 until forms.size()).map { forms[it] }.single { it.path("name").asString() == "Biokimyo" }
        mockMvc.put("/api/v1/lab/templates/${biokimyo.path("id").asString()}") {
            with(asStaff(lab)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Biokimyo","sectionId":"$bio","tubeTypeId":"$serum","services":${biokimyo.path("services")},"rows":${biokimyo.path("rows")},"version":${biokimyo.path("version").asInt()}}"""
        }.andExpect { status { isOk() } }
        payVisit(alt, ast, tsh, cbc)

        val all = collection()[0].path("tubes").let { t -> (0 until t.size()).flatMap { t[it].path("resultIds").strings { r -> r } } }
        post("/api/v1/lab/collection", """{"resultIds":${all.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }}}""", nurse)
        post("/api/v1/lab/collection/labels", """{"resultIds":["${all[0]}"]}""", cashier).andExpect { status { isForbidden() } }

        val labels = json(post("/api/v1/lab/collection/labels", """{"resultIds":${all.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }}}""", nurse))
        assertThat(labels.size()).isEqualTo(3) // Biokimyo (ALT+AST) and IFA (TTG) on the one serum tube; the blood count in EDTA
        assertThat(labels.strings { it.path("sectionName") }).containsExactlyInAnyOrder("Biokimyo", "IFA", "")
        val numbers = labels.strings { it.path("sampleNo") }
        val bySection = (0 until labels.size()).associate { labels[it].path("sectionName").asString() to labels[it].path("sampleNo").asLong() }
        assertThat(bySection["Biokimyo"]).isEqualTo(bySection["IFA"]).isNotEqualTo(bySection[""])
        assertThat(labels[0].path("lastName").asString()).isEqualTo("Karimova")
        assertThat(labels[0].path("firstName").asString()).isEqualTo("Dilnoza")
        assertThat(labels[0].path("fullName").asString()).startsWith("Karimova Dilnoza")
        val bioLabel = (0 until labels.size()).map { labels[it] }.single { it.path("sectionName").asString() == "Biokimyo" }
        assertThat(bioLabel.path("services").strings { it }).containsExactly("ALT", "AST")
        assertThat(bioLabel.path("tubeName").asString()).isEqualTo("Zardob")

        // A reprint shows the same numbers and records nothing new.
        val again = json(post("/api/v1/lab/collection/labels", """{"resultIds":${all.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }}}""", nurse))
        assertThat(again.strings { it.path("sampleNo") }).isEqualTo(numbers)
        val labelled = { jdbc.sql("select count(*) from audit_log where action = 'lab_result.labelled'").query(Long::class.java).single() }
        assertThat(labelled()).isEqualTo(3)

        // The lab scans the serum tube: both sections' analyses on it come up, and the work list shows its number.
        val bioNo = bioLabel.path("sampleNo").asLong()
        val scanned = json(mockMvc.get("/api/v1/lab/history?sampleNo=$bioNo") { with(asStaff(lab)) })
        assertThat(scanned.strings { it.path("serviceName") }).containsExactlyInAnyOrder("ALT, AST", "TTG")
        assertThat(scanned.strings { it.path("sampleNo") }).containsOnly(bioNo.toString())

        // Haemolysed: a retake means a new tube, so a new label number; the IFA test stays on the old tube.
        val bioScan = (0 until scanned.size()).map { scanned[it] }.single { it.path("serviceName").asString() == "ALT, AST" }
        val bioResult = bioScan.path("id").asString()
        post("/api/v1/lab/results/$bioResult/retake", """{"reason":"gemoliz","version":${bioScan.path("version").asInt()}}""", lab).andExpect { status { isOk() } }
        assertThat(json(mockMvc.get("/api/v1/lab/history?sampleNo=$bioNo") { with(asStaff(lab)) }).strings { it.path("serviceName") }).containsExactly("TTG")
        val renewed = json(post("/api/v1/lab/collection/labels", """{"resultIds":["$bioResult"]}""", nurse))
        assertThat(renewed.single().path("sampleNo").asLong()).isNotEqualTo(bioNo).isNotIn(numbers.map(String::toLong))
    }
}
