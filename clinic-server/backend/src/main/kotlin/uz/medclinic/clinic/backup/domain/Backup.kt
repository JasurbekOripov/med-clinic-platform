package uz.medclinic.clinic.backup.domain

import java.time.Instant
import java.util.UUID

enum class BackupStatus { RUNNING, SUCCESS, FAILED }

enum class BackupTrigger { SCHEDULED, MANUAL }

enum class MirrorStatus { OK, FAILED }

/** The public half of the owner's recovery key; backups are impossible without it. */
data class BackupKey(val publicKey: ByteArray, val createdAt: Instant) {
    override fun equals(other: Any?) = other is BackupKey && publicKey.contentEquals(other.publicKey) && createdAt == other.createdAt
    override fun hashCode() = publicKey.contentHashCode() * 31 + createdAt.hashCode()
}

data class BackupRun(
    val id: UUID,
    val startedAt: Instant,
    val finishedAt: Instant?,
    val status: BackupStatus,
    val trigger: BackupTrigger,
    val triggeredBy: UUID?,
    val fileName: String?,
    val sizeBytes: Long?,
    val sha256: String?,
    val error: String?,
    val mirrorStatus: MirrorStatus? = null,
    val mirrorError: String? = null,
)

interface BackupRunRepository {
    fun insert(run: BackupRun)
    fun update(run: BackupRun)
    fun recent(limit: Int): List<BackupRun>
    fun lastSuccess(): BackupRun?
    fun running(): BackupRun?
    fun retentionDays(): Int
    fun setRetentionDays(days: Int)
    fun key(): BackupKey?
    fun setKey(key: BackupKey)
}
