package app.codexmobile

import app.codexmobile.data.ReconnectBackoff
import app.codexmobile.data.StreamController
import app.codexmobile.data.archivedPages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Test

class RepositoryLifecycleTest {
    @Test
    fun replacementAndDeletionWaitForFinalWrites() = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            val done = CompletableDeferred<Unit>()
            val controller = StreamController(scope) { done.completeExceptionally(it) }
            val events = mutableListOf<String>()
            suspend fun start(id: String) {
                val started = CompletableDeferred<Unit>()
                controller.start(id) {
                    events.add("start $id")
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            delay(20)
                            events.add("save $id")
                        }
                    }
                }
                started.await()
            }
            withTimeout(3000) {
                start("a")
                start("b")
                controller.enqueue {
                    if (isRunning("b")) stopAndJoin()
                    events.add("delete b")
                    done.complete(Unit)
                }
                done.await()
            }
            assertEquals(listOf("start a", "save a", "start b", "save b", "delete b"), events)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun retryDelayCapsAndResets() {
        val retry = ReconnectBackoff()
        val delays = List(6) { retry.delayMs.also { retry.advance() } }
        assertEquals(listOf(1500L, 3000L, 6000L, 12000L, 20000L, 20000L), delays)
        retry.reset()
        assertEquals(1500L, retry.delayMs)
    }

    @Test
    fun archivedSearchFollowsCursorsAndStopsOnRepeat() = runBlocking {
        var count = 0
        val pages = archivedPages("needle") { params ->
            assertEquals(JsonPrimitive("needle"), params["searchTerm"])
            assertEquals(JsonPrimitive(true), params["archived"])
            if (count++ > 0) assertEquals(JsonPrimitive("next"), params["cursor"])
            buildJsonObject {
                putJsonArray("data") { add(buildJsonObject { put("id", count) }) }
                put("nextCursor", "next")
            }
        }
        assertEquals(2, pages.size)
    }
}
