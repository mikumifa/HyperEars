package dev.hyperears.hook

import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.view.isVisible
import dev.hyperears.integration.BatteryReading
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.MiLinkStateCodec
import java.util.WeakHashMap

/** Use the same ear (including its charging flag) as MiLink's TWS status row. */
internal data class NearbyBattery(val reading: BatteryReading, val levels: List<Int>)

internal fun EarbudState.nearbyBattery(): NearbyBattery? {
    val model = adapter ?: return null
    if (!connected || !handshakeAccepted || !HuaweiMiLinkPresentationIds.hasConfirmedCard(model)) return null
    if (model.formFactor.singleUnit) {
        val whole = battery.overall.takeIf(BatteryReading::available) ?: return null
        return NearbyBattery(whole, MiLinkStateCodec.batteryLevels(this, model.formFactor))
    }
    val ear = listOf(battery.left, battery.right).filter { it.available }.minByOrNull { requireNotNull(it.percent) }
        ?: return null
    return NearbyBattery(ear, MiLinkStateCodec.batteryLevels(this, model.formFactor))
}

/**
 * The nearby adapter hides headsetStatusInclude for a secondary Bluetooth service.
 * Borrow only that hidden status line. Leave native rows, routing and listeners untouched.
 * Main-thread bindings store only primitive visibility values, never a strong reference to the row.
 */
internal class MiLinkNearbyBattery {
    private class Binding(val address: String, val original: MutableMap<String, Int> = mutableMapOf())
    private val rows = WeakHashMap<View, Binding>()

    fun unbind(row: View) {
        rows.remove(row)?.let { restore(row, it) }
    }

    fun clear() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { clear() }
            return
        }
        rows.forEach { (row, binding) -> restore(row, binding) }
        rows.clear()
    }

    fun bind(row: View, address: String, state: EarbudState) {
        val status = row.findMiLinkView("headsetStatusInclude") ?: return
        if (status.isVisible) return
        val binding = Binding(address)
        rows[row] = binding
        render(row, binding, state)
    }

    fun refresh(address: String, state: EarbudState) {
        rows.forEach { (row, binding) ->
            if (address.equals(binding.address, ignoreCase = true) &&
                "nearby_$address".equals(row.tag as? String, ignoreCase = true)
            ) render(row, binding, state)
        }
    }

    private fun restore(row: View, binding: Binding) {
        binding.original.forEach { (name, visibility) -> row.findMiLinkView(name)?.visibility = visibility }
        binding.original.clear()
    }

    private fun render(row: View, binding: Binding, state: EarbudState) {
        val reading = state.takeIf { binding.address.equals(it.address, ignoreCase = true) }
            ?.nearbyBattery()?.reading ?: return restore(row, binding)
        val percent = reading.percent ?: return restore(row, binding)
        val meter = row.findMiLinkView("mlBatteryView") ?: return
        runCatching {
            callMethod(meter, "setBattery", percent, reading.charging)
            fun show(name: String, visibility: Int) {
                val view = row.findMiLinkView(name) ?: return
                binding.original.putIfAbsent(name, view.visibility)
                view.visibility = visibility
            }
            // A recycled hidden include can still contain the previous device's mode labels.
            for (name in listOf("tvAncMode", "tvSpatialAudio", "tvSeparator1", "tvSeparator2")) {
                show(name, View.GONE)
            }
            show("mlBatteryView", View.VISIBLE)
            show("headsetStatusInclude", View.VISIBLE)
        }.onFailure { restore(row, binding) }
    }
}
