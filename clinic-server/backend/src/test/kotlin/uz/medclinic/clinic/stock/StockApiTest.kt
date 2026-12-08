package uz.medclinic.clinic.stock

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

class StockApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember
    private lateinit var nurse: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
        nurse = createStaff("nurse", RoleTemplate.NURSE)
    }

    private fun post(path: String, json: String, as_: StaffMember = admin): ResultActionsDsl = mockMvc.post(path) {
        with(asStaff(as_)); contentType = MediaType.APPLICATION_JSON; content = json
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun item(name: String = "Shprits 5 ml", min: Long = 50): String =
        json(post("/api/v1/stock", """{"name":"$name","unit":"dona","minQty":$min}""").andExpect { status { isCreated() } }).path("id").asString()

    @Test
    fun `in, out and count keep the balance, out never goes below zero, every move is in the history and the audit`() {
        val id = item()
        post("/api/v1/stock/$id/moves", """{"kind":"IN","qty":100,"unitPrice":1200,"note":"Medfarm, faktura 15"}""").andExpect {
            status { isCreated() }
            jsonPath("$.balance") { value(100) }
            jsonPath("$.low") { value(false) }
        }
        post("/api/v1/stock/$id/moves", """{"kind":"OUT","qty":60,"note":"Muolaja xonasi"}""").andExpect {
            jsonPath("$.balance") { value(40) }
            jsonPath("$.low") { value(true) }
        }
        post("/api/v1/stock/$id/moves", """{"kind":"OUT","qty":41,"note":"Muolaja xonasi"}""").andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("stock.not_enough") }
            jsonPath("$.params.balance") { value(40) }
        }
        // Out must say where it went; a price is only for receipts.
        post("/api/v1/stock/$id/moves", """{"kind":"OUT","qty":1,"unitPrice":5,"note":" "}""").andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[*].field") { value(org.hamcrest.Matchers.containsInAnyOrder("unitPrice", "note")) }
        }
        post("/api/v1/stock/$id/moves", """{"kind":"COUNT","qty":37,"note":"Oylik sanoq"}""").andExpect { jsonPath("$.balance") { value(37) } }

        val moves = json(mockMvc.get("/api/v1/stock/$id/moves") { with(asStaff(admin)) }.andExpect { status { isOk() } })
        assertThat((0 until moves.size()).map { moves[it] }.map { it.path("kind").asString() + ":" + it.path("qty").asLong() + ">" + it.path("balanceAfter").asLong() })
            .containsExactly("COUNT:-3>37", "OUT:60>40", "IN:100>100")
        assertThat(moves[2].path("unitPrice").asLong()).isEqualTo(1200)
        assertThat(moves[0].path("byName").asString()).isNotBlank()
        assertThat(
            jdbc.sql("select count(*) from audit_log where entity_type = 'stock_item' and entity_id = :id::uuid").param("id", id)
                .query(Long::class.java).single(),
        ).isEqualTo(4)
    }

    @Test
    fun `names are unique, only an empty item can be deleted, an inactive item takes no moves and staff without the permission are refused`() {
        val id = item()
        post("/api/v1/stock", """{"name":"shprits  5 ML","unit":"dona"}""").andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("stock.item_exists") }
        }
        post("/api/v1/stock", """{"name":"","unit":"","minQty":-1}""").andExpect {
            jsonPath("$.fieldErrors[*].field") { value(org.hamcrest.Matchers.containsInAnyOrder("name", "unit", "minQty")) }
        }
        post("/api/v1/stock/$id/moves", """{"kind":"IN","qty":5}""").andExpect { status { isCreated() } }
        mockMvc.delete("/api/v1/stock/$id?version=0") { with(asStaff(admin)) }.andExpect { jsonPath("$.code") { value("stock.not_empty") } }

        mockMvc.put("/api/v1/stock/$id") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"Shprits 5 ml","unit":"dona","minQty":10,"active":false,"version":0}"""
        }.andExpect { jsonPath("$.active") { value(false) } }
        post("/api/v1/stock/$id/moves", """{"kind":"OUT","qty":1,"note":"x"}""").andExpect { jsonPath("$.code") { value("stock.item_inactive") } }
        post("/api/v1/stock/$id/moves", """{"kind":"COUNT","qty":0,"note":"Hisobdan chiqarildi"}""").andExpect { jsonPath("$.balance") { value(0) } }
        mockMvc.delete("/api/v1/stock/$id?version=1") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }
        assertThat(json(mockMvc.get("/api/v1/stock") { with(asStaff(admin)) }).size()).isZero()
        // The name is free again after deletion.
        item()

        mockMvc.get("/api/v1/stock") { with(asStaff(nurse)) }.andExpect { status { isForbidden() } }
        post("/api/v1/stock", """{"name":"Bint","unit":"dona"}""", nurse).andExpect { status { isForbidden() } }
    }
}
