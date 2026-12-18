package uz.medclinic.vendor.devices

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import uz.medclinic.vendor.identity.domain.StaffAccount
import uz.medclinic.vendor.identity.domain.VendorRole
import uz.medclinic.vendor.support.TenantIntegrationTest
import java.util.UUID

class AdminPasswordApiTest : TenantIntegrationTest() {
    private fun setPassword(staff: StaffAccount, branchId: UUID, login: String = "Admin", password: String = "yangi1") =
        mockMvc.post("/api/v1/branches/$branchId/admin-password-resets") {
            with(asStaff(staff)); contentType = MediaType.APPLICATION_JSON
            content = """{"login":"$login","password":"$password"}"""
        }

    private fun answer(token: String, id: String, outcome: String = "APPLIED") =
        mockMvc.post("/api/device/v1/admin-password-resets/$id/result") {
            header("Authorization", "Bearer $token"); contentType = MediaType.APPLICATION_JSON
            content = """{"outcome":"$outcome"}"""
        }

    private fun storedHashes(): List<String?> =
        jdbc.sql("select password_hash from admin_password_reset order by created_at, id").query { rs, _ -> rs.getString(1) }.list()

    @Test
    fun `the owner sets a clinic Admin's password - the server gets it with its heartbeat and only a hash is kept until it answers`() {
        val owner = createStaff("owner")
        val clinicId = newClinic(owner)
        val branchId = newBranch(owner, clinicId)
        val device = pair(owner, branchId)
        val otherDevice = pair(owner, newBranch(owner, clinicId, "Filial"), "OTHER-SRV")

        val created = body(setPassword(owner, branchId).andExpect {
            status { isCreated() }
            jsonPath("$.login") { value("admin") }
            jsonPath("$.state") { value("WAITING") }
            jsonPath("$.passwordHash") { doesNotExist() }
        }.andReturn().response.contentAsString)
        val id = created.path("id").asString()
        assertThat(storedHashes().single()).startsWith("{bcrypt}\$2a\$10\$").doesNotContain("yangi1")

        // Only that branch's server receives it.
        heartbeat(otherDevice.token).andExpect { jsonPath("$.adminPasswordReset") { doesNotExist() } }
        val offered = body(heartbeat(device.token).andExpect { status { isOk() } }.andReturn().response.contentAsString).path("adminPasswordReset")
        assertThat(offered.path("id").asString()).isEqualTo(id)
        assertThat(offered.path("login").asString()).isEqualTo("admin")
        assertThat(passwordEncoder.matches("yangi1", offered.path("passwordHash").asString())).isTrue()
        mockMvc.get("/api/v1/branches/$branchId/admin-password-resets") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[0].state") { value("DELIVERED") }
        }

        // Another server cannot answer for it; the right one can, and a repeated answer changes nothing.
        answer(otherDevice.token, id).andExpect { status { isNotFound() } }
        answer(device.token, id).andExpect { status { isNoContent() } }
        answer(device.token, id, "INVALID").andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/branches/$branchId/admin-password-resets") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[0].state") { value("FINISHED") }
            jsonPath("$[0].outcome") { value("APPLIED") }
        }
        assertThat(storedHashes().single()).isNull()
        heartbeat(device.token).andExpect { jsonPath("$.adminPasswordReset") { doesNotExist() } }
        val actions = jdbc.sql("select action from audit_log where entity_type = 'admin_password_reset' order by occurred_at, id")
            .query { rs, _ -> rs.getString(1) }.list()
        assertThat(actions).containsExactly("admin_password_reset.created", "admin_password_reset.finished")
    }

    @Test
    fun `a newer password replaces one still waiting, it can be cancelled, and only the owner role may set one`() {
        val owner = createStaff("owner")
        val support = createStaff("support", VendorRole.SUPPORT)
        val branchId = newBranch(owner, newClinic(owner))
        val device = pair(owner, branchId)

        setPassword(support, branchId).andExpect { status { isForbidden() } }
        setPassword(owner, branchId, password = "abc").andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].field") { value("password") }
        }
        setPassword(owner, branchId, login = " ").andExpect { status { isBadRequest() } }

        setPassword(owner, branchId, password = "birinchi")
        val second = body(setPassword(owner, branchId, password = "ikkinchi").andReturn().response.contentAsString).path("id").asString()
        val offered = body(heartbeat(device.token).andReturn().response.contentAsString).path("adminPasswordReset")
        assertThat(offered.path("id").asString()).isEqualTo(second)
        assertThat(passwordEncoder.matches("ikkinchi", offered.path("passwordHash").asString())).isTrue()
        assertThat(storedHashes().first()).isNull()

        mockMvc.post("/api/v1/admin-password-resets/$second/cancel") { with(asStaff(owner)) }.andExpect {
            status { isOk() }
            jsonPath("$.state") { value("CANCELLED") }
        }
        heartbeat(device.token).andExpect { jsonPath("$.adminPasswordReset") { doesNotExist() } }
        assertThat(storedHashes()).containsOnlyNulls()
        mockMvc.post("/api/v1/admin-password-resets/$second/cancel") { with(asStaff(owner)) }.andExpect {
            jsonPath("$.code") { value("admin_password.not_open") }
        }
    }
}
