package com.yugahashimoto.andcode.runtime.local

import com.yugahashimoto.andcode.core.runtime.RuntimeWorkTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Wireless debugging is off most of the time, and every adb command costs a PRoot and a server (#800). */
class AdbReconnectWhileOffTest {
    private val commands = CopyOnWriteArrayList<String>()

    /** The port adb answers on, or null while wireless debugging is off. */
    @Volatile
    private var openPort: Int? = null

    private val manager =
        AdbConnectionManager(
            shellRunner =
                AdbShellRunner { command, _ ->
                    commands += command
                    when {
                        "localhost:$openPort" !in command -> LocalRuntimeCommandResult(1, "failed to connect")
                        "get-state" in command -> LocalRuntimeCommandResult(0, "device")
                        else -> LocalRuntimeCommandResult(0, "connected to localhost:$openPort")
                    }
                },
            connectionStore = InMemoryAdbConnectionStore().apply { saveConnectedPort(SAVED_PORT) },
            nsdManagerProvider = { null },
            localAddressProvider = { null },
            runtimeWork = RuntimeWorkTracker(),
        )

    private fun reconnecting(
        isListening: suspend (Int) -> Boolean,
        findPort: suspend (Int) -> Int? = { null },
        block: suspend () -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            manager.startAutoReconnect(scope, intervalMs = 5, isListening = isListening, findPort = findPort)
            withTimeout(5_000) { block() }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun awaitConnected(port: Int) {
        while (manager.state.value != AdbConnectionState.Connected(port)) delay(5)
    }

    @Test
    fun `no more commands run until something listens on the saved port`() {
        val probes = AtomicInteger()

        reconnecting(isListening = { probes.incrementAndGet() > 0 && openPort == SAVED_PORT }) {
            while (probes.get() < 10) delay(5)
            // Only those of the first check, whose failure makes the later ones look before they try.
            assertEquals(2, commands.size)

            openPort = SAVED_PORT
            awaitConnected(SAVED_PORT)
        }
    }

    @Test
    fun `a moved port is followed although nothing listens on the saved one`() {
        openPort = MOVED_PORT
        val searches = AtomicInteger()

        // Found by the second search only, so that a look at the saved port comes before it.
        reconnecting(isListening = { false }, findPort = { MOVED_PORT.takeIf { searches.incrementAndGet() > 1 } }) {
            awaitConnected(MOVED_PORT)
        }
    }

    private companion object {
        const val SAVED_PORT = 5555
        const val MOVED_PORT = 41000
    }
}
