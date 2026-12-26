package com.v2ray.ang.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class NetworkMonitorTest {
    @Test
    fun lateEventsForOldNetworkDoNotDetachTheNewOne() = runBlocking {
        val networks = mutableListOf<String?>()
        val finished = CompletableDeferred<Unit>()
        val reloads = AtomicInteger()
        val tracker = UpstreamTracker<String>(
            onChanged = { networks.add(it) },
            debounce = {},
            onHandover = { reloads.incrementAndGet(); finished.complete(Unit) },
        )
        try {
            tracker.available("cell")
            tracker.available("wifi")
            tracker.changed("cell")
            tracker.lost("cell")
            tracker.available("wifi")
            tracker.changed("wifi")
            withTimeout(5000) { finished.await() }
            assertEquals(listOf("cell", "wifi", "wifi"), networks)
            assertEquals(1, reloads.get())
        } finally {
            tracker.close()
        }
    }

    @Test
    fun unregisterCancelsPendingReloadAndIgnoresQueuedAndroidCallbacks() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val events = mutableListOf<String?>()
        val tracker = UpstreamTracker<String>(
            onChanged = { events.add(it) },
            debounce = {
                try {
                    entered.complete(Unit)
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            },
            onHandover = { events.add("reload") },
        )
        tracker.available("cell")
        tracker.available("wifi")
        withTimeout(5000) { entered.await() }
        tracker.close()
        tracker.close()
        tracker.changed("wifi")
        tracker.lost("wifi")
        tracker.available("other")
        withTimeout(5000) { cancelled.await() }
        assertEquals(listOf("cell", "wifi"), events)
    }

    @Test
    fun lossCancelsPendingReloadAndReconnectReloadsExactlyOnce() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val reloaded = CompletableDeferred<Unit>()
        val networks = mutableListOf<String?>()
        val reloads = AtomicInteger()
        val tracker = UpstreamTracker<String>(
            onChanged = { networks.add(it) },
            debounce = {
                if (entered.complete(Unit)) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
            },
            onHandover = { reloads.incrementAndGet(); reloaded.complete(Unit) },
        )
        try {
            tracker.available("cell")
            tracker.available("wifi")
            withTimeout(5000) { entered.await() }
            tracker.lost("wifi")
            withTimeout(5000) { cancelled.await() }
            tracker.available("cell")
            withTimeout(5000) { reloaded.await() }
            assertEquals(listOf("cell", "wifi", null, "cell"), networks)
            assertEquals(1, reloads.get())
        } finally {
            tracker.close()
        }
    }
}
