package eu.vendeli.rethis.core

import eu.vendeli.rethis.ReThisTestCtx
import eu.vendeli.rethis.command.list.blPop
import io.kotest.matchers.comparables.shouldBeLessThan
import kotlinx.coroutines.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Ktor's JVM selector loop blocks its thread in `Selector.select(500)` while a socket waits for data. When the
 * selector ran on the general dispatcher (`Dispatchers.Default`), a few clients each waiting on a read occupied
 * every `Default` worker, so unrelated coroutines (lock watchdogs, command continuations) stalled for up to 500 ms.
 */
class SelectorDispatcherTest : ReThisTestCtx() {
    @Test
    suspend fun `clients waiting on reads do not starve the default dispatcher`() = coroutineScope {
        val busyClients = List(Runtime.getRuntime().availableProcessors() + EXTRA_CLIENTS) { createClient() }
        // One blocking read per client keeps a read interest pending on each client's selector.
        val blockedReads = busyClients.mapIndexed { i, c ->
            launch(Dispatchers.IO) { c.blPop("selector-dispatcher:empty:$i", timeout = BLOCK_SECONDS) }
        }
        try {
            delay(SETTLE)
            val worst = (1..PROBES).maxOf { defaultDispatchLatency() }
            worst shouldBeLessThan MAX_DISPATCH_LATENCY
        } finally {
            blockedReads.forEach { it.cancel() }
        }
    }

    private suspend fun defaultDispatchLatency(): Duration {
        val start = TimeSource.Monotonic.markNow()
        withContext(Dispatchers.Default) { }
        delay(PROBE_INTERVAL)
        return start.elapsedNow() - PROBE_INTERVAL
    }

    private companion object {
        const val EXTRA_CLIENTS = 2
        const val BLOCK_SECONDS = 10.0
        const val PROBES = 20
        val SETTLE = 300.milliseconds
        val PROBE_INTERVAL = 20.milliseconds
        val MAX_DISPATCH_LATENCY = 150.milliseconds
    }
}
