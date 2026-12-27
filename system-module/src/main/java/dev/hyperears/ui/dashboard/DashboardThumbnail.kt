package dev.hyperears.ui.dashboard

import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.presentation.ArtworkSource
import dev.hyperears.presentation.NativeArtworkLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Only final thumbnails are retained (12 × 144 × 144 ARGB pixels). No Activity or full-size renders.
private val thumbnails = LruCache<HeadsetArtworkId, ImageBitmap>(12)
private val thumbnailWorker = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun dashboardThumbnail(app: Context, id: HeadsetArtworkId): ImageBitmap? =
    produceState<ImageBitmap?>(thumbnails[id], app, id) {
        if (value != null) return@produceState
        value = withContext(thumbnailWorker) {
            thumbnails[id] ?: runCatching {
                val loader = NativeArtworkLoader(app, maxEdge = 288)
                loader.bitmap(ArtworkSource(id, id))?.let { bitmap ->
                    loader.drawable(bitmap).toBitmap(144, 144).asImageBitmap().also { thumbnails.put(id, it) }
                }
            }.getOrNull()
        }
    }.value
