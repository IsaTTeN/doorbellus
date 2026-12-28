package io.github.isatten.doorbellus.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogServerCheckTest {
    @Test
    fun aTwoHundredAnswerMeansTheLineIsOnTheServer() {
        assertEquals(LogServerCheck.Connected, checkOutcome(200))
        assertEquals(LogServerCheck.Connected, checkOutcome(204))
    }

    @Test
    fun anyOtherAnswerIsAnErrorWithItsCode() {
        assertEquals(LogServerCheck.HttpError(404), checkOutcome(404))
        assertEquals(LogServerCheck.HttpError(400), checkOutcome(400))
        assertEquals(LogServerCheck.HttpError(502), checkOutcome(502))
        assertEquals(LogServerCheck.HttpError(301), checkOutcome(301))
    }

    @Test
    fun theTestLineIsInEnglishWithTheUsualFields() {
        val line = testLine(LogContext("app.id", "OPPO X", "1.0"), 0, 1, 2)
        assertTrue(line, line.contains("\"_msg\":\"DoorBellus: connection test\""))
        assertTrue(line, line.contains("\"level\":\"info\""))
        assertTrue(line, line.contains("\"device\":\"OPPO X\""))
        assertTrue(line, line.contains("\"version\":\"1.0\""))
    }
}
