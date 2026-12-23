package uz.medclinic.clinic.identity

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.support.IntegrationTest
import uz.medclinic.clinic.support.TestLicenses
import java.util.UUID

class IdentityApiTest : IntegrationTest() {
    @BeforeEach
    fun paired() = pairClinic()

    private fun roleId(template: RoleTemplate): UUID = roleRepository.findByTemplate(template)!!.id

    private fun createVia(adminLogin: String = "admin", login: String, template: RoleTemplate, extra: String = "", password: String? = CHOSEN) =
        mockMvc.post("/api/v1/staff") {
            with(asStaff(staffRepository.findByLogin(adminLogin)!!)); contentType = MediaType.APPLICATION_JSON
            val pw = password?.let { ""","password":"$it"""" }.orEmpty()
            content = """{"login":"$login","fullName":"Karimova Dilnoza","position":"Hamshira","phone":"901112233","roleId":"${roleId(template)}"$pw$extra}"""
        }

    private companion object {
        /** A short, easy password an Admin types for an older staff member (the policy allows 4+ characters). */
        const val CHOSEN = "dil2026"
    }

    @Test
    fun `role templates are seeded, admin and vendor support are locked system roles`() {
        val admin = createStaff()

        mockMvc.get("/api/v1/roles") { with(asStaff(admin)) }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(RoleTemplate.entries.size) }
            jsonPath("$[?(@.template == 'SURGEON')].permissions[*]") { value(org.hamcrest.Matchers.hasItem("OPERATIONS_WORK")) }
            jsonPath("$[?(@.template == 'ADMIN')].system") { value(true) }
            jsonPath("$[?(@.template == 'VENDOR_SUPPORT')].assignable") { value(false) }
            jsonPath("$[?(@.template == 'CASHIER')].permissions[*]") { value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("REFUND"))) }
        }
        val adminRole = roleRepository.findByTemplate(RoleTemplate.ADMIN)!!
        mockMvc.put("/api/v1/roles/${adminRole.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"permissions":[],"version":0}"""
        }.andExpect { jsonPath("$.code") { value("role.system_locked") } }
    }

    @Test
    fun `admin creates a receptionist with the password the admin chose and per-person permission changes`() {
        createStaff()

        createVia(login = "dilnoza", template = RoleTemplate.RECEPTION, extra = ""","granted":["PAYMENT_ACCEPT"],"denied":["QUEUE_MANAGE"]""")
            .andExpect {
                status { isCreated() }
                jsonPath("$.phone") { value("+998901112233") }
                jsonPath("$.mustChangePassword") { value(false) }
                jsonPath("$.password") { doesNotExist() }
                jsonPath("$.temporaryPassword") { doesNotExist() }
            }

        val me = login("dilnoza", CHOSEN)
        mockMvc.get("/api/v1/auth/me") { with(me.apply()) }.andExpect {
            jsonPath("$.mustChangePassword") { value(false) }
            jsonPath("$.roleTemplate") { value("RECEPTION") }
            jsonPath("$.permissions") { value(org.hamcrest.Matchers.hasItem("PAYMENT_ACCEPT")) }
            jsonPath("$.permissions") { value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("QUEUE_MANAGE"))) }
            jsonPath("$.permissions") { value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem("REFUND"))) }
        }
    }

    @Test
    fun `a new login needs a password of at least 4 characters and nothing is created without one`() {
        createStaff()

        createVia(login = "nopass", template = RoleTemplate.NURSE, password = null).andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].field") { value("password") }
            jsonPath("$.fieldErrors[0].code") { value("validation.password_policy") }
        }
        createVia(login = "short", template = RoleTemplate.NURSE, password = "abc").andExpect {
            jsonPath("$.fieldErrors[0].code") { value("validation.password_policy") }
        }
        assertThat(staffRepository.findByLogin("nopass")).isNull()
        assertThat(staffRepository.findByLogin("short")).isNull()
    }

    @Test
    fun `admin sets a new password for staff who forgot theirs - old sessions end, no forced change`() {
        val admin = createStaff()
        val doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        val oldSession = login("doctor")

        mockMvc.post("/api/v1/staff/${doctor.id}/reset-password") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0,"password":"ab"}"""
        }.andExpect { jsonPath("$.fieldErrors[0].code") { value("validation.password_policy") } }
        mockMvc.post("/api/v1/staff/${doctor.id}/reset-password") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0,"password":"$CHOSEN"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.mustChangePassword") { value(false) }
            jsonPath("$.temporaryPassword") { doesNotExist() }
        }

        mockMvc.get("/api/v1/auth/me") { with(oldSession.apply()) }.andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/v1/patients") { with(login("doctor", CHOSEN).apply()) }.andExpect { status { isOk() } }
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'staff.password_reset'").query(Long::class.java).single()).isEqualTo(1)
        assertThat(jdbc.sql("select count(*) from audit_log where after::text like '%$CHOSEN%'").query(Long::class.java).single()).isZero()

        mockMvc.post("/api/v1/staff/${admin.id}/reset-password") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0,"password":"$CHOSEN"}"""
        }.andExpect { jsonPath("$.code") { value("staff.use_change_password") } }
    }

    @Test
    fun `the idle screen lock is kept on the server - reloading the page does not get past it`() {
        createStaff("reception", RoleTemplate.RECEPTION)
        val session = login("reception")
        mockMvc.get("/api/v1/patients") { with(session.apply()) }.andExpect { status { isOk() } }

        mockMvc.post("/api/v1/auth/lock") { with(session.apply()) }.andExpect { status { isNoContent() } }

        // A reload asks "who am I": still signed in, but locked; every data request is refused.
        mockMvc.get("/api/v1/auth/me") { with(session.apply()) }.andExpect {
            status { isOk() }
            jsonPath("$.locked") { value(true) }
        }
        mockMvc.get("/api/v1/patients") { with(session.apply()) }.andExpect {
            status { isEqualTo(423) }
            jsonPath("$.code") { value("auth.screen_locked") }
        }
        mockMvc.get("/api/v1/settings/public") { with(session.apply()) }.andExpect { status { isOk() } }
        // What the page loads before the lock screen can show.
        mockMvc.get("/api/v1/setup/status") { with(session.apply()) }.andExpect { status { isOk() } }
        mockMvc.get("/api/v1/license/status") { with(session.apply()) }.andExpect { status { isOk() } }

        // Unlocking is a fresh sign-in with the password: a new, unlocked session.
        val unlocked = login("reception")
        mockMvc.get("/api/v1/auth/me") { with(unlocked.apply()) }.andExpect { jsonPath("$.locked") { value(false) } }
        mockMvc.get("/api/v1/patients") { with(unlocked.apply()) }.andExpect { status { isOk() } }
    }

    @Test
    fun `a session quiet for longer than the idle minutes is locked by the server - the tab was closed, say`() {
        createStaff("reception", RoleTemplate.RECEPTION)
        val session = login("reception")
        mockMvc.get("/api/v1/patients") { with(session.apply()) }.andExpect { status { isOk() } }

        // An open console asks something every minute, so a working day never trips the server's lock.
        repeat(15) {
            clock.advance(java.time.Duration.ofMinutes(1))
            mockMvc.get("/api/v1/license/status") { with(session.apply()) }.andExpect { status { isOk() } }
        }
        mockMvc.get("/api/v1/patients") { with(session.apply()) }.andExpect { status { isOk() } }

        // Tab closed: nothing for the idle minutes (10) plus the 2-minute margin, and the next request is locked.
        clock.advance(java.time.Duration.ofMinutes(13))
        mockMvc.get("/api/v1/patients") { with(session.apply()) }.andExpect {
            status { isEqualTo(423) }
            jsonPath("$.code") { value("auth.screen_locked") }
        }
        mockMvc.get("/api/v1/auth/me") { with(session.apply()) }.andExpect { jsonPath("$.locked") { value(true) } }

        // Who-am-I first after a long sleep locks as well, so the page opens on the lock screen.
        val other = login("reception")
        mockMvc.get("/api/v1/patients") { with(other.apply()) }.andExpect { status { isOk() } }
        clock.advance(java.time.Duration.ofMinutes(13))
        mockMvc.get("/api/v1/auth/me") { with(other.apply()) }.andExpect { jsonPath("$.locked") { value(true) } }
    }

    @Test
    fun `receptionist and cashier cannot manage staff or see the audit log`() {
        val reception = createStaff("reception", RoleTemplate.RECEPTION)
        val cashier = createStaff("cashier", RoleTemplate.CASHIER)

        listOf(reception, cashier).forEach { s ->
            mockMvc.get("/api/v1/staff") { with(asStaff(s)) }.andExpect { status { isForbidden() } }
            mockMvc.get("/api/v1/audit") { with(asStaff(s)) }.andExpect { status { isForbidden() } }
        }
    }

    @Test
    fun `vendor support role cannot be given to staff`() {
        createStaff()
        createVia(login = "fake.vendor", template = RoleTemplate.VENDOR_SUPPORT).andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].code") { value("validation.role_not_assignable") }
        }
    }

    @Test
    fun `the last active admin cannot be demoted or deactivated`() {
        val admin = createStaff()
        val other = createStaff("doctor", RoleTemplate.DOCTOR)

        mockMvc.put("/api/v1/staff/${admin.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"fullName":"Admin","roleId":"${roleId(RoleTemplate.DOCTOR)}","version":0}"""
        }.andExpect { jsonPath("$.code") { value("staff.last_admin") } }
        mockMvc.post("/api/v1/staff/${admin.id}/deactivate") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0}"""
        }.andExpect { jsonPath("$.code") { value("staff.cannot_deactivate_self") } }
        mockMvc.post("/api/v1/staff/${other.id}/deactivate") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0}"""
        }.andExpect { jsonPath("$.active") { value(false) } }
    }

    @Test
    fun `license limits the number of active staff, the vendor account does not count`() {
        resetState()
        pairClinic(TestLicenses.payload(clinicId, maxUsers = 2))
        createStaff()
        createStaff("vendor.support", RoleTemplate.VENDOR_SUPPORT)

        createVia(login = "second", template = RoleTemplate.DOCTOR).andExpect { status { isCreated() } }
        createVia(login = "third", template = RoleTemplate.DOCTOR).andExpect {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("license.max_users_reached") }
            jsonPath("$.params.maxUsers") { value(2) }
        }
    }

    @Test
    fun `changing a role's permissions ends the sessions of its staff`() {
        val admin = createStaff()
        createStaff("doctor", RoleTemplate.DOCTOR)
        val doctorSession = login("doctor")
        val doctorRole = roleRepository.findByTemplate(RoleTemplate.DOCTOR)!!

        mockMvc.put("/api/v1/roles/${doctorRole.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"permissions":["PATIENT_VIEW"],"version":0}"""
        }.andExpect { jsonPath("$.permissions.length()") { value(1) } }

        mockMvc.get("/api/v1/auth/me") { with(doctorSession.apply()) }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `custom roles can be created, are unique by name and deleted only when unused`() {
        val admin = createStaff()
        val response = mockMvc.post("/api/v1/roles") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"UZI shifokori","permissions":["PATIENT_VIEW","CONSULTATION_WRITE"]}"""
        }.andExpect { status { isCreated() } }.andReturn().response.contentAsString
        val id = body(response).path("id").asString()

        mockMvc.post("/api/v1/roles") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"uzi SHIFOKORI","permissions":[]}"""
        }.andExpect { jsonPath("$.code") { value("role.name_taken") } }
        mockMvc.post("/api/v1/roles") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON
            content = """{"name":"X","permissions":["FLY"]}"""
        }.andExpect { jsonPath("$.fieldErrors[0].code") { value("validation.unknown_permissions") } }

        createStaff("uzi", roleId = UUID.fromString(id))
        mockMvc.delete("/api/v1/roles/$id?version=0") { with(asStaff(admin)) }.andExpect { jsonPath("$.code") { value("role.in_use") } }
    }

    @Test
    fun `signature accepts png and jpeg only`() {
        val admin = createStaff()
        val doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)

        mockMvc.multipart("/api/v1/staff/${doctor.id}/signature") {
            file(MockMultipartFile("file", "sign.png", "image/png", png)); with(asStaff(admin))
            with { it.method = "PUT"; it }
        }.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/staff/${doctor.id}/signature") { with(asStaff(admin)) }.andExpect {
            status { isOk() }
            content { contentType("image/png") }
        }
        mockMvc.multipart("/api/v1/staff/${doctor.id}/signature") {
            file(MockMultipartFile("file", "sign.png", "image/png", "<svg/>".toByteArray())); with(asStaff(admin))
            with { it.method = "PUT"; it }
        }.andExpect { jsonPath("$.fieldErrors[0].code") { value("validation.image_type") } }
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'staff.signature_changed'").query(Long::class.java).single()).isEqualTo(1)
    }

    @Test
    fun `login, temporary password and logout work end to end`() {
        createStaff("fresh", RoleTemplate.DOCTOR, mustChangePassword = true)
        val session = login("fresh")

        mockMvc.get("/api/v1/roles") { with(session.apply()) }.andExpect { jsonPath("$.code") { value("auth.password_change_required") } }
        mockMvc.post("/api/v1/auth/password") {
            with(session.apply()); contentType = MediaType.APPLICATION_JSON
            content = """{"currentPassword":"$PASSWORD","newPassword":"Doctor123"}"""
        }.andExpect { jsonPath("$.mustChangePassword") { value(false) } }
        mockMvc.post("/api/v1/auth/logout") { with(session.apply()) }.andExpect { status { isNoContent() } }
        mockMvc.get("/api/v1/auth/me") { with(session.apply()) }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `a forged X-Forwarded-For header cannot dodge the per-computer login limit`() {
        // No proxy sits in front of the clinic server: the address is the connection's, never a header's.
        repeat(20) { i ->
            mockMvc.post("/api/v1/auth/login") {
                with(anonymousCsrf()); header("X-Forwarded-For", "10.0.0.${i + 1}")
                contentType = MediaType.APPLICATION_JSON
                content = """{"login":"guess${i / 5}","password":"wrong-$i"}"""
            }.andExpect { status { isUnauthorized() } }
        }
        mockMvc.post("/api/v1/auth/login") {
            with(anonymousCsrf()); header("X-Forwarded-For", "10.0.0.99")
            contentType = MediaType.APPLICATION_JSON
            content = """{"login":"guess9","password":"wrong"}"""
        }.andExpect { status { isTooManyRequests() } }
    }

    @Test
    fun `staff search finds by name, login and phone digits`() {
        val admin = createStaff()
        createVia(login = "dilnoza", template = RoleTemplate.RECEPTION).andExpect { status { isCreated() } }

        mockMvc.get("/api/v1/staff?q=karimova") { with(asStaff(admin)) }.andExpect { jsonPath("$.totalItems") { value(1) } }
        mockMvc.get("/api/v1/staff?q=DILN") { with(asStaff(admin)) }.andExpect { jsonPath("$.totalItems") { value(1) } }
        mockMvc.get("/api/v1/staff?q=112 23") { with(asStaff(admin)) }.andExpect { jsonPath("$.totalItems") { value(1) } }
        mockMvc.get("/api/v1/staff?q=50%25") { with(asStaff(admin)) }.andExpect { jsonPath("$.totalItems") { value(0) } }
    }

    @Test
    fun `admin changes a login - still unique, the person signs in with the new one`() {
        val admin = createStaff()
        val doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        createStaff("nurse", RoleTemplate.NURSE)
        val oldSession = login("doctor")
        val body = { login: String, version: Int ->
            """{"login":"$login","fullName":"Doktor","roleId":"${roleId(RoleTemplate.DOCTOR)}","version":$version}"""
        }

        mockMvc.put("/api/v1/staff/${doctor.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = body("NURSE", 0)
        }.andExpect { jsonPath("$.code") { value("staff.login_taken") } }
        mockMvc.put("/api/v1/staff/${doctor.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = body("a", 0)
        }.andExpect { jsonPath("$.fieldErrors[0].code") { value("validation.login_format") } }
        mockMvc.put("/api/v1/staff/${doctor.id}") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = body("Dr.Aliyev", 0)
        }.andExpect { jsonPath("$.login") { value("dr.aliyev") } }

        mockMvc.get("/api/v1/auth/me") { with(oldSession.apply()) }.andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/v1/patients") { with(login("dr.aliyev").apply()) }.andExpect { status { isOk() } }
        assertThat(staffRepository.findByLogin("doctor")).isNull()
    }

    @Test
    fun `admin deletes an account - a soft delete that hides it, ends its sessions and frees the login`() {
        val admin = createStaff()
        val doctor = createStaff("doctor", RoleTemplate.DOCTOR)
        val session = login("doctor")

        mockMvc.delete("/api/v1/staff/${admin.id}?version=0") { with(asStaff(admin)) }
            .andExpect { jsonPath("$.code") { value("staff.cannot_delete_self") } }
        mockMvc.delete("/api/v1/staff/${doctor.id}?version=0") { with(asStaff(admin)) }.andExpect { status { isNoContent() } }

        mockMvc.get("/api/v1/auth/me") { with(session.apply()) }.andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/v1/staff?includeInactive=true") { with(asStaff(admin)) }.andExpect { jsonPath("$.totalItems") { value(1) } }
        mockMvc.post("/api/v1/staff/${doctor.id}/activate") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":1}"""
        }.andExpect { status { isNotFound() } }
        assertThat(jdbc.sql("select active from staff where id = :id").param("id", doctor.id).query(Boolean::class.java).single()).isFalse()
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'staff.deleted'").query(Long::class.java).single()).isEqualTo(1)

        createVia(login = "doctor", template = RoleTemplate.DOCTOR).andExpect { status { isCreated() } }
    }

    @Test
    fun `resigned staff are kept - the database refuses to delete staff or their work history`() {
        val member = createStaff("leaver", RoleTemplate.NURSE)
        val admin = createStaff()
        mockMvc.post("/api/v1/staff/${member.id}/deactivate") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"version":0}"""
        }.andExpect { jsonPath("$.active") { value(false) } }

        assertThatThrownBy { jdbc.sql("delete from staff where id = :id").param("id", member.id).update() }
            .hasMessageContaining("never deleted")
        assertThatThrownBy { jdbc.sql("delete from staff_employment where staff_id = :id").param("id", member.id).update() }
            .hasMessageContaining("never deleted")
        assertThat(jdbc.sql("select active from staff where id = :id").param("id", member.id).query(Boolean::class.java).single()).isFalse()
    }

}
