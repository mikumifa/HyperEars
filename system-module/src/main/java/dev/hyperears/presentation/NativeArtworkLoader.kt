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

    // Cache hits never wait on a worker decoding a different model.
    fun cached(id: HeadsetArtworkId): Drawable? = cache[id.value]?.toDrawable(resources)?.apply {
        isFilterBitmap = true
    }

    fun load(id: HeadsetArtworkId, fallback: HeadsetArtworkId): Drawable {
        val bitmap = cache[id.value] ?: synchronized(this) {
            cache[id.value] ?: run {
                fun decode(name: HeadsetArtworkId): Bitmap? {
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
                requireNotNull(decode(id) ?: decode(fallback)).also { cache.put(id.value, it) }
            }
        }
        // A fresh drawable per native view prevents shared bounds/state between windows.
        return bitmap.toDrawable(resources).apply { isFilterBitmap = true }
    }
}
