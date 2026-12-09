package uz.medclinic.clinic.backup.application

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.system.exitProcess

/**
 * Restore helper, run by the installer or vendor support on any PC with Java, never by the web app:
 *
 * `java -cp clinic-server.jar -Dloader.main=uz.medclinic.clinic.backup.application.BackupDecryptKt
 *   org.springframework.boot.loader.launch.PropertiesLauncher <file.dump.enc> <file.dump>`
 *
 * The recovery key is asked for on the console (not the command line, which is saved in shell history). The output
 * is the plain `pg_dump` file for `pg_restore`.
 */
fun main(args: Array<String>) {
    if (args.size != 2) {
        System.err.println("Usage: BackupDecrypt <backup.dump.enc> <output.dump>")
        exitProcess(64)
    }
    val input = Path.of(args[0])
    val output = Path.of(args[1])
    if (Files.exists(output)) {
        System.err.println("Output file already exists: $output")
        exitProcess(65)
    }
    val key = System.console()?.readPassword("Recovery key (MCRK-...): ")?.let(::String) ?: readlnOrNull().orEmpty()
    val part = output.resolveSibling(output.fileName.toString() + ".part")
    try {
        Files.newInputStream(input).buffered().use { from ->
            Files.newOutputStream(part).buffered().use { to -> BackupCrypto.decrypt(key, from, to) }
        }
        Files.move(part, output, StandardCopyOption.ATOMIC_MOVE)
        println("Decrypted to $output")
    } catch (e: BadRecoveryKey) {
        Files.deleteIfExists(part)
        System.err.println("This recovery key does not fit this backup (or it was mistyped).")
        exitProcess(1)
    } catch (e: CorruptBackup) {
        Files.deleteIfExists(part)
        System.err.println("Backup cannot be read: ${e.message}")
        exitProcess(2)
    }
}
