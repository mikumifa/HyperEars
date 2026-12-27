package dev.hyperears.presentation

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import dev.hyperears.hook.ModuleLog
import dev.hyperears.integration.HeadsetArtwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

internal data class PopupArtwork(val headset: ArtworkSource, val chargingCase: ArtworkSource) {
    companion object {
        fun from(p: NativeHeadsetProjection): PopupArtwork {
            val defaults = HeadsetArtwork.defaultFor(p.form)
            // Both host controllers require a drawable even with the case slot hidden.
            val case = requireNotNull(HeadsetArtwork.EARBUDS.chargingCase)
            return PopupArtwork(
                ArtworkSource(p.artwork.headset, defaults.headset),
                ArtworkSource(p.artwork.chargingCase ?: case, case),
            )
        }
    }
}

/** The Xiaomi :ui receiver and its native windows share this process-local cache. */
internal object NativePopupArtwork {
    private val main = Handler(Looper.getMainLooper())
    private val jobs by lazy {
        ArtworkWork<Bitmap>(Dispatchers.IO.limitedParallelism(1).asExecutor()) { action -> main.post { action() } }
    }
    @Volatile private var loader: NativeArtworkLoader? = null

    fun images(context: Context): NativeArtworkLoader = loader ?: synchronized(this) {
        loader ?: NativeArtworkLoader(context).also { loader = it }
    }

    fun prepare(context: Context, p: NativeHeadsetProjection) {
        val app = context.applicationContext ?: return
        val sources = PopupArtwork.from(p)
        for (source in listOf(sources.headset, sources.chargingCase)) {
            if (loader?.cached(source.id) != null) continue
            jobs.submit(source, p.address) {
                runCatching { images(app).bitmap(source) }
                    .onFailure { ModuleLog.debug("NativePopup", "artwork preload unavailable") }.getOrNull()
            }
        }
    }

    fun disconnect(address: String) = jobs.disconnect(address)
    fun clear() = jobs.clear()
}
