package dev.hyperears.hook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetArtwork
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.presentation.ArtworkSource
import dev.hyperears.presentation.ArtworkWork
import dev.hyperears.presentation.DecodedArtwork
import dev.hyperears.presentation.NativeArtworkLoader
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** Main-thread tickets. A rebind to the same device still invalidates the previous delivery. */
internal class ArtworkRequests<T : Any>(private val onCancel: (Ticket) -> Unit = {}) {
    class Ticket(val address: String, val id: HeadsetArtworkId)
    private val pending = WeakHashMap<T, Ticket>()

    fun begin(target: T, address: String, id: HeadsetArtworkId): Ticket? {
        val current = pending[target]
        if (current?.address == address && current.id == id) return null
        current?.let(onCancel)
        return Ticket(address, id).also { pending[target] = it }
    }

    fun finish(target: T, ticket: Ticket): Boolean {
        if (pending[target] !== ticket) return false
        pending.remove(target)
        return true
    }

    fun cancel(target: T) { pending.remove(target)?.let(onCancel) }
    fun disconnect(address: String) { pending.values.removeAll { it.address == address } }
    fun clear() = pending.clear()
}

/** One bounded bitmap cache for the nearby list and detail overlays in this MiLink process. */
internal object MiLinkArtwork {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val jobs by lazy {
        ArtworkWork<DecodedArtwork<Bitmap>>(Dispatchers.IO.limitedParallelism(1).asExecutor()) { action -> main.post { action() } }
    }
    private val requests = ArtworkRequests<View> { jobs.cancel(it) }
    @Volatile private var loader: NativeArtworkLoader? = null

    // Only the serial worker constructs the loader and decodes images.
    private fun load(app: Context, source: ArtworkSource): DecodedArtwork<Bitmap>? {
        if (ModuleRuntimeGate.paused) return null
        return runCatching {
            val images = loader ?: NativeArtworkLoader(app, maxEdge = 1024).also { loader = it }
            images.resolve(source)
        }.onFailure { ModuleLog.debug("MiLinkUi", "optional headset artwork unavailable") }.getOrNull()
    }

    fun prepare(context: Context, state: EarbudState) {
        val id = state.modelArtwork() ?: return
        if (loader?.cached(id) != null) return
        val address = state.address?.uppercase() ?: return
        val fallback = HeadsetArtwork.defaultFor(state.adapter?.formFactor ?: return).headset
        val app = context.applicationContext ?: return
        val source = ArtworkSource(id, fallback)
        jobs.submit(source, address) { load(app, source) }
    }

    fun cancel(root: View) { requests.cancel(root) }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() }
    }

    fun disconnect(address: String) = onMain {
        val owner = address.uppercase()
        requests.disconnect(owner)
        jobs.disconnect(owner)
    }

    fun clear() = onMain {
        requests.clear()
        jobs.clear()
    }

    /** The installer receives the current root and must not capture a view or an Activity. */
    fun bind(
        root: View,
        address: String,
        id: HeadsetArtworkId,
        fallback: HeadsetArtworkId,
        install: (View, Drawable, HeadsetArtworkId) -> Unit,
    ) {
        if (ModuleRuntimeGate.paused) return
        val images = loader
        images?.cached(id)?.let {
            cancel(root)
            install(root, images.drawable(it), id)
            return
        }
        val app = root.context.applicationContext ?: return
        val ticket = requests.begin(root, address.uppercase(), id) ?: return
        val weak = WeakReference(root)
        val source = ArtworkSource(id, fallback)
        jobs.submit(source, ticket.address, ticket, deliver = ready@{ decoded ->
            val target = weak.get() ?: return@ready
            if (!requests.finish(target, ticket) || decoded == null || ModuleRuntimeGate.paused) return@ready
            val current = loader ?: return@ready
            runCatching { install(target, current.drawable(decoded.value), decoded.id) }
                .onFailure { ModuleLog.debug("MiLinkUi", "headset artwork binding unavailable") }
        }) { load(app, source) }
    }
}
