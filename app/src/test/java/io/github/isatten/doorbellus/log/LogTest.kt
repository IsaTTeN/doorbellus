package io.github.isatten.doorbellus.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogTest {
    @Test fun `every log line goes through the app's log, which the user can turn off`() {
        val sources = File("src/main/java")
        val log = sources.resolve("io/github/isatten/doorbellus/log/Log.kt")
        assertTrue("run from the app module", log.isFile)
        val direct = sources.walk()
            .filter { it.extension == "kt" && it != log }
            .filter { "android.util.Log" in it.readText() }
            .map { it.relativeTo(sources).path }
            .toList()
        assertEquals(emptyList<String>(), direct)
    }
}
