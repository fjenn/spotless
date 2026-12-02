// The stores run on the main dispatcher (Swift: `@MainActor`). On the JVM a single-thread
// executor stands in for it, and each test body runs on that thread; waits are real time, as in
// the XCTests (the mock core's timers run on real time too).
package app.spotless.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import org.junit.Before
import java.util.concurrent.Executors

abstract class MainTest {
    companion object {
        val main = Executors.newSingleThreadExecutor { r -> Thread(r, "test-main").apply { isDaemon = true } }.asCoroutineDispatcher()
    }

    @Before fun installMain() {
        Dispatchers.setMain(main)
        CoreFaults.failing = emptySet()
    }

    fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking(main) { block() }

    suspend fun settle(a: CoreActions) { a.last?.await(); repeat(3) { yield() } }
    suspend fun settle(ms: Long = 150) { delay(ms) }
}
