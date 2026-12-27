package dev.hyperears.hook

import android.graphics.drawable.Drawable
import android.os.Looper
import android.view.View
import android.widget.ImageView
import dev.hyperears.integration.ControlRequest
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetArtwork
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.integration.MiLinkCardPresentationId
import dev.hyperears.integration.StandardControlRequest
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.Locale

/**
 * Routes a native MiLink card to the presentation adapter selected by its concrete device adapter.
 *
 * This coordinator contains no model-specific view logic and performs no layout polling.
 */
internal class MiLinkHeadsetDetailExtension(
    hostClassLoader: ClassLoader,
    stateProvider: (String) -> EarbudState,
    controlSender: (String, ControlRequest) -> Unit,
) {
    private class Target(
        root: View,
        var address: String,
        var publishedPresentationId: MiLinkCardPresentationId?,
    ) {
        val root = WeakReference(root)
        var boundPresentationId: MiLinkCardPresentationId? = null
        var binding: MiLinkCardBinding? = null
        var artwork: ArtworkBinding? = null
    }

    private class ArtworkBinding(
        val requested: HeadsetArtworkId,
        val displayed: HeadsetArtworkId,
        view: ImageView,
        private val installed: Drawable,
    ) : View.OnLayoutChangeListener {
        val image = WeakReference(view)
        private val alpha = view.imageAlpha

        init {
            // MiLink resets the stock drawable during volume and battery refreshes. Keep that
            // drawable intact underneath the overlay so unbinding restores the latest host icon.
            view.overlay.add(installed)
            view.imageAlpha = 0
            view.addOnLayoutChangeListener(this)
            resize(view)
        }

        private fun resize(view: View) {
            val edge = minOf(view.width, view.height)
            val x = (view.width - edge) / 2
            val y = (view.height - edge) / 2
            installed.setBounds(x, y, x + edge, y + edge)
        }

        override fun onLayoutChange(
            v: View, l: Int, t: Int, r: Int, b: Int, oldL: Int, oldT: Int, oldR: Int, oldB: Int,
        ) = resize(v)

        fun restore() {
            val view = image.get() ?: return
            view.removeOnLayoutChangeListener(this)
            view.overlay.remove(installed)
            view.imageAlpha = alpha
        }
    }

    private val stateObservers = linkedMapOf<Any, Pair<String, (EarbudState) -> Unit>>()
    private val environment = MiLinkCardEnvironment(
        hostClassLoader = hostClassLoader,
        stateProvider = stateProvider,
        controlSender = controlSender,
        observeState = { address, observer ->
            val key = Any()
            stateObservers[key] = address.uppercase(Locale.ROOT) to observer
            val unsubscribe: () -> Unit = { stateObservers.remove(key) }
            unsubscribe
        },
    )
    private val targetLock = Any()
    private val targets = WeakHashMap<View, Target>()

    fun bind(
        root: View,
        address: String,
        publishedPresentationId: MiLinkCardPresentationId?,
    ) {
        val normalizedAddress = address.uppercase(Locale.ROOT)
        val target = synchronized(targetLock) {
            targets[root]?.also { existing ->
                if (existing.address != normalizedAddress) {
                    release(existing)
                    existing.address = normalizedAddress
                }
                if (existing.publishedPresentationId != publishedPresentationId) {
                    release(existing)
                    existing.publishedPresentationId = publishedPresentationId
                }
            } ?: Target(
                root = root,
                address = normalizedAddress,
                publishedPresentationId = publishedPresentationId,
            ).also { created ->
                targets[root] = created
                installAttachLifecycle(root, created)
            }
        }
        dispatchRender(target)
        requestRefresh(target)
        root.post {
            if (root.isAttachedToWindow) render(target)
        }
    }

    fun panelHeight(root: View): Int? = synchronized(targetLock) { targets[root]?.binding?.panelHeight }

    fun clear(root: View) {
        val target = synchronized(targetLock) { targets[root] } ?: return
        target.address = ""
        target.publishedPresentationId = null
        release(target)
    }

    private fun installAttachLifecycle(root: View, target: Target) {
        root.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    dispatchRender(target)
                    requestRefresh(target)
                }

                override fun onViewDetachedFromWindow(view: View) {
                    release(target)
                }
            },
        )
    }

    fun onStateChanged(state: EarbudState) {
        val address = state.address?.uppercase(Locale.ROOT) ?: return
        // State receivers and popup lifecycle run on the main thread. Snapshot before delivery:
        // a disconnected state can dismiss a popup and remove its subscription reentrantly.
        stateObservers.values.toList().filter { it.first == address }.forEach { (_, observer) ->
            runCatching { observer(state) }.onFailure {
                ModuleLog.warn("MiLinkUi", "details state observer failed rev=${state.revision}", it)
            }
        }
        val matchingTargets = synchronized(targetLock) {
            targets.values.filter { it.address == address }
        }
        matchingTargets.forEach { target ->
            dispatchRender(target)
            val root = target.root.get() ?: return@forEach
            root.post {
                if (root.isAttachedToWindow) render(target)
            }
        }
    }

    /** Releases any optional card binding when MiLink reclaims the device natively. */
    fun unbind(address: String) {
        val normalizedAddress = address.uppercase(Locale.ROOT)
        val matchingTargets = synchronized(targetLock) {
            targets.values.filter { it.address == normalizedAddress }
        }
        matchingTargets.forEach { target ->
            val root = target.root.get() ?: return@forEach
            root.post {
                target.publishedPresentationId = null
                release(target)
            }
        }
    }

    private fun dispatchRender(target: Target) {
        val root = target.root.get() ?: return
        if (!root.isAttachedToWindow) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            render(target)
        } else {
            root.post { render(target) }
        }
    }

    /** Requests fresh device state once when the common native card becomes visible. */
    private fun requestRefresh(target: Target) {
        if (target.address.isEmpty()) return
        val root = target.root.get() ?: return
        if (!root.isAttachedToWindow) return
        val state = environment.stateProvider(target.address)
        if (!state.sessionActive) return
        environment.controlSender(target.address, StandardControlRequest.Refresh)
    }

    private fun render(target: Target) {
        if (target.address.isEmpty()) return
        val root = target.root.get() ?: return
        if (!root.isAttachedToWindow) return
        val retainedState = environment.stateProvider(target.address)
        val localState = retainedState.takeIf(EarbudState::sessionActive)
        val presentationId = if (localState != null) {
            // An active Adapter's null presentation is deliberate (for example, after a failed
            // family probe falls back to standard integration). Cached service metadata must not
            // resurrect the previous model-specific binding.
            localState.adapter?.presentationId
        } else {
            target.publishedPresentationId
        }
        if (target.boundPresentationId != presentationId) {
            release(target)
        }
        renderArtwork(root, target, localState)
        val cardAdapter = presentationId
            ?.let(MiLinkCardAdapterRegistry::resolve)
        if (cardAdapter == null) return
        if (target.binding == null) {
            target.binding = cardAdapter.bind(root, target.address, environment)
            target.boundPresentationId = presentationId.takeIf { target.binding != null }
        }
        target.binding?.render(localState ?: EarbudState())
    }

    private fun renderArtwork(root: View, target: Target, state: EarbudState?) {
        val id = state?.modelArtwork()
        val current = target.artwork
        if (current != null) {
            if (current.requested == id && current.image.get() === root.findMiLinkView("device_item")) {
                // Keep the temporary overlay visible while a later state update retries the model.
                if (current.displayed == id) return
            } else {
                current.restore()
                target.artwork = null
            }
        }
        if (id == null) {
            MiLinkArtwork.cancel(root)
            return
        }
        runCatching {
            val address = target.address
            val owner = WeakReference(target)
            val fallback = HeadsetArtwork.defaultFor(requireNotNull(state.adapter).formFactor).headset
            MiLinkArtwork.bind(root, address, id, fallback) { view, drawable, displayed ->
                val active = owner.get() ?: return@bind
                if (!view.isAttachedToWindow || active.address != address ||
                    environment.stateProvider(address).modelArtwork() != id
                ) return@bind
                val image = view.findMiLinkView("device_item") as? ImageView ?: return@bind
                val previous = active.artwork
                if (previous?.displayed == displayed && previous.image.get() === image) return@bind
                previous?.restore()
                active.artwork = ArtworkBinding(id, displayed, image, drawable)
            }
        }.onFailure { ModuleLog.debug("MiLinkUi", "optional headset artwork unavailable") }
    }

    private fun release(target: Target) {
        target.root.get()?.let(MiLinkArtwork::cancel)
        target.artwork?.restore()
        target.artwork = null
        target.binding?.unbind()
        target.binding = null
        target.boundPresentationId = null
    }
}
