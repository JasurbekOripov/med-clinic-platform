package uz.medclinic.vendor.clinicaccess

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import uz.medclinic.license.VendorCommandTypes
import uz.medclinic.license.VendorCommandVerification
import uz.medclinic.license.VendorCommandVerifier
import uz.medclinic.vendor.clinicaccess.application.ClinicAccessService
import uz.medclinic.vendor.identity.domain.VendorRole
import uz.medclinic.vendor.licensing.infrastructure.SigningKeys
import uz.medclinic.vendor.support.PairedDevice
import uz.medclinic.vendor.support.TenantIntegrationTest
import java.util.UUID

class ClinicAccessApiTest : TenantIntegrationTest() {
    @Autowired
    private lateinit var keys: SigningKeys

    @Autowired
    private lateinit var service: ClinicAccessService

    private fun setPassword(clinicId: UUID, account: String, password: String, staff: uz.medclinic.vendor.identity.domain.StaffAccount) =
        mockMvc.post("/api/v1/clinics/$clinicId/access/passwords") {
            with(asStaff(staff)); contentType = MediaType.APPLICATION_JSON
            content = """{"account":"$account","password":"$password"}"""
        }

    private fun commandsOf(device: PairedDevice, results: String = "[]"): JsonNode =
        body(heartbeat(device.token, commandResults = results).andReturn().response.contentAsString).path("commands")

    private fun verify(command: JsonNode, clinicId: UUID) =
        VendorCommandVerifier(mapOf(keys.keyId to keys.publicKey))
            .verify(command.path("keyId").asString(), command.path("payload").asString(), command.path("signature").asString(), clinicId, clock.instant())

    private fun applied(commandId: String, login: String = "admin") =
        """[{"commandId":"$commandId","outcome":"APPLIED","login":"$login","processedAt":"${clock.instant()}"}]"""

