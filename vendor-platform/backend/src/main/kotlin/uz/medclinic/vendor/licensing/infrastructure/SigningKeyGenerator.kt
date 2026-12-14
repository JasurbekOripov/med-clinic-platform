package uz.medclinic.vendor.licensing.infrastructure

import uz.medclinic.license.Ed25519Keys
import java.nio.charset.StandardCharsets
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import kotlin.system.exitProcess

/**
 * Creates the vendor's license signing key pair outside the running app. The Windows installer runs it once, with the
 * JRE it brings (no OpenSSL there):
 *
 *     java -cp vendor-platform.jar -Dloader.main=uz.medclinic.vendor.licensing.infrastructure.SigningKeyGenerator
 *          org.springframework.boot.loader.launch.PropertiesLauncher <folder> <keyId>
 *
 * Writes [PRIVATE_FILE], its `.pub` (the files [SigningKeys] loads) and [KEYRING_LINE_FILE]: `<keyId>=<base64 SPKI>`,
 * the line Clinic Server release builds put into `license/keyring.properties`.
 *
 * Never overwrites: losing or replacing the key means re-issuing every license. Exit code 0 = created,
 * 3 = a key already exists there (nothing changed), 1 = error.
 */
object SigningKeyGenerator {
    const val PRIVATE_FILE = "vendor-license.pem"
    const val PUBLIC_FILE = "$PRIVATE_FILE.pub"
    const val KEYRING_LINE_FILE = "keyring-line.txt"
    const val EXIT_EXISTS = 3

    /** Also a valid `.properties` key: the clinic keyring is `keyId=base64`. */
    private val keyIdPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size != 2) {
            System.err.println("usage: SigningKeyGenerator <folder> <keyId>")
            exitProcess(1)
        }
        val code = try {
            val line = generate(Path.of(args[0]), args[1])
            // The public key line only: it is meant to be copied (into the clinic keyring); the private key is never printed.
            println(line)
            0
        } catch (e: FileAlreadyExistsException) {
            System.err.println("A license signing key already exists: ${e.file}")
            EXIT_EXISTS
        } catch (e: Exception) {
            System.err.println("Could not create the license signing key: ${e.message}")
            1
        }
        exitProcess(code)
    }

    /** Creates the key files in [folder] and returns the keyring line. Throws [FileAlreadyExistsException] if any exists. */
    fun generate(folder: Path, keyId: String): String {
        require(keyIdPattern.matches(keyId)) { "Key id must be 1-64 letters, digits, '.', '_' or '-', got '$keyId'" }
        Files.createDirectories(folder)
        val files = listOf(PRIVATE_FILE, PUBLIC_FILE, KEYRING_LINE_FILE).map(folder::resolve)
        files.firstOrNull(Files::exists)?.let { throw FileAlreadyExistsException(it.toString()) }

        val pair = Ed25519Keys.generate()
        val line = "$keyId=${Ed25519Keys.publicKeyToBase64(pair.public)}"
        val (privateFile, publicFile, lineFile) = files
        // The private key file is created owner-only where the file system knows POSIX modes (on Windows the folder's
        // ACL, set by the installer, decides). CREATE_NEW: a key that appeared meanwhile is never replaced.
        writeNew(privateFile, Ed25519Keys.privateKeyToPem(pair.private), ownerOnly = true)
        try {
            writeNew(publicFile, Ed25519Keys.publicKeyToPem(pair.public))
            writeNew(lineFile, line + "\n")
        } catch (e: Exception) {
            // Half a key pair would make the app fail at startup; take back what this call created.
            listOf(privateFile, publicFile).forEach { runCatching { Files.deleteIfExists(it) } }
            throw e
        }
        return line
    }

    private fun writeNew(file: Path, text: String, ownerOnly: Boolean = false) {
        if (ownerOnly && file.fileSystem.supportedFileAttributeViews().contains("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            Files.writeString(file, text, StandardCharsets.US_ASCII, StandardOpenOption.TRUNCATE_EXISTING)
        } else {
            Files.writeString(file, text, StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        }
    }
}
