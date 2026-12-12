package io.github.isatten.doorbellus.data

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The backup file (#63): encrypted with the user's password, and nothing readable without it. */
@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private val content = BackupContent(
        settings = mapOf(
            "sip_password" to "s3cr3t!",
            "sip_enabled" to true,
            "history_days" to 30,
            "a_long" to 1_234_567_890_123L,
            "a_float" to 1.5f,
            "a_double" to 2.25,
            "a_set" to setOf("b", "a"),
            "doorbell.front.dtmf_code" to "1,2,3#",
        ),
        homePhotos = mapOf("front" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)),
    )

    // Few iterations: the tests check the format, not the cost of guessing.
    private fun encrypt(password: String = "correct horse") =
        encryptBackup(content, password.toCharArray(), iterations = 1_000)

    @Test fun `a backup opens with its password and gives everything back`() =
        assertEquals(content, decryptBackup(encrypt(), "correct horse".toCharArray()))

    @Test fun `nothing secret is readable in the file`() {
        val text = String(encrypt(), Charsets.UTF_8)
        listOf("s3cr3t!", "sip_password", "1,2,3#", "dtmf").forEach { assertFalse(it, it in text) }
    }

    @Test fun `two backups of the same settings differ`() =
        assertFalse(encrypt().contentEquals(encrypt())) // random salt and IV

    @Test fun `a wrong password is told apart`() {
        val e = assertThrows(BackupException::class.java) {
            decryptBackup(encrypt(), "wrong horse".toCharArray())
        }
        assertEquals(BackupException.Reason.WRONG_PASSWORD, e.reason)
    }

    @Test fun `a changed file does not open`() {
        val json = JSONObject(String(encrypt(), Charsets.UTF_8))
        val data = json.getString("data")
        val flipped = (if (data[10] == 'A') 'B' else 'A').toString()
        json.put("data", data.substring(0, 10) + flipped + data.substring(11))
        val e = assertThrows(BackupException::class.java) {
            decryptBackup(json.toString().toByteArray(), "correct horse".toCharArray())
        }
        assertEquals(BackupException.Reason.WRONG_PASSWORD, e.reason)
    }

    @Test fun `another file is not a backup`() {
        listOf("hello", "{}", """{"app":"Other"}""").forEach { text ->
            val e = assertThrows(BackupException::class.java) {
                decryptBackup(text.toByteArray(), "x".toCharArray())
            }
            assertEquals(BackupException.Reason.NOT_A_BACKUP, e.reason)
        }
    }

    @Test fun `a backup from a newer app asks for an update`() {
        val json = JSONObject(String(encrypt(), Charsets.UTF_8)).put("format", 2)
        val e = assertThrows(BackupException::class.java) {
            decryptBackup(json.toString().toByteArray(), "correct horse".toCharArray())
        }
        assertEquals(BackupException.Reason.TOO_NEW, e.reason)
    }

    @Test fun `the file name carries the date`() = assertEquals(
        "DoorBellus-backup-2026-12-10_20-30.doorbellus",
        backupFileName("2026-12-10_20-30"),
    )

    @Test fun `a file asking for endless key rounds is turned down at once`() {
        for (rounds in listOf(0, -1, BACKUP_ITERATIONS_MAX + 1, Int.MAX_VALUE)) {
            val json = JSONObject(String(encrypt(), Charsets.UTF_8)).put("iterations", rounds)
            val e = assertThrows(BackupException::class.java) {
                decryptBackup(json.toString().toByteArray(), "correct horse".toCharArray())
            }
            assertEquals(BackupException.Reason.NOT_A_BACKUP, e.reason)
        }
    }

    @Test fun `a backup file is read whole up to the limit, and not past it`() {
        val bytes = ByteArray(200_000) { it.toByte() }
        assertArrayEquals(bytes, readBackupFile(bytes.inputStream(), limit = 200_000))
        assertNull(readBackupFile(bytes.inputStream(), limit = 199_999))
    }
}
