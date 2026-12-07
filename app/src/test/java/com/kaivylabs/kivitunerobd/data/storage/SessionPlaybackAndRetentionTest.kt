package com.kaivylabs.kivitunerobd.data.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPlaybackAndRetentionTest {

    @Test
    fun `playback builder orders timestamps buckets bursts and holds slow sensors cleanly`() {
        val samples = listOf(
            LiveDataSampleRow(timestampMs = 2_000L, pid = 0x0C, ecuAddress = "7E8", rawValue = 1800.0),
            LiveDataSampleRow(timestampMs = 1_000L, pid = 0x05, ecuAddress = "7E8", rawValue = 88.0),
            LiveDataSampleRow(timestampMs = 1_050L, pid = 0x0C, ecuAddress = "7E8", rawValue = 900.0),
            // After hold window (6.5s later > 5s), stale ECT drops out while fresh RPM stays
            LiveDataSampleRow(timestampMs = 7_500L, pid = 0x0C, ecuAddress = "7E8", rawValue = 2200.0)
        )

        val frames = SessionPlaybackBuilder.buildFrames(
            samples = samples,
            bucketWindowMs = 250L,
            holdWindowMs = 5_000L
        )

        assertEquals(3, frames.size)
        assertEquals(0L, frames[0].elapsedMs)
        assertEquals(88.0, frames[0].valuesByPid[0x05]!!, 0.01)
        assertEquals(900.0, frames[0].valuesByPid[0x0C]!!, 0.01)

        assertEquals(1_000L, frames[1].elapsedMs)
        assertEquals(88.0, frames[1].valuesByPid[0x05]!!, 0.01) // carried forward inside 5s window
        assertEquals(1800.0, frames[1].valuesByPid[0x0C]!!, 0.01)

        assertEquals(6_500L, frames[2].elapsedMs)
        assertFalse(0x05 in frames[2].valuesByPid) // expired after holdWindowMs
        assertEquals(2200.0, frames[2].valuesByPid[0x0C]!!, 0.01)
    }

    @Test
    fun `retention policy enum roundtrips keys and defines explicit limits`() {
        assertEquals(DataRetentionPolicy.UNLIMITED, DataRetentionPolicy.fromKey(null))
        assertEquals(DataRetentionPolicy.UNLIMITED, DataRetentionPolicy.fromKey("BAD_KEY"))
        assertEquals(DataRetentionPolicy.DAYS_30, DataRetentionPolicy.fromKey("DAYS_30"))
        assertEquals(DataRetentionPolicy.MAX_50_SESSIONS, DataRetentionPolicy.fromKey("MAX_50_SESSIONS"))

        assertNull(DataRetentionPolicy.UNLIMITED.maxAgeMs)
        assertNull(DataRetentionPolicy.UNLIMITED.maxSessions)
        assertTrue(DataRetentionPolicy.DAYS_90.maxAgeMs!! > DataRetentionPolicy.DAYS_30.maxAgeMs!!)
        assertEquals(50, DataRetentionPolicy.MAX_50_SESSIONS.maxSessions)
    }
}
