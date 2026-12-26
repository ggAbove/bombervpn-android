package com.v2ray.ang.service

import com.v2ray.ang.contracts.ServiceSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class VpnSessionTest {
    @Test
    fun duplicateStartDoesNotReplaceInterfaceOrAcquireASecondTunnel() = runBlocking {
        val starts = AtomicInteger()
        val releases = AtomicInteger()
        val receiverRegistrations = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val session = ServiceSession(
            setup = {
                starts.incrementAndGet()
                started.complete(Unit)
                true
            },
            onFailure = { throw it },
            release = { releases.incrementAndGet() },
        )
        session.start { receiverRegistrations.incrementAndGet() }
        withTimeout(5000) { started.await() }
        session.start { receiverRegistrations.incrementAndGet() }
        val stopped = session.stop()
        assertSame(stopped, session.stop())
        withTimeout(5000) { stopped.join() }
        session.start { receiverRegistrations.incrementAndGet() }
        assertEquals(1, starts.get())
        assertEquals(1, receiverRegistrations.get())
        assertEquals(1, releases.get())
    }

    @Test
    fun stopJoinsSetupBeforeReleasingItsInterface() = runBlocking {
        val acquired = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val session = ServiceSession(
            setup = {
                try {
                    acquired.complete(Unit)
                    awaitCancellation()
                } finally {
                    events.add("setup finished")
                }
            },
            onFailure = { events.add("error") },
            release = { events.add("release") },
        )
        session.start()
        withTimeout(5000) { acquired.await() }
        session.start { events.add("second setup") }
        withTimeout(5000) { session.stop().join() }
        assertEquals(listOf("setup finished", "release"), events)
    }

    @Test
    fun failedNativeStartupReportsFailureAndReleasesAcquiredInterface() = runBlocking {
        for (error in listOf(IllegalStateException("HEV rejected tunnel start"), UnsatisfiedLinkError())) {
            val events = mutableListOf<String>()
            val released = CompletableDeferred<Unit>()
            val session = ServiceSession(
                setup = { events.add("interface"); throw error },
                onFailure = { events.add(it.javaClass.simpleName) },
                release = { events.add("release"); released.complete(Unit) },
            )
            session.start()
            withTimeout(5000) { released.await(); session.stop().join() }
            assertEquals(listOf("interface", error.javaClass.simpleName, "release"), events)
        }
    }

    @Test
    fun failedCoreAlreadyReportedByManagerStillReleasesOnce() = runBlocking {
        val released = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val session = ServiceSession(
            setup = { false },
            onFailure = { events.add("duplicate failure") },
            release = { events.add("release"); released.complete(Unit) },
        )
        session.start()
        withTimeout(5000) { released.await(); session.stop().join() }
        assertEquals(listOf("release"), events)
    }

    @Test
    fun failedReceiverRegistrationDoesNotStartSetup() = runBlocking {
        val events = mutableListOf<String>()
        val session = ServiceSession(
            setup = { events.add("setup"); true },
            onFailure = { events.add("error") },
            release = { events.add("release") },
        )
        session.start { error("registration failed") }
        withTimeout(5000) { session.stop().join() }
        assertEquals(listOf("error", "release"), events)
    }

    @Test
    fun ignoreSelfAndRemovedAppsWithoutCapturingAllTraffic() {
        val allowed = mutableListOf<String>()
        val selected = setOf("self", "removed", "one", "two")
        configureVpnApps("self", selected, false, { error("unexpected exclusion") }) { name ->
            name != "removed" && allowed.add(name)
        }
        assertEquals(listOf("one", "two"), allowed)
        assertTrue("self" in selected)
        assertThrows(IllegalStateException::class.java) {
            configureVpnApps("self", setOf("self", "removed"), false, { error("unexpected exclusion") }) {
                assertFalse(it == "self")
                false
            }
        }
    }

    @Test
    fun alwaysExcludeProxyUidOutsideAllowlistMode() {
        val excluded = mutableListOf<String>()
        configureVpnApps("self", emptySet(), false, { excluded.add(it) }) { error("unexpected allow") }
        assertEquals(listOf("self"), excluded)
        excluded.clear()
        configureVpnApps("self", setOf("app", "self"), true, { excluded.add(it) }) { error("unexpected allow") }
        assertEquals(listOf("self", "app"), excluded)
    }
}
