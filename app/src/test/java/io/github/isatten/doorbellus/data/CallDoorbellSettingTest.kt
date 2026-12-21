package io.github.isatten.doorbellus.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDoorbellSettingTest {
    @Test fun `calling the doorbell is on unless turned off`() {
        assertTrue(DoorbellConfig().callDoorbellEnabled)
        assertTrue(mutablePreferencesOf().toConfig().callDoorbellEnabled)
    }

    @Test fun `turned off, it is stored off`() {
        val prefs = mutablePreferencesOf().apply {
            write(DoorbellConfig(callDoorbellEnabled = false))
        }
        assertFalse(prefs.toConfig().callDoorbellEnabled)
    }
}
