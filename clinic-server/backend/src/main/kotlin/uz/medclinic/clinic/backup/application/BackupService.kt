package uz.medclinic.clinic.backup.application

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.audit.api.AuditEvent
import uz.medclinic.clinic.audit.api.AuditRecorder
import uz.medclinic.clinic.backup.BackupProperties
import uz.medclinic.clinic.backup.domain.BackupKey
import uz.medclinic.clinic.backup.domain.BackupRun
import uz.medclinic.clinic.backup.domain.BackupRunRepository
import uz.medclinic.clinic.backup.domain.BackupStatus
import uz.medclinic.clinic.backup.domain.BackupTrigger
import uz.medclinic.clinic.backup.domain.MirrorStatus
import uz.medclinic.common.Ids
import uz.medclinic.platform.domain.DomainException
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class BackupStatusView(
    val enabled: Boolean,
    val directory: String,
    val retentionDays: Int,
    val freeSpaceBytes: Long?,
    val mirrorDirectory: String?,
    val mirrorFreeSpaceBytes: Long?,
    /** Fingerprint of the recovery key backups are encrypted to; null until the owner creates one. */
    val keyId: String?,
    val keyCreatedAt: java.time.Instant?,
    val lastSuccess: BackupRun?,
    /** No successful backup in the last [STALE_AFTER]: the Admin sees a warning. */
    val stale: Boolean,
    val running: Boolean,
    val runs: List<BackupRun>,
)