    @Test
    fun `owner password reaches the clinic server signed, as a hash only, and is wiped once applied`() {
        val owner = createStaff("owner")
        val clinicId = newClinic(owner)
        val device = pair(owner, newBranch(owner, clinicId))

        setPassword(clinicId, "OWNER", "Qz7k", owner).andExpect {
            status { isCreated() }
            jsonPath("$.account") { value("OWNER") }
            jsonPath("$.state") { value("PENDING") }
            jsonPath("$.branches[0].state") { value("WAITING") }
        }

        val commands = commandsOf(device)
        assertThat(commands.size()).isEqualTo(1)
        val payload = (verify(commands[0], clinicId) as VendorCommandVerification.Valid).payload
        assertThat(payload.type).isEqualTo(VendorCommandTypes.SET_OWNER_PASSWORD)
        assertThat(passwordEncoder.matches("Qz7k", payload.passwordHash)).isTrue()
        assertThat(String(java.util.Base64.getUrlDecoder().decode(commands[0].path("payload").asString()))).doesNotContain("Qz7k")

        // Still offered until the server reports; a retried result is idempotent.
        assertThat(commandsOf(device).size()).isEqualTo(1)
        assertThat(commandsOf(device, applied(payload.commandId.toString())).size()).isEqualTo(0)
        heartbeat(device.token, commandResults = applied(payload.commandId.toString())).andExpect { status { isOk() } }

        mockMvc.get("/api/v1/clinics/$clinicId/access") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[0].state") { value("DONE") }
            jsonPath("$[0].branches[0].state") { value("APPLIED") }
            jsonPath("$[0].branches[0].login") { value("admin") }
        }
        val stored = jdbc.sql("select payload is null and signature is null and wiped_at is not null from clinic_access_command")
            .query(Boolean::class.java).single()
        assertThat(stored).isTrue()
        assertThat(jdbc.sql("select count(*) from clinic_access_result").query(Long::class.java).single()).isEqualTo(1)
        val actions = jdbc.sql("select action from audit_log where entity_type = 'clinic_access_command' order by occurred_at, action")
            .query(String::class.java).list()
        assertThat(actions).contains("clinic_access.password_set", "clinic_access.applied", "clinic_access.completed")
        val auditJson = jdbc.sql("select coalesce(string_agg(after::text, ' '), '') from audit_log").query(String::class.java).single()
        assertThat(auditJson).doesNotContain("bcrypt").doesNotContain("Qz7k")
    }

    @Test
    fun `a newer password replaces one the offline server never fetched`() {
        val owner = createStaff("owner")
        val clinicId = newClinic(owner)
        val device = pair(owner, newBranch(owner, clinicId))

        setPassword(clinicId, "OWNER", "first-1", owner)
        setPassword(clinicId, "OWNER", "second-2", owner)

        val commands = commandsOf(device)
        assertThat(commands.size()).isEqualTo(1)
        val payload = (verify(commands[0], clinicId) as VendorCommandVerification.Valid).payload
        assertThat(passwordEncoder.matches("second-2", payload.passwordHash)).isTrue()
        assertThat(jdbc.sql("select count(*) from clinic_access_command where superseded_at is not null and payload is null").query(Long::class.java).single())
            .isEqualTo(1)
    }

    @Test
    fun `owner and vendor superadmin are separate commands, each server of the clinic gets both, other clinics none`() {
        val owner = createStaff("owner")
        val clinicId = newClinic(owner)
        val first = pair(owner, newBranch(owner, clinicId, "Markaziy"), "SRV-1")
        val second = pair(owner, newBranch(owner, clinicId, "Chilonzor"), "SRV-2")
        val stranger = pair(owner, newBranch(owner, newClinic(owner, "Boshqa")), "SRV-3")

        setPassword(clinicId, "OWNER", "1234", owner)
        setPassword(clinicId, "VENDOR_SUPPORT", "Vendor-2026", owner)

        assertThat(commandsOf(first).size()).isEqualTo(2)
        assertThat(commandsOf(second).size()).isEqualTo(2)
        assertThat(commandsOf(stranger).size()).isEqualTo(0)

        val superadminId = jdbc.sql("select id from clinic_access_command where account = 'VENDOR_SUPPORT'").query(UUID::class.java).single()
        commandsOf(first, applied(superadminId.toString(), "vendor.support"))
        mockMvc.get("/api/v1/clinics/$clinicId/access") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[1].account") { value("VENDOR_SUPPORT") }
            jsonPath("$[1].state") { value("PENDING") }
            jsonPath("$[1].branches.length()") { value(2) }
        }
        // A server reporting on another clinic's command is ignored.
        commandsOf(stranger, applied(superadminId.toString()))
        assertThat(jdbc.sql("select count(*) from clinic_access_result where device_id = :d").param("d", stranger.deviceId).query(Long::class.java).single())
            .isEqualTo(0)

        commandsOf(second, """[{"commandId":"$superadminId","outcome":"REJECTED","code":"vendor_access.disabled_by_clinic","processedAt":"${clock.instant()}"}]""")
        mockMvc.get("/api/v1/clinics/$clinicId/access") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[1].state") { value("DONE") }
            jsonPath("$[1].branches[?(@.state == 'REJECTED')].code") { value("vendor_access.disabled_by_clinic") }
        }
    }

    @Test
    fun `passwords follow the clinic rules, and only the vendor owner role may set them`() {
        val owner = createStaff("owner")
        val support = createStaff("support", role = VendorRole.SUPPORT)
        val clinicId = newClinic(owner)

        setPassword(clinicId, "OWNER", "123", owner).andExpect {
            status { isBadRequest() }
            jsonPath("$.fieldErrors[0].code") { value("validation.password_policy") }
        }
        setPassword(clinicId, "VENDOR_SUPPORT", "short12", owner).andExpect { jsonPath("$.fieldErrors[0].params.min") { value(8) } }
        setPassword(clinicId, "OWNER", "1234", support).andExpect { status { isForbidden() } }
        mockMvc.get("/api/v1/clinics/$clinicId/access") { with(asStaff(support)) }.andExpect { status { isOk() } }
        setPassword(UUID.randomUUID(), "OWNER", "1234", owner).andExpect { status { isNotFound() } }
    }

    @Test
    fun `an expired command is no longer offered and its hash is wiped`() {
        val owner = createStaff("owner")
        val clinicId = newClinic(owner)
        val device = pair(owner, newBranch(owner, clinicId))
        setPassword(clinicId, "OWNER", "1234", owner)

        clock.advance(ClinicAccessService.COMMAND_TTL)
        assertThat(commandsOf(device).size()).isEqualTo(0)
        service.wipeExpired()

        assertThat(jdbc.sql("select payload is null from clinic_access_command").query(Boolean::class.java).single()).isTrue()
        mockMvc.get("/api/v1/clinics/$clinicId/access") { with(asStaff(owner)) }.andExpect {
            jsonPath("$[0].state") { value("EXPIRED") }
            jsonPath("$[0].branches[0].state") { value("NOT_DELIVERED") }
        }
    }
}
