package io.github.wookieboycot.characterchat

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Locks a backup with a password: AES-256-GCM, with a key that takes long to guess (PBKDF2, 600,000 rounds). */
object Locker {
    private val mark = "CHATBACKUP1".toByteArray()
    private const val ROUNDS = 600_000

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ROUNDS, 256)
        try { return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES") } finally { spec.clearPassword() }
    }

    fun lock(data: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }; val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, nonce)); updateAAD(mark) }
        val body = c.doFinal(data)
        return ByteBuffer.allocate(mark.size + 28 + body.size).put(mark).put(salt).put(nonce).put(body).array()
    }

    fun open(file: ByteArray, password: CharArray): ByteArray {
        require(file.size > mark.size + 44 && file.copyOf(mark.size).contentEquals(mark)) { "That isn't a Character Chat backup" }
        val salt = file.copyOfRange(mark.size, mark.size + 16); val nonce = file.copyOfRange(mark.size + 16, mark.size + 28)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, nonce)); updateAAD(mark) }
        return try { c.doFinal(file, mark.size + 28, file.size - mark.size - 28) } catch (e: AEADBadTagException) { throw IllegalArgumentException("The password is wrong, or the file is damaged") }
    }
}