@Service
class BackupService(
    private val properties: BackupProperties,
    private val runs: BackupRunRepository,
    private val audit: AuditRecorder,
    private val clock: Clock,
    @Value("\${spring.datasource.url}") private val dbUrl: String,
    @Value("\${spring.datasource.username}") private val dbUser: String,
    @Value("\${spring.datasource.password}") private val dbPassword: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val busy = AtomicBoolean(false)
    private val runner = DumpRunner(properties.command, Path.of(properties.directory).toAbsolutePath(), properties.timeout)
    private val mirror: Path? = properties.mirrorDirectory?.takeIf { it.isNotBlank() }?.let { Path.of(it).toAbsolutePath() }

    @Scheduled(cron = "\${clinic.backup.cron:0 30 2 * * *}", zone = "Asia/Tashkent")
    fun nightly() {
        if (properties.enabled) run(BackupTrigger.SCHEDULED, null, Ids.newId())
    }

    /** Starts a backup in the background (Admin's "back up now"); returns at once. */
    @Transactional
    fun startManual(): UUID {
        val by = CurrentActor.staffId()
        if (busy.get()) throw DomainException("backup.already_running", DomainException.Kind.CONFLICT)
        val id = Ids.newId()
        audit.record(AuditEvent("backup.requested", "backup", id))
        Thread.ofVirtual().name("backup-manual").start { run(BackupTrigger.MANUAL, by, id) }
        return id
    }

    /** One backup at a time; the outcome is stored in `backup_run` (and the server log), never thrown to the caller. */
    fun run(trigger: BackupTrigger, by: UUID?, id: UUID): BackupRun? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            val started = BackupRun(id, clock.instant(), null, BackupStatus.RUNNING, trigger, by, null, null, null, null)
            runs.insert(started)
            val finished = try {
                // Never a plain backup: without the owner's key there is nothing safe to write.
                val key = runs.key() ?: throw DumpFailed(NO_KEY)
                val result = runner.dump(DbTarget.fromJdbc(dbUrl, dbUser, dbPassword), started.startedAt, key.publicKey)
                val retention = runs.retentionDays()
                runner.cleanup(retention, properties.keepAtLeast, clock.instant()).forEach { log.info("Old backup removed: {}", it) }
                val done = started.copy(finishedAt = clock.instant(), status = BackupStatus.SUCCESS, fileName = result.file.fileName.toString(), sizeBytes = result.sizeBytes, sha256 = result.sha256)
                if (mirror == null) done else try {
                    runner.mirror(result.file, mirror)
                    runner.cleanup(retention, properties.keepAtLeast, clock.instant(), mirror).forEach { log.info("Old mirrored backup removed: {}", it) }
                    done.copy(mirrorStatus = MirrorStatus.OK)
                } catch (e: Exception) {
                    log.error("Backup mirror copy failed: {}", e.message)
                    done.copy(mirrorStatus = MirrorStatus.FAILED, mirrorError = (e.message ?: e.javaClass.simpleName).take(1000))
                }
            } catch (e: Exception) {
                log.error("Backup failed: {}", e.message)
                started.copy(finishedAt = clock.instant(), status = BackupStatus.FAILED, error = (e.message ?: e.javaClass.simpleName).take(1000))
            }
            runs.update(finished)
            return finished
        } finally {
            busy.set(false)
        }
    }

    fun status(): BackupStatusView {
        val last = runs.lastSuccess()
        val now = clock.instant()
        val key = runs.key()
        return BackupStatusView(
            properties.enabled, Path.of(properties.directory).toAbsolutePath().toString(), runs.retentionDays(), runner.freeSpace(),
            mirror?.toString(), mirror?.let(runner::freeSpace), key?.let { fingerprint(it.publicKey) }, key?.createdAt,
            last, last == null || last.startedAt.isBefore(now.minus(STALE_AFTER)), busy.get(), runs.recent(30),
        )
    }

    /**
     * Light check for the warning banner. (No default arguments in this class: it is a Spring proxy, and Kotlin's
     * default-argument bridge would run against the proxy's empty fields.)
     */
    fun isStale(): Boolean = runs.lastSuccess()?.startedAt?.isBefore(clock.instant().minus(STALE_AFTER)) ?: true

    @Transactional
    fun setRetentionDays(days: Int?) {
        if (days == null || days !in 3..365) throw ValidationException("retentionDays", "validation.range", mapOf("min" to 3, "max" to 365))
        val before = runs.retentionDays()
        runs.setRetentionDays(days)
        audit.record(AuditEvent("backup.settings_updated", "backup", null, before = mapOf("retentionDays" to before), after = mapOf("retentionDays" to days)))
    }

    // ---------- recovery key ----------

    /**
     * Creates the key pair the first time. The recovery key is returned once, for the owner to print and keep away from
     * the server; only the public half is stored, so nobody who takes over the server can read the backups.
     */
    @Transactional
    fun createKey(): String {
        if (runs.key() != null) throw DomainException("backup.key_exists", DomainException.Kind.CONFLICT)
        return newKey(null)
    }

    /**
     * Replacing needs the current recovery key: someone who got into the Admin account must not be able to switch
     * future backups to a key of their own. A lost key is replaced only on the server itself (see the install guide).
     */
    @Transactional
    fun replaceKey(currentRecoveryKey: String?): String {
        val current = runs.key() ?: throw DomainException("backup.no_key", DomainException.Kind.CONFLICT)
        if (!matches(current, currentRecoveryKey)) throw ValidationException("recoveryKey", "backup.wrong_key")
        return newKey(current)
    }

    /** Lets the owner confirm that the paper key really opens the backups; nothing is stored. */
    @Transactional
    fun checkKey(recoveryKey: String?): Boolean {
        val current = runs.key() ?: throw DomainException("backup.no_key", DomainException.Kind.CONFLICT)
        val ok = matches(current, recoveryKey)
        audit.record(AuditEvent("backup.key_checked", "backup", null, after = mapOf("matches" to ok)))
        return ok
    }

    private fun newKey(before: BackupKey?): String {
        val (publicKey, recoveryKey) = BackupCrypto.newKeyPair()
        val key = BackupKey(publicKey, clock.instant())
        runs.setKey(key)
        audit.record(
            AuditEvent(
                if (before == null) "backup.key_created" else "backup.key_replaced", "backup", null,
                before = before?.let { mapOf("keyId" to fingerprint(it.publicKey)) }, after = mapOf("keyId" to fingerprint(publicKey)),
            ),
        )
        return recoveryKey
    }

    private fun matches(key: BackupKey, recoveryKey: String?): Boolean =
        try {
            BackupCrypto.publicKeyOf(recoveryKey.orEmpty()).contentEquals(key.publicKey)
        } catch (_: BadRecoveryKey) {
            false
        }

    private fun fingerprint(publicKey: ByteArray): String =
        BackupCrypto.keyId(publicKey).joinToString("") { "%02X".format(it) }.chunked(4).joinToString("-")

    companion object {
        /** Stored as the run's error; the screen shows the translated text and the "create key" step. */
        const val NO_KEY = "backup.no_key"
        val STALE_AFTER: Duration = Duration.ofHours(36)
    }
}
