package dev.hyperears.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import dev.hyperears.bridge.ModuleContract
import dev.hyperears.integration.HeadsetArtworkId

/** Only bundled, namespaced resources can cross into the native host. No paths or network URLs. */
internal class NativeArtworkLoader(context: Context, private val maxEdge: Int = 640) {
    init {
        require(maxEdge in 1..1024)
    }

    private val resources = context.packageManager.getResourcesForApplication(ModuleContract.MODULE_PACKAGE)
    // MiLink can display two 1008 px product renders at once. Keep one decoded ARGB bitmap per model.
    private val cache = object : LruCache<String, Bitmap>(maxOf(4 * 1024 * 1024, 2 * maxEdge * maxEdge * 4)) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    @Suppress("DiscouragedApi")
    @android.annotation.SuppressLint("DiscouragedApi")
    private fun drawableId(name: String): Int =
        resources.getIdentifier(name, "drawable", ModuleContract.MODULE_PACKAGE)

    fun resourceId(id: HeadsetArtworkId): Int =
        drawableId("${id.value}_framed").takeIf { it != 0 } ?: drawableId(id.value)

    fun cached(id: HeadsetArtworkId): Bitmap? = cache[id.value]

    // Each host owns its cache. Callers share pixels but never mutable drawable bounds or state.
    fun drawable(bitmap: Bitmap): Drawable = bitmap.toDrawable(resources).apply { isFilterBitmap = true }

    fun bitmap(source: ArtworkSource): Bitmap? = resolve(source)?.value

    fun resolve(source: ArtworkSource): DecodedArtwork<Bitmap>? = source.resolve { id ->
        cached(id) ?: synchronized(this) {
            cached(id) ?: try {
                decode(id)?.also { cache.put(id.value, it) }
            } catch (_: android.content.res.Resources.NotFoundException) {
                null
            }
        }
    }

    private fun decode(name: HeadsetArtworkId): Bitmap? {
        val framed = drawableId("${name.value}_framed")
        if (framed != 0) {
            runCatching { resources.getDrawable(framed, null).toBitmap(512, 512) }
                .getOrNull()?.let { return it }
        }
        val resource = drawableId(name.value)
        if (resource == 0) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, resource, bounds)
        if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2
        return BitmapFactory.decodeResource(resources, resource, BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
        })
    }
}
