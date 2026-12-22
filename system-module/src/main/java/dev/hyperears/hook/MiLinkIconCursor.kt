package dev.hyperears.hook

import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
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

internal fun String.rowKey() = compactAddress().uppercase()

/** Neither battery nor order may rely on a display name or conflicting addresses. */
internal fun rowAddress(mac: String?, id: String?): String? =
    listOfNotNull(mac, id).filter(addressPattern::matches).map { it.rowKey() }.distinct().singleOrNull()

internal fun List<EarbudState>.batteryForRow(
    category: String?, type: String?, mac: String?, id: String?,
): NearbyBattery? {
    if (category != "nearby" || type != "third_headset") return null
    val address = rowAddress(mac, id) ?: return null
    return singleOrNull { it.address?.compactAddress().equals(address, ignoreCase = true) }?.nearbyBattery()
}

/** Read-only. The underlying rows, click targets and cursor lifetime are unchanged. */
internal class MiLinkIconCursor private constructor(
    cursor: Cursor,
    private val icon: Int,
    private val states: List<EarbudState>,
    private val icons: Map<HeadsetArtworkId, String>,
    private val slots: Map<Int, Int>,
) : CursorWrapper(cursor) {
    private val priority = cursor.getColumnIndex("priority")
    private fun rank(index: Int): Int? = if (index == priority && slots.isNotEmpty()) slots[position] else null

    // Direct reads use getInt. Android's cross-process CursorWindow copies integers via getLong.
    override fun getInt(columnIndex: Int): Int = rank(columnIndex) ?: super.getInt(columnIndex)
    override fun getLong(columnIndex: Int): Long = rank(columnIndex)?.toLong() ?: super.getLong(columnIndex)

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
        rank(columnIndex)?.let { return it.toString() }
        if (columnIndex == icon) {
            val replacement = runCatching {
                states.artworkForRow(field(mac), field(id), field(title))?.let(icons::get)
            }.getOrNull()
            if (replacement != null) return replacement
        }
        return runCatching { projected(columnIndex) }.getOrNull() ?: super.getString(columnIndex)
    }

    companion object {
        fun wrap(cursor: Cursor, context: Context, states: List<EarbudState>, order: MiLinkFoldedOrder): Cursor {
            val names = states.mapNotNull(EarbudState::modelArtwork).distinct()
            if (names.isEmpty()) return cursor
            val icon = cursor.getColumnIndex("icon")
            if (icon < 0) return cursor
            val loader = NativeArtworkLoader(context)
            val icons = names.mapNotNull { name ->
                val resource = loader.resourceId(name)
                if (resource == 0) return@mapNotNull null
                name to """{"t":1,"d":{"pkg":"${ModuleContract.MODULE_PACKAGE}","id":$resource}}"""
            }.toMap()
            if (icons.isEmpty()) return cursor
            val slots = runCatching { order.project(cursor, states) }.getOrDefault(emptyMap())
            return MiLinkIconCursor(cursor, icon, states, icons, slots)
        }
    }
}
