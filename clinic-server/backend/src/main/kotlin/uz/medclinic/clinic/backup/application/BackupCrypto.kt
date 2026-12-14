package uz.medclinic.clinic.backup.application

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.XECPrivateKey
import java.security.interfaces.XECPublicKey
import java.security.spec.NamedParameterSpec
import java.security.spec.XECPrivateKeySpec
import java.security.spec.XECPublicKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BadRecoveryKey : RuntimeException("bad recovery key")

class CorruptBackup(message: String) : RuntimeException(message)

/**
 * Public-key encryption of backup files, so a backup stays unreadable even to someone who takes over the clinic
 * server: the server keeps only the public key and can encrypt, never decrypt. The private key is the owner's
 * recovery key, shown once and kept on paper away from the server.
 *
 * Construction (standard parts only): X25519 with a fresh ephemeral key per file → HKDF-SHA256 → AES-256-GCM over
 * 1 MiB chunks with a counter nonce and a "last chunk" flag (the STREAM construction), with the header as associated
 * data. So a file cannot be read, altered, reordered or cut short without detection.
 *
 * File layout: `MCBK` · version 1 · key id (8 bytes) · ephemeral public key (32) · chunk size (int) · chunks.
 */
object BackupCrypto {
    private const val MAGIC = "MCBK"
    private const val VERSION: Byte = 1
    private const val TAG_BYTES = 16
    private const val KEY_BYTES = 32
    private const val HEADER_BYTES = 4 + 1 + 8 + KEY_BYTES + 4
    const val CHUNK = 1 shl 20
    private val X25519 = NamedParameterSpec.X25519
    private val random = SecureRandom()

    /** A new key pair: the raw public key (stored on the server) and the printable recovery key (never stored). */
    fun newKeyPair(): Pair<ByteArray, String> {
        val pair = KeyPairGenerator.getInstance("X25519").generateKeyPair()
        val scalar = (pair.private as XECPrivateKey).scalar.orElseThrow()
        return rawPublic(pair.public as XECPublicKey) to RecoveryKey.format(scalar)
    }

    /** The public key that belongs to a recovery key; [BadRecoveryKey] if it was mistyped. */
    fun publicKeyOf(recoveryKey: String): ByteArray = publicOf(RecoveryKey.parse(recoveryKey))

    /** Short fingerprint of a public key, written into every file and shown to the Admin. */
    fun keyId(publicKey: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(8)

    fun encrypt(publicKey: ByteArray, input: InputStream, output: OutputStream) {
        require(publicKey.size == KEY_BYTES) { "X25519 public key expected" }
        val ephemeral = KeyPairGenerator.getInstance("X25519").generateKeyPair()
        val ephemeralPublic = rawPublic(ephemeral.public as XECPublicKey)
        val header = header(keyId(publicKey), ephemeralPublic)
        val key = deriveKey(agree(ephemeral.private, publicKey), ephemeralPublic, publicKey)
        output.write(header)
        chunks(input, CHUNK) { counter, last, bytes, length ->
            output.write(cipher(Cipher.ENCRYPT_MODE, key, counter, last, header).doFinal(bytes, 0, length))
        }
        output.flush()
    }

    fun decrypt(recoveryKey: String, input: InputStream, output: OutputStream) {
        val scalar = RecoveryKey.parse(recoveryKey)
        val publicKey = publicOf(scalar)
        val data = DataInputStream(input)
        val header = ByteArray(HEADER_BYTES)
        try {
            data.readFully(header)
        } catch (_: EOFException) {
            throw CorruptBackup("not a backup file")
        }
        val buf = ByteBuffer.wrap(header)
        if (String(ByteArray(4).also(buf::get), Charsets.US_ASCII) != MAGIC || buf.get() != VERSION) throw CorruptBackup("not a backup file")
        val keyId = ByteArray(8).also(buf::get)
        if (!keyId.contentEquals(keyId(publicKey))) throw BadRecoveryKey()
        val ephemeralPublic = ByteArray(KEY_BYTES).also(buf::get)
        val chunk = buf.getInt()
        if (chunk != CHUNK) throw CorruptBackup("unsupported chunk size")
        val private = KeyFactory.getInstance("X25519").generatePrivate(XECPrivateKeySpec(X25519, scalar))
        val key = deriveKey(agree(private, ephemeralPublic), ephemeralPublic, publicKey)
        chunks(data, CHUNK + TAG_BYTES) { counter, last, bytes, length ->
            if (length < TAG_BYTES) throw CorruptBackup("file is cut short")
            try {
                output.write(cipher(Cipher.DECRYPT_MODE, key, counter, last, header).doFinal(bytes, 0, length))
            } catch (_: AEADBadTagException) {
                throw CorruptBackup("file is damaged or was changed")
            }
        }
        output.flush()
    }

    /** Reads the key id from a file header without the key, to tell which recovery key it needs. */
    fun keyIdOf(input: InputStream): ByteArray? {
        val header = input.readNBytes(HEADER_BYTES)
        if (header.size < HEADER_BYTES || String(header, 0, 4, Charsets.US_ASCII) != MAGIC) return null
        return header.copyOfRange(5, 13)
    }

    private fun header(keyId: ByteArray, ephemeralPublic: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES).put(MAGIC.toByteArray(Charsets.US_ASCII)).put(VERSION).put(keyId).put(ephemeralPublic).putInt(CHUNK).array()

    private fun cipher(mode: Int, key: ByteArray, counter: Long, last: Boolean, header: ByteArray): Cipher {
        val nonce = ByteBuffer.allocate(12).put(0).put(0).put(0).putLong(counter).put(if (last) 1 else 0).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(header)
        }
    }

