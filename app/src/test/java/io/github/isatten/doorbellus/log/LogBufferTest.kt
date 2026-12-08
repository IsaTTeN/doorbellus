package io.github.isatten.doorbellus.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogBufferTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun lines(buffer: LogBuffer) = buffer.closedSegments().flatMap { it.readLines() }

    @Test fun `lines become an upload batch only when the segment closes`() {
        val b = LogBuffer(tmp.root)
        b.append("a")
        b.append("b")
        assertTrue(b.closedSegments().isEmpty())
        b.rotate()
        assertEquals(listOf("a", "b"), lines(b))
    }

    @Test fun `rotating an empty segment makes no batch`() {
        val b = LogBuffer(tmp.root)
        b.rotate()
        assertTrue(b.closedSegments().isEmpty())
    }

    @Test fun `a full segment starts a new one`() {
        val b = LogBuffer(tmp.root, segmentBytes = 10)
        b.append("12345") // 6 bytes with the newline
        b.append("67890") // would be 12: new segment
        assertEquals(1, b.closedSegments().size)
        assertEquals(listOf("12345"), lines(b))
    }

    @Test fun `deleting a sent batch keeps the rest in order`() {
        val b = LogBuffer(tmp.root)
        b.append("first")
        b.rotate()
        b.append("second")
        b.rotate()
        b.delete(b.closedSegments().first())
        assertEquals(listOf("second"), lines(b))
    }

    @Test fun `drops the oldest batches when full`() {
        val b = LogBuffer(tmp.root, segmentBytes = 6, maxBytes = 12)
        for (i in 1..5) b.append("line$i") // 6 bytes each: one per segment
        b.rotate()
        assertEquals(listOf("line4", "line5"), lines(b))
        assertEquals(18L, b.takeDropped())
        assertEquals(0L, b.takeDropped())
    }

    @Test fun `logs not sent survive a restart`() {
        LogBuffer(tmp.root).apply {
            append("before restart")
        }
        val again = LogBuffer(tmp.root)
        again.append("after restart")
        again.rotate()
        assertEquals(listOf("before restart", "after restart"), lines(again))
    }

    @Test fun `clear deletes everything`() {
        val b = LogBuffer(tmp.root)
        b.append("a")
        b.rotate()
        b.append("b")
        b.clear()
        b.rotate()
        assertTrue(b.closedSegments().isEmpty())
        assertEquals(0L, b.totalBytes())
    }
}
