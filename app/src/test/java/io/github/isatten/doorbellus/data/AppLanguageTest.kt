package io.github.isatten.doorbellus.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun `a phone in Spanish or English gets its language`() {
        assertEquals("es", phoneLanguage("es"))
        assertEquals("en", phoneLanguage("en"))
    }

    @Test fun `any other phone language gets English`() {
        assertEquals("en", phoneLanguage("fi"))
        assertEquals("en", phoneLanguage("ca")) // even if Spanish is next in the phone's list
        assertEquals("en", phoneLanguage(null))
    }

    @Test fun `only the app's languages can be stored`() {
        assertEquals("es", languageSetting("es"))
        assertEquals("en", languageSetting("en"))
        assertEquals(LANGUAGE_PHONE, languageSetting(""))
        assertEquals(LANGUAGE_PHONE, languageSetting("fi"))
        assertEquals(LANGUAGE_PHONE, languageSetting(null))
    }
}
