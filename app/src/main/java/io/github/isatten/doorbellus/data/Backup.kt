package io.github.isatten.doorbellus.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/*
 * Backup of every setting (#63), to move to another phone or survive a reinstall. The
 * settings hold passwords, so the file is encrypted with a password the user chooses:
 * AES-256-GCM, the key derived from the password with PBKDF2-HMAC-SHA256 and a random salt.
 * Without the password nothing in the file can be read, and GCM tells a wrong password or a
 * damaged file apart from a good one.
 *
 * The file is JSON: the format, how the key was derived, and the encrypted [BackupContent].
 * Its field names are a contract with backups already made.
 */

/** What a backup holds: the stored settings as they are, and each doorbell's own home photo. */
data class BackupContent(
    /** Every stored setting by its key name: String, Boolean, Int, Long, Float, Double or Set<String>. */
    val settings: Map<String, Any>,
    /** JPEG bytes by doorbell id (HomePicture.PHOTO). */
    val homePhotos: Map<String, ByteArray> = emptyMap(),
) {
    // ByteArray compares by reference; compare by content (tests compare restored backups).
    override fun equals(other: Any?): Boolean =
        other is BackupContent && settings == other.settings &&
            homePhotos.keys == other.homePhotos.keys &&
            homePhotos.all { (k, v) -> v.contentEquals(other.homePhotos[k]) }

    override fun hashCode(): Int = settings.hashCode() * 31 + homePhotos.keys.hashCode()
}

/** Why a backup cannot be restored. */
class BackupException(val reason: Reason, cause: Throwable? = null) :
    Exception(reason.name, cause) {
    enum class Reason {
        /** Not a DoorBellus backup, or damaged beyond reading. */
        NOT_A_BACKUP,

        /** Made by a newer app: update this one first. */
        TOO_NEW,

        /** The password doesn't open it (or the encrypted part was changed). */
        WRONG_PASSWORD,
    }
}

/** The shortest password accepted for a backup. */
const val BACKUP_PASSWORD_MIN = 8

/** Encrypts [content] with [password]; the bytes of the backup file. */
fun encryptBackup(
    content: BackupContent,
    password: CharArray,
    iterations: Int = BACKUP_ITERATIONS,
): ByteArray {
    val random = SecureRandom()
    val salt = ByteArray(16).also(random::nextBytes)
    val iv = ByteArray(12).also(random::nextBytes)
    val cipher = Cipher.getInstance(CIPHER).apply {
        init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
        updateAAD(AAD)
    }
    val data = cipher.doFinal(encodeContent(content).toByteArray(Charsets.UTF_8))
    return JSONObject()
        .put("app", APP)
        .put("format", FORMAT)
        .put("kdf", KDF)
        .put("iterations", iterations)
        .put("salt", b64(salt))
        .put("iv", b64(iv))
        .put("data", b64(data))
        .toString(2)
        .toByteArray(Charsets.UTF_8)
}

/** Opens a backup file made by [encryptBackup]; throws [BackupException] if it can't. */
fun decryptBackup(file: ByteArray, password: CharArray): BackupContent {
    val outer = try {
        JSONObject(String(file, Charsets.UTF_8)).takeIf { it.optString("app") == APP }
    } catch (e: Exception) {
        null
    } ?: throw BackupException(BackupException.Reason.NOT_A_BACKUP)
    if (outer.optInt("format") > FORMAT) throw BackupException(BackupException.Reason.TOO_NEW)
    val plain = try {
        if (outer.getString("kdf") != KDF) throw BackupException(BackupException.Reason.TOO_NEW)
        val iterations = outer.getInt("iterations")
        // A changed file could ask for so many rounds that the phone works on it for hours.
        if (iterations !in 1..BACKUP_ITERATIONS_MAX) {
            throw BackupException(BackupException.Reason.NOT_A_BACKUP)
        }
        val salt = unb64(outer.getString("salt"))
        val iv = unb64(outer.getString("iv"))
        val data = unb64(outer.getString("data"))
        Cipher.getInstance(CIPHER).run {
            init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
            updateAAD(AAD)
            doFinal(data)
        }
    } catch (e: BackupException) {
        throw e
    } catch (e: GeneralSecurityException) {
        // GCM: wrong key or changed data.
        throw BackupException(BackupException.Reason.WRONG_PASSWORD, e)
    } catch (e: Exception) {
        throw BackupException(BackupException.Reason.NOT_A_BACKUP, e)
    }
    return try {
        decodeContent(String(plain, Charsets.UTF_8))
    } catch (e: Exception) {
        throw BackupException(BackupException.Reason.NOT_A_BACKUP, e)
    }
}

/** The backup's name in Downloads: `DoorBellus-backup-2026-12-10_20-30.doorbellus`. */
fun backupFileName(stamp: String) = "DoorBellus-backup-$stamp.$BACKUP_EXTENSION"

const val BACKUP_EXTENSION = "doorbellus"

private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
    val spec = PBEKeySpec(password, salt, iterations, 256)
    try {
        return SecretKeySpec(SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded, "AES")
    } finally {
        spec.clearPassword()
    }
}

/** Each setting with its type, so it is stored back as the same kind of preference. */
internal fun encodeContent(content: BackupContent): String {
    val settings = JSONObject()
    content.settings.toSortedMap().forEach { (name, value) ->
        val (type, json) = when (value) {
            is String -> "string" to value
            is Boolean -> "boolean" to value
            is Int -> "int" to value
            is Long -> "long" to value
            is Float -> "float" to value.toDouble()
            is Double -> "double" to value
            is Set<*> -> "string_set" to JSONArray(value.map { it.toString() }.sorted())
            else -> return@forEach // a kind the app doesn't store
        }
        settings.put(name, JSONObject().put("type", type).put("value", json))
    }
    val photos = JSONObject()
    content.homePhotos.forEach { (id, jpeg) -> photos.put(id, b64(jpeg)) }
    return JSONObject().put("settings", settings).put("home_photos", photos).toString()
}

internal fun decodeContent(text: String): BackupContent {
    val root = JSONObject(text)
    val settings = root.getJSONObject("settings")
    val map = settings.keys().asSequence().associateWith { name ->
        val entry = settings.getJSONObject(name)
        when (val type = entry.getString("type")) {
            "string" -> entry.getString("value")
            "boolean" -> entry.getBoolean("value")
            "int" -> entry.getInt("value")
            "long" -> entry.getLong("value")
            "float" -> entry.getDouble("value").toFloat()
            "double" -> entry.getDouble("value")
            "string_set" -> entry.getJSONArray("value").let { a ->
                (0 until a.length()).map(a::getString).toSet()
            }
            else -> error("Unknown setting type $type")
        }
    }
    val photos = root.optJSONObject("home_photos")
    val homePhotos = photos?.keys()?.asSequence()?.associateWith {
        unb64(photos.getString(it))
    }.orEmpty()
    return BackupContent(map, homePhotos)
}

private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)

private const val APP = "DoorBellus"
private const val FORMAT = 1
private const val KDF = "PBKDF2WithHmacSHA256"
private const val CIPHER = "AES/GCM/NoPadding"
private val AAD = "DoorBellus backup 1".toByteArray(Charsets.UTF_8)

/** Slow on purpose: about a second on a phone, to make guessing the password costly. */
const val BACKUP_ITERATIONS = 310_000

/** The most rounds a backup may ask for: room for stronger ones, never minutes of work. */
internal const val BACKUP_ITERATIONS_MAX = 5_000_000

/** The largest backup file read: the settings and a few home photos take far less. */
const val BACKUP_MAX_BYTES = 32L * 1024 * 1024
