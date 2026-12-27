package dev.hyperears.hook

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetArtwork
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.presentation.NativeArtworkLoader
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/** Main-thread tickets. A rebind to the same device still invalidates the previous delivery. */
internal class ArtworkRequests<T : Any> {
    class Ticket(val address: String, val id: HeadsetArtworkId)
    private val pending = WeakHashMap<T, Ticket>()

    fun begin(target: T, address: String, id: HeadsetArtworkId): Ticket? {
        val current = pending[target]
        if (current?.address == address && current.id == id) return null
        return Ticket(address, id).also { pending[target] = it }
    }

    fun finish(target: T, ticket: Ticket): Boolean {
        if (pending[target] !== ticket) return false
        pending.remove(target)
        return true
    }

    fun cancel(target: T) { pending.remove(target) }
    fun clear() = pending.clear()
}

/** One bounded bitmap cache for the nearby list and detail overlays in this MiLink process. */
internal object MiLinkArtwork {
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker by lazy { Dispatchers.IO.limitedParallelism(1).asExecutor() }
    private val requests = ArtworkRequests<View>()
    @Volatile private var loader: NativeArtworkLoader? = null

    // Only the serial worker constructs the loader and decodes images.
    private fun load(context: Context, id: HeadsetArtworkId, fallback: HeadsetArtworkId): Drawable? =
        runCatching {
            val images = loader ?: NativeArtworkLoader(context, maxEdge = 1024).also { loader = it }
            images.load(id, fallback)
        }.onFailure { ModuleLog.debug("MiLinkUi", "optional headset artwork unavailable") }.getOrNull()

    fun prepare(context: Context, state: EarbudState) {
        val id = state.modelArtwork() ?: return
        val fallback = HeadsetArtwork.defaultFor(state.adapter?.formFactor ?: return).headset
        val app = context.applicationContext ?: return
        worker.execute { if (!ModuleRuntimeGate.paused) load(app, id, fallback) }
    }

    fun cancel(root: View) { requests.cancel(root) }

    fun clear() {
        if (Looper.myLooper() == Looper.getMainLooper()) requests.clear() else main.post { requests.clear() }
    }

    /** The installer receives the current root and must not capture a view or an Activity. */
    fun bind(
        root: View,
        address: String,
        id: HeadsetArtworkId,
        fallback: HeadsetArtworkId,
        install: (View, Drawable) -> Unit,
    ) {
        if (ModuleRuntimeGate.paused) return
        loader?.cached(id)?.let {
            cancel(root)
            install(root, it)
            return
        }
        val app = root.context.applicationContext ?: return
        val ticket = requests.begin(root, address, id) ?: return
        val weak = WeakReference(root)
        worker.execute {
            val drawable = if (ModuleRuntimeGate.paused) null else load(app, id, fallback)
            main.post {
                val target = weak.get() ?: return@post
                if (!requests.finish(target, ticket) || drawable == null || ModuleRuntimeGate.paused) return@post
                runCatching { install(target, drawable) }
                    .onFailure { ModuleLog.debug("MiLinkUi", "headset artwork binding unavailable") }
            }
        }
    }
}
