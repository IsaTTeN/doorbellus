package io.github.isatten.doorbellus.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class) // android.util.Log
class StoredSecretsTest {
    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun `a secret comes back from its encrypted form`() {
        val key = newKey()
        val cipher = AesGcmSecretCipher { key }
        val sealed = cipher.encrypt("p@ss:w/rd# ñ")
        assertTrue(sealed.startsWith(SEALED_PREFIX))
        assertFalse(sealed.contains("p@ss"))
        assertEquals("p@ss:w/rd# ñ", cipher.decrypt(sealed))
        assertNotEquals(sealed, cipher.encrypt("p@ss:w/rd# ñ")) // a new IV each time
    }

    @Test fun `without the key a secret reads as nothing`() {
        val sealed = AesGcmSecretCipher(::newKey).encrypt("secret")
        assertNull(AesGcmSecretCipher(::newKey).decrypt(sealed))
        assertNull(AesGcmSecretCipher(::newKey).decrypt(SEALED_PREFIX + "not base64!"))
    }

    @Test fun `the cache gives an unchanged secret the same stored value`() {
        val key = newKey()
        val cipher = CachingSecretCipher(AesGcmSecretCipher { key })
        val sealed = cipher.encrypt("secret")
        assertEquals(sealed, cipher.encrypt("secret"))
        assertEquals("secret", cipher.decrypt(sealed))
    }

    @Test fun `only passwords, door codes and the token are secrets`() {
        listOf(
            "sip_password",
            "ha_token",
            "doorbell.a1.password",
            "doorbell.a1.indoor_password",
            "doorbell.a1.dtmf_code",
        )
            .forEach { assertTrue(it, isSecretKey(it)) }
        listOf(
            "sip_user",
            "sip_server",
            "ha_server",
            "doorbell.a1.username",
            "doorbell.a1.indoor_user",
            "doorbell.a1.name",
            "password",
        )
            .forEach { assertFalse(it, isSecretKey(it)) }
    }
}
