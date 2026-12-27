package dev.hyperears.presentation

import dev.hyperears.integration.HeadsetArtworkId
import java.util.concurrent.Executor

internal data class DecodedArtwork<V : Any>(val id: HeadsetArtworkId, val value: V)

internal data class ArtworkSource(val id: HeadsetArtworkId, val fallback: HeadsetArtworkId) {
    // The cache key always describes what was decoded. A transient miss must be retried.
    fun <V : Any> resolve(find: (HeadsetArtworkId) -> V?): DecodedArtwork<V>? {
        find(id)?.let { return DecodedArtwork(id, it) }
        if (id == fallback) return null
        return find(fallback)?.let { DecodedArtwork(fallback, it) }
    }
}

/** Owned by the main thread. Only the cancellation flag and the decode run on the worker. */
internal class ArtworkWork<V : Any>(
    private val worker: Executor,
    private val post: (() -> Unit) -> Unit,
) {
    private class Batch<V> {
        @Volatile var cancelled = false
        val subscribers = mutableMapOf<Any, Subscriber<V>>()
    }

    private class Subscriber<V>(val address: String, val deliver: ((V?) -> Unit)?)
    private val jobs = mutableMapOf<ArtworkSource, Batch<V>>()

    // Each address can prefetch once. Bound views subscribe with their own identity tickets.
    fun submit(
        source: ArtworkSource,
        address: String,
        token: Any = address,
        deliver: ((V?) -> Unit)? = null,
        decode: () -> V?,
    ) {
        val existing = jobs[source]
        val batch = existing ?: Batch<V>()
        batch.subscribers[token] = Subscriber(address, deliver)
        if (existing != null) return
        jobs[source] = batch
        worker.execute {
            if (batch.cancelled) return@execute
            val result = decode()
            post {
                if (jobs[source] !== batch) return@post
                jobs.remove(source)
                batch.subscribers.values.forEach { it.deliver?.invoke(result) }
            }
        }
    }

    fun cancel(token: Any) = remove { key, _ -> key === token }
    fun disconnect(address: String) = remove { _, owner -> owner == address }
    fun clear() = remove { _, _ -> true }

    private inline fun remove(crossinline match: (Any, String) -> Boolean) {
        jobs.entries.removeAll { (_, batch) ->
            batch.subscribers.entries.removeAll { (token, subscriber) -> match(token, subscriber.address) }
            batch.subscribers.isEmpty().also { if (it) batch.cancelled = true }
        }
    }
}
