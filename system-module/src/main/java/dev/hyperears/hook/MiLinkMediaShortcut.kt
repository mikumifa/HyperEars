package dev.hyperears.hook

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.AdapterSnapshot
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.SonyAdapterRegistry
import java.lang.ref.WeakReference
import java.util.WeakHashMap

internal enum class MediaTapResult { DETAILS, REQUESTED, FAILED }
internal enum class MediaTarget { AVAILABLE, CURRENT, UNAVAILABLE }

internal fun AdapterSnapshot.supportsMediaShortcut(): Boolean =
    SonyAdapterRegistry.supportsMediaShortcut(this) || HuaweiMiLinkPresentationIds.supportsMediaShortcut(this)

internal fun mediaTarget(address: String, state: EarbudState, active: () -> List<String>): MediaTarget {
    if (!state.sessionActive || !address.equals(state.address, ignoreCase = true) ||
        state.adapter?.supportsMediaShortcut() != true
    ) return MediaTarget.UNAVAILABLE
    val outputs = active()
    return when {
        outputs.size > 1 -> MediaTarget.UNAVAILABLE
        outputs.any { it.equals(address, ignoreCase = true) } -> MediaTarget.CURRENT
        else -> MediaTarget.AVAILABLE
    }
}

/** Resolve by the bound address again at click time. A title is never a routing credential. */
internal fun requestMediaOutput(
    address: String,
    state: EarbudState,
    active: () -> List<String>,
    select: (String) -> Boolean,
): MediaTapResult {
    return runCatching {
        when {
            mediaTarget(address, state, active) != MediaTarget.AVAILABLE -> MediaTapResult.DETAILS
            select(address) -> MediaTapResult.REQUESTED
            else -> MediaTapResult.FAILED
        }
    }.getOrDefault(MediaTapResult.FAILED)
}

/** System API available to the privileged MiLink host. Never use the all-profile overload. */
@SuppressLint("MissingPermission")
internal class MediaOutputApi {
    private val type = BluetoothAdapter::class.java
    private val mediaOnly = type.getField("ACTIVE_DEVICE_AUDIO").getInt(null)
    private val getActive = type.getMethod("getActiveDevices", Integer.TYPE)
    private val setActive = type.getMethod("setActiveDevice", BluetoothDevice::class.java, Integer.TYPE)

    fun active(adapter: BluetoothAdapter): List<String> =
        (getActive.invoke(adapter, BluetoothProfile.A2DP) as List<*>)
            .filterNotNull().map { (it as BluetoothDevice).address }

    fun select(adapter: BluetoothAdapter, address: String): Boolean =
        setActive.invoke(adapter, adapter.getRemoteDevice(address), mediaOnly) == true
}

/** Only ivItem handles the shortcut. Leave the card, its route indicator and other devices alone. */
internal class MiLinkMediaShortcut(private val stateForAddress: (String) -> EarbudState) {
    private val api by lazy { runCatching { MediaOutputApi() }.getOrNull() }
    private class Binding(icon: ImageView) {
        val image = WeakReference(icon)
        val description = icon.contentDescription
        val focusable = icon.focusable
    }
    private val bindings = WeakHashMap<View, Binding>()

    fun unbind(row: View) {
        val binding = bindings.remove(row) ?: return
        val icon = binding.image.get() ?: return
        icon.setOnClickListener(null)
        icon.setOnLongClickListener(null)
        icon.isClickable = false
        icon.isLongClickable = false
        icon.contentDescription = binding.description
        icon.focusable = binding.focusable
    }

    fun bind(row: View, icon: ImageView, state: EarbudState) {
        val address = state.address ?: return
        val model = state.adapter ?: return
        if (!state.sessionActive || !model.supportsMediaShortcut()) return
        if (icon.isClickable || icon.isLongClickable || icon.hasOnClickListeners()) return
        val platform = api ?: return
        val adapter = row.context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val binding = Binding(icon)
        bindings[row] = binding
        icon.contentDescription = "媒体输出 · ${state.deviceName ?: model.displayName}"
        icon.isFocusable = true
        if (row.isLongClickable) icon.setOnLongClickListener { row.performLongClick() }
        icon.setOnClickListener {
            if (bindings[row] !== binding || !row.isAttachedToWindow ||
                !"nearby_$address".equals(row.tag as? String, ignoreCase = true)
            ) return@setOnClickListener
            val result = if (ModuleRuntimeGate.paused) MediaTapResult.DETAILS else requestMediaOutput(
                address, stateForAddress(address),
                active = { platform.active(adapter) },
                select = { platform.select(adapter, it) },
            )
            when (result) {
                MediaTapResult.DETAILS -> row.performClick()
                MediaTapResult.REQUESTED -> Toast.makeText(row.context, "正在切换媒体输出", Toast.LENGTH_SHORT).show()
                MediaTapResult.FAILED -> Toast.makeText(row.context, "无法切换，请检查媒体音频连接", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
