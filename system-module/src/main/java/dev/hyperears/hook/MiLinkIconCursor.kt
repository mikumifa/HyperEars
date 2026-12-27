package dev.hyperears.hook

import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
import android.util.LruCache
import dev.hyperears.bridge.ModuleContract
import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HeadsetArtwork
import dev.hyperears.integration.HeadsetArtworkId
import dev.hyperears.presentation.NativeArtworkLoader

internal fun EarbudState.modelArtwork(): HeadsetArtworkId? {
    val model = adapter ?: return null
    if (!sessionActive || model.resolution != AdapterResolution.EXACT_MATCH) return null
    return model.artwork.device ?: model.artwork.headset.takeUnless {
        it == HeadsetArtwork.defaultFor(model.formFactor).headset
    }
}

private val addressPattern = Regex("(?i)(?:[0-9a-f]{2}[:-]?){5}[0-9a-f]{2}")
private fun String.compactAddress() = replace(":", "").replace("-", "")

/** Never use a matching title to override a different device's explicit address. */
internal fun List<EarbudState>.artworkForRow(mac: String?, id: String?, title: String?): HeadsetArtworkId? {
    val address = mac?.takeIf(addressPattern::matches) ?: id?.takeIf(addressPattern::matches)
    val state = when {
        address != null -> singleOrNull {
            it.address?.compactAddress().equals(address.compactAddress(), ignoreCase = true)
        }
        !title.isNullOrBlank() -> singleOrNull { it.deviceName.equals(title, ignoreCase = true) }
        else -> null
    }
    return state?.modelArtwork()
}

internal fun nearbyAddress(mac: String?, id: String?): String? =
    listOfNotNull(mac, id).filter(addressPattern::matches)
        .map { it.compactAddress().uppercase() }.distinct().singleOrNull()

/** Unlike artwork, battery readings require a unique address. Do not fall back to the title. */
internal fun List<EarbudState>.batteryForRow(
    category: String?, type: String?, mac: String?, id: String?,
): NearbyBattery? {
    if (category != "nearby" || type != "third_headset") return null
    val address = nearbyAddress(mac, id) ?: return null
    return singleOrNull { it.address?.compactAddress().equals(address, ignoreCase = true) }?.nearbyBattery()
}

/** A read-only projection. The provider retains its original data, ordering and cursor lifetime. */
internal class MiLinkIconCursor private constructor(
    cursor: Cursor,
    private val icon: Int,
    private val foldedCard: MiLinkFoldedCard,
    private val states: List<EarbudState>,
    private val icons: Map<HeadsetArtworkId, String>,
) : CursorWrapper(cursor) {
    private val mac = cursor.getColumnIndex("mac")
    private val id = cursor.getColumnIndex("id")
    private val title = cursor.getColumnIndex("title")
    private val category = cursor.getColumnIndex("category")
    private val type = cursor.getColumnIndex("deviceType")
    private val battery = cursor.getColumnIndex("battery")

    // SystemUI only draws battery for "headset". Project the type and six levels together
    // on this read-only cursor, never in MiLink's service registry or its database.
    private fun projected(index: Int): String? {
        if (type < 0 || battery < 0 || (index != type && index != battery)) return null
        val value = states.batteryForRow(field(category), field(type), field(mac), field(id)) ?: return null
        return if (index == type) "headset" else value.levels.joinToString(",", "[", "]")
    }

    override fun isNull(columnIndex: Int): Boolean =
        super.isNull(columnIndex) && runCatching { projected(columnIndex) }.getOrNull() == null

    override fun getType(columnIndex: Int): Int =
        if (runCatching { projected(columnIndex) }.getOrNull() != null) Cursor.FIELD_TYPE_STRING
        else super.getType(columnIndex)

    private fun field(index: Int): String? = if (index >= 0) super.getString(index) else null

    override fun getString(columnIndex: Int): String? {
        if (columnIndex == icon) {
            val replacement = runCatching {
                states.artworkForRow(field(mac), field(id), field(title))?.let(icons::get)
            }.getOrNull()
            if (replacement != null) return replacement
        }
        val replacement = runCatching { projected(columnIndex) }.getOrNull()
        if (type >= 0 && columnIndex == type) {
            runCatching {
                if (field(category) == "nearby") {
                    nearbyAddress(field(mac), field(id))?.let { foldedCard.onTypeRead(it, replacement != null) }
                }
            }
        }
        return replacement ?: super.getString(columnIndex)
    }

    companion object {
        // Only positive bundled resource IDs are stable for the lifetime of the injected process.
        private val resourceIds = LruCache<HeadsetArtworkId, Int>(64)

        fun wrap(
            cursor: Cursor, context: Context, states: List<EarbudState>, foldedCard: MiLinkFoldedCard,
        ): Cursor {
            val names = states.mapNotNull(EarbudState::modelArtwork).distinct()
            if (names.isEmpty()) return cursor
            val icon = cursor.getColumnIndex("icon")
            if (icon < 0) return cursor
            val loader by lazy(LazyThreadSafetyMode.NONE) { NativeArtworkLoader(context) }
            val icons = names.mapNotNull { name ->
                val resource = resourceIds[name] ?: loader.resourceId(name).also {
                    if (it == 0) return@mapNotNull null
                    resourceIds.put(name, it)
                }
                name to """{"t":1,"d":{"pkg":"${ModuleContract.MODULE_PACKAGE}","id":$resource}}"""
            }.toMap()
            return if (icons.isEmpty()) cursor else MiLinkIconCursor(cursor, icon, foldedCard, states, icons)
        }
    }
}
