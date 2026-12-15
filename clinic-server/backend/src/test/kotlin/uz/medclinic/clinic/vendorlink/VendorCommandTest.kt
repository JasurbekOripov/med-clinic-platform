package uz.medclinic.clinic.vendorlink

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.support.FakeVendor
import uz.medclinic.clinic.support.IntegrationTest
import uz.medclinic.clinic.support.TestLicenses
import uz.medclinic.clinic.vendorlink.application.HeartbeatService
import uz.medclinic.license.SignedVendorCommand
import uz.medclinic.license.VendorCommandPayload
import uz.medclinic.license.VendorCommandSigner
import uz.medclinic.license.VendorCommandTypes
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/** Owner's decision (2026-12-15): the vendor sets the owner's and its own superadmin's password from the vendor platform. */
class VendorCommandTest : IntegrationTest() {
    @Autowired
    private lateinit var heartbeat: HeartbeatService

    private val vendor = FakeVendor()

    /** Commands for the next heartbeat answers, one batch per heartbeat; empty when none are queued. */
    private val outbox = ConcurrentLinkedQueue<List<SignedVendorCommand>>()

    @AfterEach
    fun stopVendor() = vendor.close()

    private fun setUp() {
        pairClinic(TestLicenses.payload(clinicId), vendorUrl = vendor.url)
        answerHeartbeats()
    }

    /** The vendor answers every heartbeat, handing out the next queued batch of commands. */
    private fun answerHeartbeats() {
        vendor.on("POST", "/api/device/v1/heartbeats") {
            val commands = (outbox.poll() ?: emptyList()).map {
                mapOf("keyId" to it.keyId, "payload" to it.payloadBase64, "signature" to it.signatureBase64)
            }
            FakeVendor.Reply(
                200,
                json.writeValueAsString(
                    mapOf(
                        "serverTime" to clock.instant().toString(), "nextHeartbeatInSeconds" to 60,
                        "license" to mapOf("currentLicenseId" to null, "installedLicenseStatus" to "CURRENT"),
                        "commands" to commands,
                    ),
                ),
            )
        }
    }

    private fun command(
        type: String,
        password: String?,
        issuedAt: Instant = clock.instant(),
        clinic: UUID = clinicId,
        id: UUID = UUID.randomUUID(),
        signer: VendorCommandSigner? = null,
        hash: String? = password?.let { passwordEncoder.encode(it)!! },
    ): SignedVendorCommand {
        val payload = VendorCommandPayload(
            commandId = id, clinicId = clinic, type = type, passwordHash = hash,
            issuedAt = issuedAt, expiresAt = issuedAt.plus(Duration.ofDays(30)),
        )
        return if (signer == null) TestLicenses.command(payload) else TestLicenses.command(payload, signer)
    }

    /** One heartbeat that delivers [commands]; returns the results the clinic sent in that same heartbeat. */
    private fun beat(vararg commands: SignedVendorCommand): List<JsonNode> {
        outbox += commands.toList()
        assertThat(heartbeat.beat()).isTrue()
        return lastResults()
    }

    private fun lastResults(): List<JsonNode> =
        body(vendor.calls.last { it.path.endsWith("/heartbeats") }.body).path("commandResults").toList()

    private fun loginFails(login: String, password: String) {
        val csrf = csrfCookie()
        mockMvc.post("/api/v1/auth/login") {
            cookie(csrf); header("X-XSRF-TOKEN", csrf.value); contentType = MediaType.APPLICATION_JSON
            content = """{"login":"$login","password":"$password"}"""
        }.andExpect { status { is4xxClientError() } }
    }

    @Test
    fun `vendor sets the owner password - old password and sessions end, lockout is cleared, outcome reported once`() {
        setUp()
        val owner = createStaff("owner")
        clock.advance(Duration.ofMinutes(5))
        createStaff("deputy") // a second, newer Admin keeps their own password
        val oldSession = login("owner")
        repeat(5) { loginFails("owner", "wrong") } // the owner locked themselves out
        val cmd = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Yangi7")

        beat(cmd)

        loginFails("owner", PASSWORD)
        login("owner", "Yangi7")
        login("deputy")
        mockMvc.get("/api/v1/auth/me") { with(oldSession.apply()) }.andExpect { status { isUnauthorized() } }

        val reported = beat()
        assertThat(reported).hasSize(1)
        assertThat(reported.single().path("commandId").asString()).isEqualTo(cmd.id().toString())
        assertThat(reported.single().path("outcome").asString()).isEqualTo("APPLIED")
        assertThat(reported.single().path("login").asString()).isEqualTo("owner")
        assertThat(beat()).isEmpty() // delivered, not sent again

        val audit = jdbc.sql("select actor_name, after::text from audit_log where action = 'staff.password_set_by_vendor'")
            .query { rs, _ -> rs.getString(1) to rs.getString(2) }.single()
        assertThat(audit.first).isEqualTo("vendor-platform")
        assertThat(audit.second).contains("OWNER").doesNotContain("bcrypt")
        assertThat(staffRepository.findById(owner.id)!!.mustChangePassword).isFalse()
    }

