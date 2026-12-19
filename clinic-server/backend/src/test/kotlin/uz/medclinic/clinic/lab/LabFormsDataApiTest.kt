package uz.medclinic.clinic.lab

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest
import java.io.File
import java.util.UUID

/**
 * The clinic's lab forms shipped for the Windows server (deploy/windows/price-lists/lab-forms.json, loaded there by
 * add-lab-forms.ps1) must pass the server's own validation and pricing. This test sends them the way the script
 * does: each form switched on, then priced at 0 (the whole form, or each row marked "price"); a test at 0 is off sale.
 */
class LabFormsDataApiTest : IntegrationTest() {
    private val file = File("../../deploy/windows/price-lists/lab-forms.json")

    private fun post(path: String, body: String, as_: StaffMember): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = body
    }

    private fun put(path: String, body: String, as_: StaffMember): ResultActionsDsl = mockMvc.put(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = body
    }

    private fun read(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun get(path: String, as_: StaffMember): List<JsonNode> = read(mockMvc.get(path) { with(asStaff(as_)) }).let { n -> (0 until n.size()).map { n[it] } }

    /** The request body add-lab-forms.ps1 builds for one form, and the ids of its priced rows. */
    private fun build(form: JsonNode, sectionId: String): Pair<ObjectNode, List<String>> {
        val columnIds = mutableMapOf<String, String>()
        val columns = json.createArrayNode()
        form.path("columns").forEach { c ->
            val id = UUID.randomUUID().toString()
            columnIds[c.asString()] = id
            columns.addObject().put("id", id).put("name", c.asString())
        }
        val priced = mutableListOf<String>()
        val rows = json.createArrayNode()
        form.path("rows").forEach { r ->
            val id = UUID.randomUUID().toString()
            val row = rows.addObject().put("id", id).put("kind", r.path("kind").asString()).put("name", r.path("name").asString())
            if (r.has("unit")) row.put("unit", r.path("unit").asString())
            row.put("decimals", r.path("decimals").asInt(0))
            row.set("options", r.path("options").takeIf { it.isArray } ?: json.createArrayNode())
            row.set("ranges", r.path("ranges").takeIf { it.isArray } ?: json.createArrayNode())
            if (columns.isEmpty && r.has("normal")) row.put("normalText", r.path("normal").asString())
            val norms = row.putObject("columnNorms")
            r.path("norms").properties().forEach { (column, text) -> norms.put(columnIds.getValue(column), text.asString()) }
            if (r.path("price").asBoolean(false)) priced += id
        }
        val body = json.createObjectNode().put("name", form.path("name").asString()).put("sectionId", sectionId).put("active", true)
        body.set("rows", rows)
        body.set("columns", columns)
        return body to priced
    }

    @Test
    fun `every shipped lab form is accepted and priced at 0, off sale until the Admin types a price`() {
        pairClinic()
        val admin = createStaff()
        val forms = body(file.readText()).path("forms").let { n -> (0 until n.size()).map { n[it] } }
        assertThat(forms).isNotEmpty

        val sections = mutableMapOf<String, String>()
        var expectedTests = 0
        forms.forEach { form ->
            val section = form.path("section").asString()
            val sectionId = sections.getOrPut(section) {
                read(post("/api/v1/lab/sections", """{"name":${json.writeValueAsString(section)}}""", admin).andExpect { status { isCreated() } }).path("id").asString()
            }
            val (request, priced) = build(form, sectionId)
            val created = read(
                post("/api/v1/lab/templates", json.writeValueAsString(request), admin).andExpect { status { isCreated() } },
            )
            assertThat(created.path("name").asString()).describedAs("form name").isEqualTo(form.path("name").asString())
            val prices = json.createObjectNode().put("version", created.path("version").asInt())
            // As the paper price list (owner, 2026-12-19): the whole form as one test, or one test per marked row.
            when (val mode = form.path("price").asString()) {
                "FORM" -> {
                    prices.put("mode", "FORM").put("formPrice", 0)
                    expectedTests += 1
                }
                "ROWS" -> {
                    assertThat(priced).describedAs("priced rows of ${form.path("name").asString()}").isNotEmpty
                    prices.put("mode", "ROWS")
                    val rowPrices = prices.putObject("rowPrices")
                    priced.forEach { rowPrices.put(it, 0) }
                    expectedTests += priced.size
                }
                else -> throw AssertionError("price of ${form.path("name").asString()}: $mode")
            }
            put("/api/v1/lab/templates/${created.path("id").asString()}/prices", json.writeValueAsString(prices), admin)
                .andExpect { status { isOk() } }
        }

        val templates = get("/api/v1/lab/templates", admin)
        assertThat(templates).hasSize(forms.size)
        assertThat(templates).allSatisfy { assertThat(it.path("active").asBoolean()).isTrue() }

        val services = get("/api/v1/catalog/services", admin)
        assertThat(services).hasSize(expectedTests)
        assertThat(services).allSatisfy {
            assertThat(it.path("price").asLong()).isZero()
            assertThat(it.path("active").asBoolean()).isFalse()
        }
        val groups = get("/api/v1/catalog/groups", admin).map { it.path("name").asString() }
        assertThat(groups).containsExactlyInAnyOrderElementsOf(sections.keys)
    }

    /**
     * A placeholder an earlier add-services.ps1 made (one text row named after the test, its service linked by hand)
     * is completed in place: the shipped rows replace the placeholder row, the service and the Admin's price stay.
     */
    @Test
    fun `a placeholder form is completed with the shipped rows and keeps its service and price`() {
        pairClinic()
        val admin = createStaff()
        val form = body(file.readText()).path("forms").let { n -> (0 until n.size()).map { n[it] } }.first { it.path("name").asString() == "Спермограмма" }
        val section = read(post("/api/v1/lab/sections", """{"name":"Анализ выделений"}""", admin)).path("id").asString()
        val group = get("/api/v1/catalog/groups", admin).single().path("id").asString()
        val service = read(
            post("/api/v1/catalog/services", """{"groupId":"$group","name":"Спермограмма","price":80000,"active":true}""", admin).andExpect { status { isCreated() } },
        ).path("id").asString()
        val placeholder = read(
            post(
                "/api/v1/lab/templates",
                """{"name":"Спермограмма","sectionId":"$section","services":[{"serviceId":"$service"}],
                   "rows":[{"id":"${UUID.randomUUID()}","kind":"TEXT","name":"Спермограмма"}],"active":true}""",
                admin,
            ).andExpect { status { isCreated() } },
        )

        val (request, _) = build(form, section)
        request.putArray("services").addObject().put("serviceId", service)
        request.put("active", true).put("version", placeholder.path("version").asInt())
        val updated = read(
            put("/api/v1/lab/templates/${placeholder.path("id").asString()}", json.writeValueAsString(request), admin).andExpect { status { isOk() } },
        )

        assertThat(updated.path("rows").size()).isEqualTo(form.path("rows").size())
        assertThat(updated.path("services")[0].path("serviceId").asString()).isEqualTo(service)
        val kept = get("/api/v1/catalog/services", admin).single()
        assertThat(kept.path("price").asLong()).isEqualTo(80000)
        assertThat(kept.path("active").asBoolean()).isTrue()
    }
}
