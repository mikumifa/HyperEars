package dev.hyperears.hook

import dev.hyperears.integration.EarbudState
import java.util.concurrent.ConcurrentHashMap

/**
 * SystemUI passes the display type back to MiLink on tap. Remember only addresses for which
 * this process actually supplied a replacement type, never the row position or a device name.
 */
internal class MiLinkFoldedCard {
    private val projected = ConcurrentHashMap.newKeySet<String>()

    fun onTypeRead(address: String, replaced: Boolean) {
        val key = nearbyAddress(null, address) ?: return
        if (replaced) projected.add(key) else projected.remove(key)
    }

    fun forget(address: String) {
        projected.remove(nearbyAddress(null, address) ?: return)
    }

    fun clear() = projected.clear()

    fun shouldRestore(
        category: String?,
        type: String?,
        id: String?,
        mac: String?,
        states: List<EarbudState>,
        nativeHeadset: (String) -> Boolean,
    ): Boolean {
        if (category != "nearby" || type != "headset" || id == null) return false
        val address = nearbyAddress(mac, id) ?: return false
        if (nearbyAddress(null, id) != address || address !in projected) return false
        // A stale SystemUI item may refer to a device that has since become the main headset.
        return states.batteryForRow(category, "third_headset", mac, id) != null && !nativeHeadset(id)
    }
}
