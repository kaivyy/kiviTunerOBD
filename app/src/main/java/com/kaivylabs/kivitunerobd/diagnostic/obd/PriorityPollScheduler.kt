package com.kaivylabs.kivitunerobd.diagnostic.obd

enum class PollTier(val weight: Int, val maxAgeMs: Long) {
    HIGH(weight = 4, maxAgeMs = 2_500L),
    MEDIUM(weight = 2, maxAgeMs = 6_000L),
    LOW(weight = 1, maxAgeMs = 15_000L)
}

/**
 * Selects the next PID(s) to poll using weighted age scoring `(elapsed * tier.weight)`.
 * Never-polled PIDs always schedule ahead of previously polled PIDs.
 */
object PriorityPollScheduler {

    private val highPids = setOf(0x0C, 0x0D, 0x11, 0x0B, 0x10, 0x04)
    private val mediumPids = setOf(0x06, 0x07, 0x08, 0x09, 0x0E, 0x14, 0x15, 0x22, 0x23, 0x24, 0x25, 0x44)

    fun tierFor(pid: Int): PollTier = when (pid) {
        in highPids -> PollTier.HIGH
        in mediumPids -> PollTier.MEDIUM
        else -> PollTier.LOW
    }

    fun selectNextPids(
        candidates: Set<Int>,
        lastPolledMs: Map<Int, Long>,
        nowMs: Long,
        maxBatchSize: Int = 1
    ): List<Int> {
        if (candidates.isEmpty() || maxBatchSize <= 0) return emptyList()

        return candidates
            .sortedWith(
                compareByDescending<Int> { pid ->
                    val last = lastPolledMs[pid]
                    val tier = tierFor(pid)
                    if (last == null) {
                        (Long.MAX_VALUE / 8L) + tier.weight
                    } else {
                        (nowMs - last).coerceAtLeast(1L) * tier.weight.toLong()
                    }
                }.thenBy { it }
            )
            .take(maxBatchSize)
    }
}