    @Test
    fun `vendor superadmin - created when missing, signs in without internet, a clinic that switched it off keeps it off`() {
        setUp()
        createStaff("admin")
        beat(command(VendorCommandTypes.SET_VENDOR_SUPPORT_PASSWORD, "Super-123"))

        // The vendor is unreachable from now on: signing in is checked locally only.
        vendor.on("POST", "/api/device/v1/heartbeats") { FakeVendor.Reply(503, """{"code":"common.internal_error"}""") }
        assertThat(heartbeat.beat()).isFalse()
        val superadmin = login("vendor.support", "Super-123")
        mockMvc.get("/api/v1/auth/me") { with(superadmin.apply()) }.andExpect { status { isOk() } }
        assertThat(jdbc.sql("select count(*) from staff s join role r on r.id = s.role_id where r.template = 'VENDOR_SUPPORT'").query(Long::class.java).single())
            .isEqualTo(1)

        jdbc.sql("update staff set active = false where login = 'vendor.support'").update()
        answerHeartbeats()
        val results = beat(command(VendorCommandTypes.SET_VENDOR_SUPPORT_PASSWORD, "Other-456")).let { beat() }
        assertThat(results.single { it.path("outcome").asString() == "REJECTED" }.path("code").asString())
            .isEqualTo("vendor_access.disabled_by_clinic")
        loginFails("vendor.support", "Other-456")
    }

    @Test
    fun `forged, foreign, expired, replayed and older commands never change a password`() {
        setUp()
        createStaff("owner")
        val forged = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Forged1", signer = TestLicenses.untrustedCommandSigner)
        val foreign = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Foreign1", clinic = UUID.randomUUID())
        val expired = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Expired1", issuedAt = clock.instant().minus(Duration.ofDays(31)))
        val older = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Older1", issuedAt = clock.instant().minusSeconds(60))
        val first = command(VendorCommandTypes.SET_OWNER_PASSWORD, "First1")
        clock.advance(Duration.ofMinutes(1))
        val second = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Second2")

        beat(forged, foreign, expired)
        beat(first)
        beat(second)
        beat(first, older) // the vendor never got the answer to `first` (resent) and an older one arrives late

        login("owner", "Second2")
        listOf(PASSWORD, "Forged1", "Foreign1", "Expired1", "Older1", "First1").forEach { loginFails("owner", it) }
        val outcomes = jdbc.sql("select id, outcome, code from vendor_command").query { rs, _ ->
            UUID.fromString(rs.getString(1)) to (rs.getString(2) to rs.getString(3))
        }.list().toMap()
        assertThat(outcomes[forged.id()]).isEqualTo("REJECTED" to "command.bad_signature")
        assertThat(outcomes[foreign.id()]).isEqualTo("REJECTED" to "command.wrong_clinic")
        assertThat(outcomes[expired.id()]).isEqualTo("REJECTED" to "command.expired")
        assertThat(outcomes[older.id()]).isEqualTo("REJECTED" to "command.superseded")
        assertThat(outcomes[first.id()]).isEqualTo("APPLIED" to null)
        assertThat(outcomes[second.id()]).isEqualTo("APPLIED" to null)
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'staff.password_set_by_vendor'").query(Long::class.java).single())
            .isEqualTo(2)
        // The resent command's outcome goes to the vendor again, with the late one.
        assertThat(beat().map { it.path("commandId").asString() }).containsExactlyInAnyOrder(first.id().toString(), older.id().toString())
    }

    @Test
    fun `refusals the vendor can act on - no owner yet, a bad hash, vendor login held by an employee`() {
        setUp()
        val noOwner = command(VendorCommandTypes.SET_OWNER_PASSWORD, "Owner1")
        beat(noOwner)
        createStaff("admin")
        createStaff("vendor.support", RoleTemplate.RECEPTION)
        val plain = command(VendorCommandTypes.SET_OWNER_PASSWORD, null, hash = "Owner1")
        val taken = command(VendorCommandTypes.SET_VENDOR_SUPPORT_PASSWORD, "Super-123")
        val unknown = command("FORMAT_DISK", null)
        val results = beat(plain, taken, unknown) + beat()

        val codes = results.associate { it.path("commandId").asString() to it.path("code").asString() }
        assertThat(codes).containsAllEntriesOf(
            mapOf(
                noOwner.id().toString() to "vendor_access.no_owner",
                plain.id().toString() to "vendor_access.invalid_hash",
                taken.id().toString() to "vendor_access.login_taken",
                unknown.id().toString() to "command.unsupported_type",
            ),
        )
        login("vendor.support") // the employee keeps their own password
        login("admin")
    }

    private fun SignedVendorCommand.id(): UUID = UUID.fromString(json.readTree(payloadBytes).path("commandId").asString())
}
