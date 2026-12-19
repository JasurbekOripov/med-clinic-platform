package uz.medclinic.clinic.lab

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

/**
 * The lab's own categories and prices (owner's decision, 2026-12-12), and cancelling or retaking an analysis.
 * Names and prices are arbitrary test values.
 */
class LabCatalogApiTest : IntegrationTest() {
    private lateinit var reception: StaffMember
    private lateinit var cashier: StaffMember
    private lateinit var lab: StaffMember
    private lateinit var nurse: StaffMember
    private lateinit var patientId: String

    private val torch = "00000000-0000-7000-8000-000000000011"
    private val toxoG = "00000000-0000-7000-8000-000000000012"
    private val toxoM = "00000000-0000-7000-8000-000000000013"
    private val other = "00000000-0000-7000-8000-000000000014"
    private val alt = "00000000-0000-7000-8000-000000000015"

    private fun rows(altName: String = "ALT") = """[
        {"id":"$torch","kind":"HEADER","name":"TORCH"},
        {"id":"$toxoG","kind":"TEXT","name":"TOXO IgG"},
        {"id":"$toxoM","kind":"TEXT","name":"TOXO IgM"},
        {"id":"$other","kind":"HEADER","name":"Boshqa"},
        {"id":"$alt","kind":"NUMBER","name":"$altName","unit":"U/L","decimals":0,"ranges":[{"low":1,"high":40}]}
    ]"""

    @BeforeEach
    fun setUp() {
        pairClinic()
        createStaff()
        reception = createStaff("reception", RoleTemplate.RECEPTION)
        cashier = createStaff("cashier", RoleTemplate.CASHIER)
        lab = createStaff("lab", RoleTemplate.LAB)
        nurse = createStaff("nurse", RoleTemplate.NURSE)
        patientId = json(post("/api/v1/patients", """{"lastName":"Test","firstName":"Bemor","gender":"FEMALE","birthDate":"1990-03-01","phone":"901234567"}""", reception))
            .path("id").asString()
        post("/api/v1/cashier/shifts", "{}", cashier).andExpect { status { isCreated() } }
    }

