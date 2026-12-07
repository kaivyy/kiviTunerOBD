package com.kaivylabs.kivitunerobd.diagnostic.obd

import org.junit.Assert.assertEquals
import org.junit.Test

class PriorityPollSchedulerTest {

    @Test
    fun selects_never_polled_pids_first_then_orders_by_weighted_age() {
        val candidates = setOf(0x0C, 0x05, 0x06) // HIGH(4), LOW(1), MEDIUM(2)
        val neverPolled = PriorityPollScheduler.selectNextPids(
            candidates = candidates,
            lastPolledMs = mapOf(0x0C to 1_000L),
            nowMs = 2_000L,
            maxBatchSize = 2
        )
        // Never-polled 0x06 (MEDIUM) beats never-polled 0x05 (LOW)
        assertEquals(listOf(0x06, 0x05), neverPolled)

        // All polled 1000ms ago -> HIGH (4*1000=4000) > MEDIUM (2*1000=2000) > LOW (1*1000=1000)
        val weighted = PriorityPollScheduler.selectNextPids(
            candidates = candidates,
            lastPolledMs = mapOf(0x0C to 1_000L, 0x06 to 1_000L, 0x05 to 1_000L),
            nowMs = 2_000L,
            maxBatchSize = 3
        )
        assertEquals(listOf(0x0C, 0x06, 0x05), weighted)
    }
}
