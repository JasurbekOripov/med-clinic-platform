package uz.medclinic.clinic.backup

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import tools.jackson.databind.JsonNode
import uz.medclinic.clinic.backup.application.BackupCrypto
import uz.medclinic.clinic.identity.domain.RoleTemplate
import uz.medclinic.clinic.identity.domain.StaffMember
import uz.medclinic.clinic.support.IntegrationTest

class BackupApiTest : IntegrationTest() {
    private lateinit var admin: StaffMember

    @BeforeEach
    fun setUp() {
        pairClinic()
        admin = createStaff()
    }

    private fun json(r: ResultActionsDsl): JsonNode = body(r.andReturn().response.contentAsString)

    private fun status() = body(mockMvc.get("/api/v1/backups") { with(asStaff(admin)) }.andReturn().response.contentAsString)

    private fun runAndWait(): JsonNode {
        val before = status().path("runs").size()
        mockMvc.post("/api/v1/backups/run") { with(asStaff(admin)) }.andExpect { status { isAccepted() } }
        repeat(200) { val s = status(); if (!s.path("running").asBoolean() && s.path("runs").size() > before) return s.path("runs")[0]; Thread.sleep(50) }
        error("backup did not finish")
    }

    private fun keyCall(path: String, key: String?) = mockMvc.post("/api/v1/backups/key$path") {
        with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = if (key == null) "{}" else """{"recoveryKey":"$key"}"""
    }

    // The stand-in for pg_dump is a shell script (fake-pg-dump.sh): it runs on Linux and macOS, not on Windows.
    @DisabledOnOs(OS.WINDOWS)
    @Test
    fun `no plain backup is ever written, the backup made after the key is created opens only with that key`() {
        mockMvc.get("/api/v1/backups/health") { with(asStaff(admin)) }.andExpect { jsonPath("$.stale") { value(true) } }
        val refused = runAndWait()
        assertThat(refused.path("status").asString()).isEqualTo("FAILED")
        assertThat(refused.path("error").asString()).isEqualTo("backup.no_key")

        val recoveryKey = json(mockMvc.post("/api/v1/backups/key") { with(asStaff(admin)) }.andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
        }).path("recoveryKey").asString()
        // Shown once: a second "create" is refused, and the key is nowhere in the database or the audit log.
        mockMvc.post("/api/v1/backups/key") { with(asStaff(admin)) }.andExpect { jsonPath("$.code") { value("backup.key_exists") } }
        val secretPart = recoveryKey.takeLast(11)
        assertThat(jdbc.sql("""select count(*) from audit_log where cast("after" as text) like :k or cast("before" as text) like :k""")
            .param("k", "%$secretPart%").query(Long::class.java).single()).isZero()
        assertThat(status().path("keyId").asString()).matches("[0-9A-F]{4}(-[0-9A-F]{4}){3}")

        val run = runAndWait()
        assertThat(run.path("status").asString()).isEqualTo("SUCCESS")
        val file = Path.of(status().path("directory").asString()).resolve(run.path("fileName").asString())
        assertThat(file.name).startsWith("medclinic-").endsWith(".dump.enc")
        val plain = ByteArrayOutputStream().also { out -> Files.newInputStream(file).use { BackupCrypto.decrypt(recoveryKey, it, out) } }
        assertThat(plain.toString(Charsets.UTF_8)).startsWith("FAKE-DUMP")
        assertThat(status().path("stale").asBoolean()).isFalse()
        assertThat(jdbc.sql("select count(*) from audit_log where action = 'backup.requested'").query(Long::class.java).single()).isEqualTo(2)
    }

    @Test
    fun `the key is checked and replaced only with the current recovery key`() {
        val first = json(mockMvc.post("/api/v1/backups/key") { with(asStaff(admin)) }).path("recoveryKey").asString()
        keyCall("/check", first).andExpect { jsonPath("$.matches") { value(true) } }
        keyCall("/check", BackupCrypto.newKeyPair().second).andExpect { jsonPath("$.matches") { value(false) } }
        keyCall("/check", "nonsense").andExpect { jsonPath("$.matches") { value(false) } }
        keyCall("/replace", null).andExpect { jsonPath("$.fieldErrors[0].code") { value("backup.wrong_key") } }
        val oldId = status().path("keyId").asString()
        val second = json(keyCall("/replace", first).andExpect { status { isOk() } }).path("recoveryKey").asString()
        assertThat(second).isNotEqualTo(first)
        assertThat(status().path("keyId").asString()).isNotEqualTo(oldId)
        keyCall("/check", first).andExpect { jsonPath("$.matches") { value(false) } }
        assertThat(jdbc.sql("select count(*) from audit_log where action in ('backup.key_created', 'backup.key_replaced')").query(Long::class.java).single())
            .isEqualTo(2)
        val reception = createStaff("reception", RoleTemplate.RECEPTION)
        mockMvc.post("/api/v1/backups/key") { with(asStaff(reception)) }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `only the admin sees and changes backups, retention is validated`() {
        val reception = createStaff("reception", RoleTemplate.RECEPTION)
        mockMvc.get("/api/v1/backups") { with(asStaff(reception)) }.andExpect { status { isForbidden() } }
        mockMvc.post("/api/v1/backups/run") { with(asStaff(reception)) }.andExpect { status { isForbidden() } }
        mockMvc.put("/api/v1/backups/settings") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"retentionDays":1}"""
        }.andExpect { status { isBadRequest() } }
        mockMvc.put("/api/v1/backups/settings") {
            with(asStaff(admin)); contentType = MediaType.APPLICATION_JSON; content = """{"retentionDays":60}"""
        }.andExpect { jsonPath("$.retentionDays") { value(60) } }
    }
}