    private fun post(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun put(path: String, json: String, as_: StaffMember): ResultActionsDsl = mockMvc.put(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun get(path: String, as_: StaffMember): JsonNode = json(mockMvc.get(path) { with(asStaff(as_)) })

    private fun JsonNode.list(): List<JsonNode> = (0 until size()).map { this[it] }

    private fun service(name: String): JsonNode? = get("/api/v1/catalog/services", reception).list().firstOrNull { it.path("name").asString() == name }

    /** A section, and a form in it sold as one test for 15 000. Returns the priced form. */
    private fun pricedForm(): JsonNode {
        val section = json(post("/api/v1/lab/sections", """{"name":"Bioximiya"}""", lab).andExpect { status { isCreated() } })
        val form = json(post("/api/v1/lab/templates", """{"name":"Biokimyo","sectionId":"${section.path("id").asString()}","rows":${rows()}}""", lab))
        return json(
            put("/api/v1/lab/templates/${form.path("id").asString()}/prices", """{"mode":"FORM","formPrice":15000,"version":${form.path("version").asInt()}}""", lab)
                .andExpect { status { isOk() } },
        )
    }
    private fun orderAndPay(serviceId: String): String {
        val v = json(post("/api/v1/visits", """{"patientId":"$patientId","services":[{"serviceId":"$serviceId"}]}""", reception))
        val item = v.path("items")[0].path("id").asString()
        post("/api/v1/cashier/payments", """{"visitId":"${v.path("id").asString()}","itemIds":["$item"],"method":"CASH","amount":${v.path("total").asLong()}}""", cashier)
            .andExpect { status { isCreated() } }
        return get("/api/v1/lab/work", lab)[0].path("id").asString()
    }

    @Test
    fun `a section is a reception category and the lab's one price makes its test`() {
        val priced = pricedForm()
        val group = get("/api/v1/catalog/groups", reception).list().single { it.path("name").asString() == "Bioximiya" }
        assertThat(priced.path("priceMode").asString()).isEqualTo("FORM")
        assertThat(priced.path("prices").list().map { it.path("name").asString() to it.path("price").asLong() }).containsExactly("Biokimyo" to 15000L)
        val formService = service("Biokimyo")!!
        assertThat(formService.path("groupId").asString()).isEqualTo(group.path("id").asString())
        assertThat(formService.path("active").asBoolean()).isTrue()

        // One price, one test: the lab gets the whole form.
        val resultId = orderAndPay(formService.path("id").asString())
        val result = get("/api/v1/lab/results/$resultId", lab)
        assertThat(result.path("rows").list().map { it.path("row").path("name").asString() }).contains("TOXO IgG", "ALT")

        // Renaming the form renames its test and keeps the price; a new price replaces it.
        val id = priced.path("id").asString()
        val edited = json(put("/api/v1/lab/templates/$id", """{"name":"Biokimyo (qon)","sectionId":"${priced.path("sectionId").asString()}","rows":${rows()},"version":${priced.path("version").asInt()}}""", lab))
        assertThat(service("Biokimyo (qon)")!!.path("price").asLong()).isEqualTo(15000)
        put("/api/v1/lab/templates/$id/prices", """{"mode":"FORM","formPrice":16000,"version":${edited.path("version").asInt()}}""", lab).andExpect { status { isOk() } }
        assertThat(service("Biokimyo (qon)")!!.path("price").asLong()).isEqualTo(16000)
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'service.updated'").query(Long::class.java).single()).isPositive()

        // A price per test instead (owner, 2026-12-19): ALT is sold on its own, the whole-form test leaves the sale.
        val perTest = json(
            put("/api/v1/lab/templates/$id/prices", """{"mode":"ROWS","rowPrices":{"$alt":40000},"version":${edited.path("version").asInt() + 1}}""", lab)
                .andExpect { status { isOk() } },
        )
        assertThat(perTest.path("priceMode").asString()).isEqualTo("ROWS")
        assertThat(service("Biokimyo (qon)")!!.path("active").asBoolean()).isFalse()
        val altService = service("ALT")!!
        assertThat(altService.path("price").asLong()).isEqualTo(40000)
        assertThat(altService.path("active").asBoolean()).isTrue()
        assertThat(altService.path("groupId").asString()).isEqualTo(group.path("id").asString())
        orderAndPay(altService.path("id").asString())
        val newest = get("/api/v1/lab/work", lab).list().last().path("id").asString()
        assertThat(newest).isNotEqualTo(resultId)
        val altResult = get("/api/v1/lab/results/$newest", lab)
        assertThat(altResult.path("rows").list().map { it.path("row").path("name").asString() }).contains("ALT").doesNotContain("TOXO IgG")

        // And back to one price: ALT leaves the sale again.
        put("/api/v1/lab/templates/$id/prices", """{"mode":"FORM","formPrice":16000,"version":${perTest.path("version").asInt()}}""", lab).andExpect { status { isOk() } }
        assertThat(service("ALT")!!.path("active").asBoolean()).isFalse()
    }
    @Test
    fun `a new form in a section is its own test in that category, off sale until it has a price`() {
        val admin = createStaff("admin2", RoleTemplate.ADMIN)
        val section = json(post("/api/v1/lab/sections", """{"name":"Gormonlar"}""", lab)).path("id").asString()
        val group = get("/api/v1/catalog/groups", reception).list().single { it.path("name").asString() == "Gormonlar" }.path("id").asString()
        // A same-name service the Admin has priced already is linked as it is.
        val priced = json(
            post("/api/v1/catalog/services", """{"groupId":"$group","code":null,"name":"Prolaktin","price":70000,"active":true}""", admin)
                .andExpect { status { isCreated() } },
        ).path("id").asString()

        val form = json(post("/api/v1/lab/templates", """{"name":"TTG","sectionId":"$section","rows":${rows()}}""", lab).andExpect { status { isCreated() } })
        assertThat(form.path("priceMode").asString()).isEqualTo("FORM")
        val ttg = service("TTG")!!
        assertThat(ttg.path("groupId").asString()).isEqualTo(group)
        assertThat(ttg.path("price").asLong()).isZero()
        assertThat(ttg.path("active").asBoolean()).isFalse()
        assertThat(form.path("services")[0].path("serviceId").asString()).isEqualTo(ttg.path("id").asString())

        // Editing the form does not put an unpriced test on sale.
        val edited = json(
            put("/api/v1/lab/templates/${form.path("id").asString()}", """{"name":"TTG (IXLA)","sectionId":"$section","rows":${rows()},"version":0}""", lab)
                .andExpect { status { isOk() } },
        )
        assertThat(service("TTG (IXLA)")!!.path("active").asBoolean()).isFalse()

        // Once priced, it is on sale under its category.
        put("/api/v1/lab/templates/${form.path("id").asString()}/prices", """{"mode":"FORM","formPrice":45000,"version":${edited.path("version").asInt()}}""", lab)
            .andExpect { status { isOk() } }
        assertThat(service("TTG (IXLA)")!!.path("active").asBoolean()).isTrue()

        val prolaktin = json(post("/api/v1/lab/templates", """{"name":"Prolaktin","sectionId":"$section","rows":${rows()}}""", lab).andExpect { status { isCreated() } })
        assertThat(prolaktin.path("services")[0].path("serviceId").asString()).isEqualTo(priced)
        assertThat(service("Prolaktin")!!.path("price").asLong()).isEqualTo(70000)
        assertThat(service("Prolaktin")!!.path("active").asBoolean()).isTrue()

        // Without a section there is no category, so no test is made.
        val loose = json(post("/api/v1/lab/templates", """{"name":"Bo'limsiz","rows":${rows()}}""", lab))
        assertThat(loose.path("services").size()).isZero()

        // Saved switched off, a form waits: no test until it is switched on (or priced).
        val off = json(post("/api/v1/lab/templates", """{"name":"Kortizol","sectionId":"$section","rows":${rows()},"active":false}""", lab))
        assertThat(off.path("services").size()).isZero()
        assertThat(service("Kortizol")).isNull()
        val on = json(
            put("/api/v1/lab/templates/${off.path("id").asString()}", """{"name":"Kortizol","sectionId":"$section","rows":${rows()},"active":true,"version":0}""", lab)
                .andExpect { status { isOk() } },
        )
        assertThat(on.path("priceMode").asString()).isEqualTo("FORM")
        assertThat(on.path("services")[0].path("serviceId").asString()).isEqualTo(service("Kortizol")!!.path("id").asString())
        assertThat(service("Kortizol")!!.path("active").asBoolean()).isFalse()
    }

    @Test
    fun `the lab's first price switches a form on, a later price change keeps the lab's choice`() {
        val section = json(post("/api/v1/lab/sections", """{"name":"Siydik"}""", lab)).path("id").asString()
        val form = json(post("/api/v1/lab/templates", """{"name":"Umumiy siydik","sectionId":"$section","rows":${rows()},"active":false}""", lab))
        val id = form.path("id").asString()
        val priced = json(put("/api/v1/lab/templates/$id/prices", """{"mode":"FORM","formPrice":56000,"version":${form.path("version").asInt()}}""", lab).andExpect { status { isOk() } })
        assertThat(priced.path("active").asBoolean()).isTrue()
        assertThat(service("Umumiy siydik")!!.path("active").asBoolean()).isTrue()

        // The lab switches it off (reagent ran out): a new price does not switch it back on.
        val off = json(put("/api/v1/lab/templates/$id", """{"name":"Umumiy siydik","sectionId":"$section","rows":${rows()},"active":false,"version":${priced.path("version").asInt()}}""", lab))
        assertThat(service("Umumiy siydik")!!.path("active").asBoolean()).isFalse()
        val repriced = json(put("/api/v1/lab/templates/$id/prices", """{"mode":"FORM","formPrice":60000,"version":${off.path("version").asInt()}}""", lab))
        assertThat(repriced.path("active").asBoolean()).isFalse()
        assertThat(service("Umumiy siydik")!!.path("active").asBoolean()).isFalse()
    }

    @Test
    fun `prices need the lab-price right and a section`() {
        val form = json(post("/api/v1/lab/templates", """{"name":"Bo'limsiz","rows":${rows()}}""", lab))
        val path = "/api/v1/lab/templates/${form.path("id").asString()}/prices"
        put(path, """{"mode":"FORM","formPrice":50000,"version":0}""", lab).andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].field") { value("sectionId") }
        }
        put(path, """{"mode":"FORM","formPrice":50000,"version":0}""", reception).andExpect { status { isForbidden() } }
    }