    private fun agree(private: java.security.PrivateKey, peerPublic: ByteArray): ByteArray =
        KeyAgreement.getInstance("X25519").run {
            init(private)
            doPhase(KeyFactory.getInstance("X25519").generatePublic(XECPublicKeySpec(X25519, uOf(peerPublic))), true)
            generateSecret()
        }

    /** HKDF-SHA256 (RFC 5869) with both public keys as salt. */
    private fun deriveKey(shared: ByteArray, ephemeralPublic: ByteArray, publicKey: ByteArray): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(ephemeralPublic + publicKey, "HmacSHA256")); doFinal(shared) }
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(extract, "HmacSHA256"))
            doFinal("medclinic-backup-v1".toByteArray() + byteArrayOf(1))
        }
    }

    /** X25519(k, 9) is the public key of scalar k. */
    private fun publicOf(scalar: ByteArray): ByteArray {
        val private = KeyFactory.getInstance("X25519").generatePrivate(XECPrivateKeySpec(X25519, scalar))
        return agree(private, littleEndian(BigInteger.valueOf(9)))
    }

    private fun rawPublic(key: XECPublicKey): ByteArray = littleEndian(key.u)

    private fun littleEndian(u: BigInteger): ByteArray {
        val big = u.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(KEY_BYTES).also { out -> big.reversed().forEachIndexed { i, b -> out[i] = b } }
    }

    private fun uOf(raw: ByteArray): BigInteger = BigInteger(1, raw.reversedArray())

    /**
     * Calls [block] for each chunk of [size] bytes, reading one chunk ahead so the last one is known; an empty input
     * gives one empty last chunk. Two buffers are swapped instead of allocating per chunk.
     */
    private inline fun chunks(input: InputStream, size: Int, block: (counter: Long, last: Boolean, bytes: ByteArray, length: Int) -> Unit) {
        var current = ByteArray(size)
        var spare = ByteArray(size)
        var length = input.readNBytes(current, 0, size)
        var counter = 0L
        while (true) {
            val nextLength = if (length == size) input.readNBytes(spare, 0, size) else 0
            val last = nextLength == 0
            block(counter++, last, current, length)
            if (last) return
            current = spare.also { spare = current }
            length = nextLength
        }
    }
}

/**
 * The owner's recovery key as printed: `MCRK-` and 55 base32 letters in groups of five. The last two bytes are a
 * checksum, so a typing mistake is reported as such instead of as a wrong key.
 */
object RecoveryKey {
    private const val PREFIX = "MCRK"
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun format(scalar: ByteArray): String {
        val body = base32(scalar + checksum(scalar))
        return PREFIX + "-" + body.chunked(5).joinToString("-")
    }

    fun parse(text: String): ByteArray {
        val clean = text.uppercase().replace(Regex("[\\s-]"), "").removePrefix(PREFIX)
            .replace('0', 'O').replace('1', 'I').replace('8', 'B')
        val bytes = runCatching { unbase32(clean) }.getOrNull() ?: throw BadRecoveryKey()
        if (bytes.size != 34) throw BadRecoveryKey()
        val scalar = bytes.copyOf(32)
        if (!checksum(scalar).contentEquals(bytes.copyOfRange(32, 34))) throw BadRecoveryKey()
        return scalar
    }

    private fun checksum(scalar: ByteArray) = MessageDigest.getInstance("SHA-256").digest(scalar).copyOf(2)

    private fun base32(data: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    private fun unbase32(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in text) {
            val v = ALPHABET.indexOf(c)
            require(v >= 0)
            buffer = (buffer shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.write((buffer shr (bits - 8)) and 0xff)
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}
