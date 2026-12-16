package com.kaivylabs.kivitunerobd.diagnostic.elm327

import com.kaivylabs.kivitunerobd.transport.ObdTransport
import com.kaivylabs.kivitunerobd.transport.TransportClosedException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class CommandTrace(
    val command: String,
    val rawResponse: String,
    val durationMs: Long,
    val timestampMs: Long,
    val succeeded: Boolean
)

/**
 * Serializes all AT and OBD-II commands over an [ObdTransport] using strict half-duplex locking.
 * Handles prompt framing, stale-byte draining, timeout resync, and nestable polling suspension.
 */
class Elm327Session(
    private val transport: ObdTransport,
    private val maxTraces: Int = 500,
    private val resyncTimeoutMs: Long = 3_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val commandMutex = Mutex()
    private val transactionMutex = Mutex()
    private val pollingLock = Any()
    private var suspendDepth = 0
    private val _isPollingSuspended = MutableStateFlow(false)
    val isPollingSuspended: StateFlow<Boolean> = _isPollingSuspended.asStateFlow()

    @Volatile
    internal var activeFastAtst: Pair<String, String>? = null

    private val traceLock = Any()
    private val traceBuffer = ArrayDeque<CommandTrace>(maxTraces.coerceAtLeast(1))

    fun recentTraces(): List<CommandTrace> = synchronized(traceLock) { traceBuffer.toList() }

    suspend fun <T> withPollingSuspended(block: suspend () -> T): T {
        val enteredTopLevel = synchronized(pollingLock) {
            val top = suspendDepth == 0
            suspendDepth++
            _isPollingSuspended.value = true
            top
        }
        return try {
            withCommandTransaction {
                if (!enteredTopLevel) {
                    return@withCommandTransaction block()
                }
                val suspendedAtst = activeFastAtst
                if (suspendedAtst != null && transport.isOpen) {
                    commandMutex.withLock {
                        exchangeCommand(suspendedAtst.second, 2_000L)
                    }
                }
                try {
                    block()
                } finally {
                    if (suspendedAtst != null && transport.isOpen && activeFastAtst == suspendedAtst) {
                        withContext(NonCancellable) {
                            val restored = commandMutex.withLock {
                                exchangeCommand(suspendedAtst.first, 2_000L)
                            }
                            val ok = restored is ObdOutcome.Success &&
                                ElmResponseNormalizer.normalizeLines(restored.value, suspendedAtst.first)
                                    .any { it.equals("OK", ignoreCase = true) }
                            if (!ok) {
                                activeFastAtst = null
                            }
                        }
                    }
                }
            }
        } finally {
            synchronized(pollingLock) {
                _isPollingSuspended.value = --suspendDepth > 0
            }
        }
    }

    internal suspend fun <T> withCommandTransaction(block: suspend () -> T): T {
        if (coroutineContext[SessionTransaction]?.session === this) return block()
        return transactionMutex.withLock {
            withContext(SessionTransaction(this)) { block() }
        }
    }

    suspend fun executeRaw(command: String, timeoutMs: Long = 4_000L): ObdOutcome<String> {
        val sanitized = command.trim()
        if (sanitized.isEmpty() || sanitized.length > 128 || sanitized.any { it !in ' '..'~' }) {
            return ObdOutcome.ParseFailure("Invalid command format", command)
        }
        return withCommandTransaction {
            commandMutex.withLock { exchangeCommand(sanitized, timeoutMs) }
        }
    }

    private suspend fun exchangeCommand(command: String, timeoutMs: Long): ObdOutcome<String> {
        if (!transport.isOpen) return ObdOutcome.TransportFailure("Transport is closed")
        val startedAt = clockMs()
        val collected = StringBuilder()
        if (!drainStaleIncomingBytes()) {
            closeUnusableTransport()
            return ObdOutcome.TransportFailure("Adapter continued sending data before a new command")
        }

        val outcome = try {
            transport.write("$command\r".toByteArray(Charsets.US_ASCII))
            val response = withTimeoutOrNull(timeoutMs) {
                readUntilPrompt(collected)
                collected.toString()
            }
            if (response != null) {
                ObdOutcome.Success(response)
            } else {
                val resynced = attemptResync()
                if (!resynced) closeUnusableTransport()
                ObdOutcome.Timeout(command, timeoutMs, resynced)
            }
        } catch (e: CancellationException) {
            closeUnusableTransport()
            throw e
        } catch (e: Exception) {
            closeUnusableTransport()
            ObdOutcome.TransportFailure(e.message ?: "Adapter exchange failed", e)
        }
        recordTrace(command, collected.take(MAX_TRACE_CHARS).toString(), clockMs() - startedAt, startedAt, outcome is ObdOutcome.Success)
        return outcome
    }

    private suspend fun readUntilPrompt(out: StringBuilder) {
        var bytesRead = 0
        while (true) {
            val chunkResult = transport.incomingBytes.receiveCatching()
            val chunk = chunkResult.getOrNull()
                ?: throw TransportClosedException(
                    "Incoming byte stream closed",
                    chunkResult.exceptionOrNull()
                )
            for (b in chunk) {
                if (++bytesRead > MAX_RESPONSE_BYTES) {
                    throw TransportClosedException("Adapter response exceeded $MAX_RESPONSE_BYTES bytes without a prompt")
                }
                val code = b.toInt() and 0xFF
                if (code == 0) continue
                val ch = code.toChar()
                out.append(ch)
                if (ch == '>') {
                    return
                }
            }
        }
    }

    private suspend fun attemptResync(): Boolean {
        return try {
            // Give slow 5-baud K-Line clones a brief grace window to emit their late prompt before interrupting.
            if (resyncTimeoutMs >= 400L) {
                val lateDiscard = StringBuilder()
                val latePrompt = withTimeoutOrNull(minOf(250L, resyncTimeoutMs / 4)) {
                    readUntilPrompt(lateDiscard)
                    true
                } ?: false
                if (latePrompt) {
                    return drainStaleIncomingBytes()
                }
            }
            transport.write(byteArrayOf('\r'.code.toByte()))
            val discard = StringBuilder()
            val finished = withTimeoutOrNull(resyncTimeoutMs) {
                readUntilPrompt(discard)
                true
            } ?: false
            finished && drainStaleIncomingBytes()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun drainStaleIncomingBytes(): Boolean {
        repeat(MAX_STALE_CHUNKS) {
            val result = transport.incomingBytes.tryReceive()
            if (!result.isSuccess) return !result.isClosed
        }
        return false
    }

    internal suspend fun closeUnusableTransport() = withContext(NonCancellable) {
        runCatching { transport.close() }
        Unit
    }

    private fun recordTrace(
        command: String,
        rawResponse: String,
        durationMs: Long,
        timestampMs: Long,
        succeeded: Boolean
    ) {
        if (maxTraces <= 0) return
        synchronized(traceLock) {
            if (traceBuffer.size >= maxTraces) {
                traceBuffer.removeFirst()
            }
            traceBuffer.addLast(
                CommandTrace(
                    command = command,
                    rawResponse = rawResponse,
                    durationMs = durationMs.coerceAtLeast(0L),
                    timestampMs = timestampMs,
                    succeeded = succeeded
                )
            )
        }
    }

    private class SessionTransaction(val session: Elm327Session) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<SessionTransaction>
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 65_536
        const val MAX_TRACE_CHARS = 2_048
        const val MAX_STALE_CHUNKS = 128
    }
}