    @Test
    fun `a ready result can still be sent for a new sample - it is no longer ready until redone`() {
        val altService = pricedForm().path("prices")[0].path("serviceId").asString()
        val id = orderAndPay(altService)
        put("/api/v1/lab/results/$id", """{"values":{"$alt":{"number":20}},"version":0}""", lab).andExpect { status { isOk() } }
        val ready = json(post("/api/v1/lab/results/$id/ready", """{"version":1}""", lab).andExpect { status { isOk() } })
        assertThat(ready.path("status").asString()).isEqualTo("READY")

        val retaken = json(post("/api/v1/lab/results/$id/retake", """{"reason":"Natija shubhali","version":${ready.path("version").asInt()}}""", lab).andExpect { status { isOk() } })
        assertThat(retaken.path("status").asString()).isEqualTo("WAITING")
        assertThat(retaken.path("readyAt").isNull).isTrue()
        assertThat(retaken.path("rows").list().all { it.path("value").isNull }).isTrue()
        assertThat(get("/api/v1/lab/collection", nurse)[0].path("tubes")[0].path("retakeReason").asString()).isEqualTo("Natija shubhali")
    }

    @Test
    fun `the lab asks for a new sample or cancels, always with a reason`() {
        val altService = pricedForm().path("prices")[0].path("serviceId").asString()
        val id = orderAndPay(altService)
        put("/api/v1/lab/results/$id", """{"values":{"$alt":{"number":20}},"version":0}""", lab).andExpect { status { isOk() } }

        post("/api/v1/lab/results/$id/retake", """{"reason":" ","version":1}""", lab).andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].field") { value("reason") }
        }
        val retaken = json(post("/api/v1/lab/results/$id/retake", """{"reason":"Gemoliz","version":1}""", lab).andExpect { status { isOk() } })
        assertThat(retaken.path("status").asString()).isEqualTo("WAITING")
        assertThat(retaken.path("collectedAt").isNull).isTrue()
        assertThat(retaken.path("retakeReason").asString()).isEqualTo("Gemoliz")
        assertThat(retaken.path("rows").list().all { it.path("value").isNull }).isTrue()
        val tube = get("/api/v1/lab/collection", nurse)[0].path("tubes")[0]
        assertThat(tube.path("retakeReason").asString()).isEqualTo("Gemoliz")

        val cancelled = json(post("/api/v1/lab/results/$id/cancel", """{"reason":"Reagent tugadi","version":${retaken.path("version").asInt()}}""", lab))
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED")
        assertThat(cancelled.path("cancelReason").asString()).isEqualTo("Reagent tugadi")
        put("/api/v1/lab/results/$id", """{"values":{"$alt":{"number":20}},"version":${cancelled.path("version").asInt()}}""", lab)
            .andExpect { jsonPath("$.code") { value("lab.result_cancelled") } }
        assertThat(get("/api/v1/lab/work", lab)[0].path("cancelReason").asString()).isEqualTo("Reagent tugadi")
        assertThat(get("/api/v1/lab/collection", nurse).size()).isZero()
        post("/api/v1/lab/results/$id/cancel", """{"reason":"x","version":${cancelled.path("version").asInt()}}""", nurse).andExpect { status { isForbidden() } }

        // History: by patient (any day, any status) and by the day it arrived; the lab only.
        assertThat(get("/api/v1/lab/history?patientId=$patientId", lab).list().map { it.path("status").asString() }).containsExactly("CANCELLED")
        assertThat(get("/api/v1/lab/history?date=${uz.medclinic.common.TashkentTime.dateOf(clock.instant())}", lab).size()).isEqualTo(1)
        assertThat(get("/api/v1/lab/history?date=2020-01-01", lab).size()).isZero()
        mockMvc.get("/api/v1/lab/history?patientId=$patientId") { with(asStaff(nurse)) }.andExpect { status { isForbidden() } }
    }
}
