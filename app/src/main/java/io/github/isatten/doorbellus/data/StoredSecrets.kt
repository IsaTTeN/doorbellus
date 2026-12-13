package io.github.isatten.doorbellus.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/*
 * The passwords, door codes and token are stored encrypted with a key that never leaves
 * Android's keystore: a copy of the app's files alone doesn't give them away. Encrypted at
 * the storage's edge: the rest of the app, and backups (which have their own password,
 * Backup.kt), see them in clear. Values stored in clear by older versions are read as they
 * are and encrypted on the next write, or at start (sealStored).
 */

/** Encrypts and decrypts one stored setting. */
interface SecretCipher {
    fun encrypt(clear: String): String

    /** The clear value, or null if it can't be decrypted (the key is gone). */
    fun decrypt(sealed: String): String?
}

/** No encryption: for tests that don't look at how values are stored. */
object NoSecretCipher : SecretCipher {
    override fun encrypt(clear: String) = clear
    override fun decrypt(sealed: String) = sealed
}

/** AES-256-GCM with [key]: `enc1:` + Base64 of the 12-byte IV and the ciphertext. */
class AesGcmSecretCipher(private val key: () -> SecretKey) : SecretCipher {
    override fun encrypt(clear: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return SEALED_PREFIX +
            Base64.getEncoder().encodeToString(
                cipher.iv + cipher.doFinal(clear.toByteArray(Charsets.UTF_8)),
            )
    }

    override fun decrypt(sealed: String): String? = runCatching {
        val bytes = Base64.getDecoder().decode(sealed.removePrefix(SEALED_PREFIX))
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        }
        String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
    }.onFailure { Log.e(TAG, "A stored secret could not be decrypted", it) }.getOrNull()

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/**
 * [cipher] with the values it has seen remembered both ways: the settings are read and
 * written on every edit (as the user types), and the keystore takes milliseconds per value.
 * An unchanged secret also keeps its stored value instead of a new one on every write.
 */
class CachingSecretCipher(private val cipher: SecretCipher) : SecretCipher {
    private val toSealed = HashMap<String, String>()
    private val toClear = HashMap<String, String>()

    @Synchronized
    override fun encrypt(clear: String): String =
        toSealed[clear] ?: cipher.encrypt(clear).also { remember(clear, it) }

    @Synchronized
    override fun decrypt(sealed: String): String? =
        toClear[sealed] ?: cipher.decrypt(sealed)?.also { remember(it, sealed) }

    private fun remember(clear: String, sealed: String) {
        if (toClear.size >= MAX_REMEMBERED) {
            toSealed.clear()
            toClear.clear()
        }
        toSealed[clear] = sealed
        toClear[sealed] = clear
    }

    private companion object {
        const val MAX_REMEMBERED = 64
    }
}

/** The app's key in Android's keystore, made the first time it is needed. */
fun keystoreSecretKey(): SecretKey {
    val keystore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keystore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()
}

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "doorbellus_settings"
internal const val SEALED_PREFIX = "enc1:"

/** Doorbell fields that are secrets, under `doorbell.<id>.`. */
private val SECRET_DOORBELL_FIELDS = setOf("password", "indoor_password", "dtmf_code")

/** True for the stored settings kept encrypted: passwords, door codes and the token. */
internal fun isSecretKey(name: String): Boolean =
    name == Keys.sipPassword.name || name == Keys.haToken.name ||
        (
            name.startsWith(Keys.DOORBELL_PREFIX) &&
                name.substringAfterLast('.') in SECRET_DOORBELL_FIELDS
            )

/** These settings with their secrets in clear. One that can't be decrypted reads as empty. */
internal fun Preferences.revealed(cipher: SecretCipher): Preferences {
    val sealed = secretEntries().filter { (_, value) -> value.startsWith(SEALED_PREFIX) }
    if (sealed.isEmpty()) return this
    return toMutablePreferences().apply {
        sealed.forEach { (key, value) -> this[key] = cipher.decrypt(value).orEmpty() }
    }
}

/**
 * Encrypts the secrets stored in clear (empty ones stay empty: nothing to hide). If the
 * keystore fails, a value stays in clear rather than the settings not being saved.
 */
internal fun MutablePreferences.seal(cipher: SecretCipher) {
    secretEntries()
        .filter { (_, value) -> value.isNotEmpty() && !value.startsWith(SEALED_PREFIX) }
        .forEach { (key, value) ->
            runCatching { cipher.encrypt(value) }
                .onSuccess { this[key] = it }
                .onFailure {
                    Log.e(TAG, "A secret could not be encrypted: stored in clear", it)
                }
        }
}

private fun Preferences.secretEntries(): List<Pair<Preferences.Key<String>, String>> =
    asMap().mapNotNull { (key, value) ->
        if (value is String && isSecretKey(key.name)) {
            Pair(stringPreferencesKey(key.name), value)
        } else {
            null
        }
    }
