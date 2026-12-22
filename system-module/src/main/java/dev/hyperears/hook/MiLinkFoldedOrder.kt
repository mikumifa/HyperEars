package dev.hyperears.hook

import android.database.Cursor
import dev.hyperears.integration.EarbudState

/**
 * SystemUI sorts by priority, then animates moves by device ID. When two nearby rows swap
 * priorities they cross in the middle of the same line. Keep the first observed order for
 * this pair, reusing just their two slots. The expanded MiLink list never sees this projection.
 */
internal class MiLinkFoldedOrder {
    internal data class Slot(val address: String, val priority: Int)

    private var pair = emptyList<String>()

    @Synchronized
    fun clear(address: String? = null) {
        if (address == null || address.rowKey() in pair) pair = emptyList()
    }

    @Synchronized
    fun priorities(slots: List<Slot>): Map<String, Int> {
        if (slots.size != 2 || slots[0].address == slots[1].address ||
            slots[0].priority == slots[1].priority || slots.any { it.priority < 0 }
        ) return emptyMap()
        val sorted = slots.sortedBy { it.priority }
        if (sorted.any { it.address !in pair }) pair = sorted.map { it.address }
        return pair.zip(sorted.map { it.priority }).toMap()
    }

    /** Only scan a complete, unpinned pair. Restore the provider cursor even on unknown schemas. */
    fun project(cursor: Cursor, states: List<EarbudState>): Map<Int, Int> {
        val addresses = states.filter { it.nearbyBattery() != null }
            .mapNotNull { it.address?.rowKey() }.toSet()
        if (addresses.size != 2) return emptyMap()
        val priority = cursor.getColumnIndex("priority")
        val category = cursor.getColumnIndex("category")
        val type = cursor.getColumnIndex("deviceType")
        val pin = cursor.getColumnIndex("pinTime")
        val id = cursor.getColumnIndex("id")
        val mac = cursor.getColumnIndex("mac")
        if (minOf(priority, category, type, pin, id) < 0) return emptyMap()
        val start = cursor.position
        val rows = mutableMapOf<Int, Slot>()
        try {
            cursor.moveToPosition(-1)
            while (cursor.moveToNext()) {
                if (cursor.getString(category) != "nearby") continue
                val key = rowAddress(if (mac < 0) null else cursor.getString(mac), cursor.getString(id)) ?: continue
                if (key !in addresses) continue
                val kind = cursor.getString(type)
                if (kind != "headset" && kind != "third_headset") return emptyMap()
                if (cursor.getLong(pin) > 0 || cursor.isNull(priority)) return emptyMap()
                rows[cursor.position] = Slot(key, cursor.getInt(priority))
            }
        } finally {
            cursor.moveToPosition(start)
        }
        val order = priorities(rows.values.toList())
        if (order.isEmpty()) return emptyMap()
        return rows.mapValues { (_, slot) -> order.getValue(slot.address) }
    }
}
