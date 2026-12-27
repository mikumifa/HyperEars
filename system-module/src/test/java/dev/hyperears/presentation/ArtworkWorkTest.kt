package dev.hyperears.presentation

import dev.hyperears.integration.HeadsetArtworkId
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtworkWorkTest {
    private val model = HeadsetArtworkId("headset_huawei_freeclip_2")
    private val generic = HeadsetArtworkId("headset_generic_earbuds")
    private val source = ArtworkSource(model, generic)
    private val worker = ArrayDeque<Runnable>()
    private val main = ArrayDeque<() -> Unit>()
    private val jobs = ArtworkWork<String>(Executor { worker.addLast(it) }) { main.addLast(it) }
    private val delivered = mutableListOf<String?>()

    private fun drain() {
        while (worker.isNotEmpty()) worker.removeFirst().run()
        while (main.isNotEmpty()) main.removeFirst().invoke()
    }

    @Test
    fun transientMissDoesNotCacheTheGenericIconUnderTheModelName() {
        val cache = mutableMapOf<HeadsetArtworkId, String>()
        var available = false
        fun find(id: HeadsetArtworkId): String? {
            if (id == model && !available) return null
            return cache.getOrPut(id) { id.value }
        }
        assertEquals(DecodedArtwork(generic, generic.value), source.resolve(::find))
        assertNull(cache[model])
        available = true
        assertEquals(DecodedArtwork(model, model.value), source.resolve(::find))
        assertEquals(2, cache.size)
    }

    @Test
    fun absentThumbnailWithoutFallbackIsDecodedJustOnce() {
        var attempts = 0
        assertNull(ArtworkSource(model, model).resolve<String> { attempts++; null })
        assertEquals(1, attempts)
    }

    @Test
    fun prefetchListAndDetailShareOneDecodeEvenBeforeMainThreadDelivery() {
        jobs.submit(source, "A") { "model" }
        jobs.submit(source, "A", Any(), delivered::add) { error("duplicate list") }
        assertEquals(1, worker.size)
        worker.removeFirst().run()
        jobs.submit(source, "A", Any(), delivered::add) { error("duplicate detail") }
        drain()
        assertEquals(listOf("model", "model"), delivered)
    }

    @Test
    fun disconnectDoesNotDropAnotherHeadsetWithIdenticalArtwork() {
        jobs.submit(source, "A", Any(), { delivered.add("a:$it") }) { "image" }
        jobs.submit(source, "B", Any(), { delivered.add("b:$it") }) { error("duplicate") }
        jobs.disconnect("A")
        drain()
        assertEquals(listOf("b:image"), delivered)
    }

    @Test
    fun reconnectCannotReceiveDelayedCompletionOrLoseItsNewRequest() {
        jobs.submit(source, "A", Any(), delivered::add) { "old" }
        worker.removeFirst().run()
        jobs.disconnect("A")
        jobs.submit(source, "A", Any(), delivered::add) { "new" }
        drain()
        assertEquals(listOf("new"), delivered)
    }

    @Test
    fun recycledRowOrDisconnectedPreloadSkipsQueuedDecode() {
        val ticket = Any()
        jobs.submit(source, "A", ticket, delivered::add) { error("stale row") }
        jobs.cancel(ticket)
        jobs.submit(source, "B") { error("stale prefetch") }
        jobs.disconnect("B")
        drain()
        assertEquals(0, delivered.size)
    }

    @Test
    fun pauseDropsACompletedResultAndQueuedWorkForOtherModels() {
        jobs.submit(source, "A", Any(), delivered::add) { "old" }
        worker.removeFirst().run()
        jobs.submit(ArtworkSource(generic, generic), "B") { error("paused") }
        jobs.clear()
        drain()
        assertEquals(0, delivered.size)
    }

    @Test
    fun failedDecodeReleasesSubscribersForRetry() {
        jobs.submit(source, "A", Any(), delivered::add) { null }
        drain()
        jobs.submit(source, "A", Any(), delivered::add) { "retry" }
        drain()
        assertEquals(listOf(null, "retry"), delivered)
    }
}
