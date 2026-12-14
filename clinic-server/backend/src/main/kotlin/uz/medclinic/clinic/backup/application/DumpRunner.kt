package uz.medclinic.clinic.backup.application

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

data class DbTarget(val host: String, val port: Int, val database: String, val user: String, val password: String) {
    companion object {
        /** `jdbc:postgresql://host:5432/clinic?ssl=false` → host, port, database. */
        fun fromJdbc(url: String, user: String, password: String): DbTarget {
            require(url.startsWith("jdbc:postgresql://")) { "Only PostgreSQL JDBC URLs are supported" }
            val uri = URI(url.removePrefix("jdbc:"))
            return DbTarget(uri.host ?: "localhost", if (uri.port > 0) uri.port else 5432, uri.path.trim('/'), user, password)
        }
    }
}

data class DumpResult(val file: Path, val sizeBytes: Long, val sha256: String)

class DumpFailed(message: String) : RuntimeException(message)

/**
 * Runs PostgreSQL's dump tool and encrypts its output on the fly into [directory], so the plain database never touches
 * the disk. The password goes through the `PGPASSWORD` environment variable, never the command line (which other users
 * of the PC could see). Writes to a `.part` file and renames it only on success, so a half-written file is never
 * mistaken for a backup.
 */
class DumpRunner(private val command: String, private val directory: Path, private val timeout: Duration) {
    fun dump(target: DbTarget, at: Instant, publicKey: ByteArray): DumpResult {
        Files.createDirectories(directory)
        val name = "medclinic-${FILE_TIME.format(LocalDateTime.ofInstant(at, ZONE))}$EXTENSION"
        val part = directory.resolve("$name.part")
        val file = directory.resolve(name)
        val process = ProcessBuilder(
            command, "--format=custom", "--no-owner", "--no-privileges",
            "--host", target.host, "--port", target.port.toString(), "--username", target.user, "--dbname", target.database,
        ).also { it.environment()["PGPASSWORD"] = target.password }.start()
        val errors = StringBuilder()
        val errorReader = Thread.ofVirtual().start { errors.append(process.errorStream.bufferedReader().readText()) }
        val timedOut = AtomicBoolean(false)
        val watchdog = Thread.ofVirtual().start {
            try {
                if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                    timedOut.set(true)
                    process.destroyForcibly()
                }
            } catch (_: InterruptedException) {
                // finished in time
            }
        }
        try {
            Files.newOutputStream(part).buffered(1 shl 16).use { out -> BackupCrypto.encrypt(publicKey, process.inputStream, out) }
            // The dump's output has ended; the process exits right after (or was killed by the watchdog).
            process.waitFor()
            errorReader.join()
            if (timedOut.get()) throw DumpFailed("timeout after $timeout")
            if (process.exitValue() != 0) throw DumpFailed("exit ${process.exitValue()}: ${errors.toString().trim().take(800)}")
            Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return DumpResult(file, file.fileSize(), sha256(file))
        } catch (e: Exception) {
            process.destroyForcibly()
            Files.deleteIfExists(part)
            throw e as? DumpFailed ?: DumpFailed(e.message ?: e.javaClass.simpleName)
        } finally {
            watchdog.interrupt()
        }
    }

    /** Copies a finished backup to [mirror] (part file, then rename), so a second disk holds the same encrypted file. */
    fun mirror(file: Path, mirror: Path) {
        Files.createDirectories(mirror)
        val part = mirror.resolve(file.fileName.toString() + ".part")
        try {
            Files.copy(file, part, StandardCopyOption.REPLACE_EXISTING)
            Files.move(part, mirror.resolve(file.fileName), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: Exception) {
            Files.deleteIfExists(part)
            throw e
        }
    }

    /**
     * Deletes backup files older than [retentionDays], always keeping the newest [keepAtLeast]. Leftover `.part` files
     * of interrupted runs are removed too. Returns the deleted file names.
     */
    fun cleanup(retentionDays: Int, keepAtLeast: Int, now: Instant, directory: Path = this.directory): List<String> {
        if (!Files.isDirectory(directory)) return emptyList()
        val files = directory.listDirectoryEntries("medclinic-*").filter { it.isRegularFile() }
        val parts = files.filter { it.name.endsWith(".part") && it.getLastModifiedTime().toInstant().isBefore(now.minus(timeout)) }
        // Encrypted files, and plain ones made before encryption existed.
        val dumps = files.filter { it.name.endsWith(EXTENSION) || it.name.endsWith(".dump") }.sortedByDescending { it.name }
        val limit = now.minus(Duration.ofDays(retentionDays.toLong()))
        val old = dumps.drop(keepAtLeast).filter { it.getLastModifiedTime().toInstant().isBefore(limit) }
        return (parts + old).map { Files.deleteIfExists(it); it.name }
    }

    fun freeSpace(directory: Path = this.directory): Long? =
        runCatching { Files.createDirectories(directory); Files.getFileStore(directory).usableSpace }.getOrNull()

    private fun sha256(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val EXTENSION = ".dump.enc"
        private val ZONE: ZoneId = ZoneId.of("Asia/Tashkent")
        private val FILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}
