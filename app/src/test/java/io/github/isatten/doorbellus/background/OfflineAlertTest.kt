package io.github.isatten.doorbellus.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app warns that it has lost the SIP server. */
class OfflineAlertTest {
    private val since = 1_000_000L

    @Test fun `not before the minutes chosen`() =
        assertFalse(offlineAlertDue(since, since + 14 * 60_000L, 15))

    @Test fun `once the minutes chosen have passed`() =
        assertTrue(offlineAlertDue(since, since + 15 * 60_000L, 15))

    @Test fun `long after, still due`() = assertTrue(
        offlineAlertDue(since, since + 3 * 3_600_000L, 15),
    )

    @Test fun `never when turned off`() = assertFalse(
        offlineAlertDue(since, since + 24 * 3_600_000L, 0),
    )

    @Test fun `just offline`() = assertFalse(offlineAlertDue(since, since, 5))
}
