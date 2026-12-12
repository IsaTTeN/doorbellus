package io.github.isatten.doorbellus.history

import org.junit.Assert.assertEquals
import org.junit.Test

class MergedTimeTest {
    @Test fun `a late track's first sample starts at 0`() =
        assertEquals(0L, mergedTime(2_756_700, 0, first = true))

    @Test fun `the samples after it keep their shifted time`() =
        assertEquals(2_800_000L, mergedTime(43_300, 2_756_700, first = false))

    @Test fun `a track from 0 is unchanged`() {
        assertEquals(0L, mergedTime(0, 0, first = true))
        assertEquals(64_000L, mergedTime(64_000, 0, first = false))
    }

    @Test fun `a later sample never lands on the first one's time`() =
        assertEquals(1L, mergedTime(0, 0, first = false))
}
