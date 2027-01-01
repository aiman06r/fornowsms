package com.dhananjaytech.messages.backup.crypto

import com.dhananjaytech.messages.backup.BackupException
import com.dhananjaytech.messages.backup.BackupProblem
import kotlinx.serialization.Serializable
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal const val KEY_BYTES = 32
internal const val NONCE_BYTES = 12
internal const val TAG_BYTES = 16

internal val secureRandom = SecureRandom()
internal fun randomBytes(count: Int) = ByteArray(count).also(secureRandom::nextBytes)
internal fun ByteArray.base64(): String = Base64.getEncoder().encodeToString(this)
internal fun String.fromBase64(): ByteArray = Base64.getDecoder().decode(this)

internal fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, extra: ByteArray): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        updateAAD(extra)
    }

/** How a password becomes a key. The numbers travel in each file, so they can be raised later. */
@Serializable
internal data class PasswordRecipe(val iterations: Int = ITERATIONS, val salt: String = randomBytes(16).base64()) {
    fun key(password: String): ByteArray {
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw BackupException(BackupProblem.BAD_FILE, "Password cost out of range")
        // The same word can be typed as different code points, above all in Indian scripts.
        val spec = PBEKeySpec(Normalizer.normalize(password, Normalizer.Form.NFC).toCharArray(), salt.fromBase64(), iterations, KEY_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        /** OWASP, December 2026: 600,000 rounds for PBKDF2-HMAC-SHA256. */
        const val ITERATIONS = 600_000
        private const val MIN_ITERATIONS = 100_000
        private const val MAX_ITERATIONS = 5_000_000
    }
}

/** 160 random bits as 32 letters and digits in groups of four. No I, L, O or U, so it is easy to copy by hand. */
@JvmInline
value class RecoveryKey internal constructor(val text: String) {
    internal fun key(): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(clean(text).toByteArray(), "HmacSHA256"))
        doFinal("sms-backup recovery key v1".toByteArray())
    }

    companion object {
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val LENGTH = 32

        internal fun create(): RecoveryKey =
            RecoveryKey((1..LENGTH).map { ALPHABET[secureRandom.nextInt(ALPHABET.length)] }.joinToString("").chunked(4).joinToString("-"))

        /** Null when the text cannot be a recovery key. */
        fun parse(typed: String): RecoveryKey? = RecoveryKey(typed).takeIf { clean(typed).run { length == LENGTH && all { it in ALPHABET } } }

        private fun clean(text: String) = text.uppercase().filter { it.isLetterOrDigit() }.replace('O', '0').replace('I', '1').replace('L', '1')
    }
}

/**
 * What the phone keeps so that a scheduled backup can lock a file without asking: keys made from the password and
 * from the recovery key, never the password itself. [com.dhananjaytech.messages.backup.crypto.KeySealer] locks it.
 */
@Serializable
internal data class BackupLock(val recipe: PasswordRecipe, val passwordKey: String, val recoveryKey: String?) {
    companion object {
        fun create(password: String, recovery: RecoveryKey?): BackupLock {
            val recipe = PasswordRecipe()
            return BackupLock(recipe, recipe.key(password).base64(), recovery?.key()?.base64())
        }
    }
}

/** What the user, or a stopped restore, has to open a file. */
sealed interface Unlock {
    data class Password(val text: String) : Unlock { override fun toString() = "Password" }
    data class Recovery(val key: RecoveryKey) : Unlock { override fun toString() = "Recovery" }
    /** The key of one single file, kept while its restore is not finished. */
    class FileKey(internal val key: ByteArray) : Unlock
}

/** The file's own random key, locked with another key. */
@Serializable
internal data class WrappedKey(val nonce: String, val key: String) {
    fun open(with: ByteArray, purpose: String): ByteArray = try {
        gcm(Cipher.DECRYPT_MODE, with, nonce.fromBase64(), purpose.toByteArray()).doFinal(key.fromBase64())
    } catch (e: GeneralSecurityException) {
        throw BackupException(BackupProblem.WRONG_PASSWORD, cause = e)
    }

    companion object {
        fun wrap(fileKey: ByteArray, with: ByteArray, purpose: String): WrappedKey {
            val nonce = randomBytes(NONCE_BYTES)
            return WrappedKey(nonce.base64(), gcm(Cipher.ENCRYPT_MODE, with, nonce, purpose.toByteArray()).doFinal(fileKey).base64())
        }
    }
}
