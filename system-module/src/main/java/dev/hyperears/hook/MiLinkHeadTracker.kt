package dev.hyperears.hook

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Spatializer

internal data class HeadTrackerState(val enabled: Boolean, val active: Boolean)

/** Android system APIs in the privileged MiLink host. Recheck the sole output for every operation. */
internal class MiLinkHeadTracker(private val audio: AudioManager, private val address: String) {
    @SuppressLint("PrivateApi")
    private val attributes = Class.forName("android.media.AudioDeviceAttributes")
    private val device = attributes.getConstructor(AudioDeviceInfo::class.java)
    private val type = Spatializer::class.java
    private val hasTracker = type.getMethod("hasHeadTracker", attributes)
    private val enabled = type.getMethod("isHeadTrackerEnabled", attributes)
    private val actual = type.getMethod("getHeadTrackingMode")
    private val setEnabled = type.getMethod("setHeadTrackerEnabled", Boolean::class.javaPrimitiveType, attributes)
    private val desired = type.getMethod("getDesiredHeadTrackingMode")
    private val setDesired = type.getMethod("setDesiredHeadTrackingMode", Integer.TYPE)
    private val modes = type.getMethod("getSupportedHeadTrackingModes")

    // On HyperOS, the XM6 sensor becomes available with immersive sound even when the
    // stored A2DP device has no tracker flag. Android then exposes the active spatializer.
    private fun activeTracker(spatializer: Spatializer): Boolean =
        spatializer.isHeadTrackerAvailable && (modes.invoke(spatializer) as List<*>).contains(RELATIVE_WORLD)

    private fun target(): Any {
        return device.newInstance(requireNotNull(audio.soleMediaOutput(address)))
    }

    fun read(): HeadTrackerState? = runCatching {
        val spatializer = audio.spatializer
        val output = target()
        val requested = when {
            hasTracker.invoke(spatializer, output) == true -> enabled.invoke(spatializer, output) == true
            activeTracker(spatializer) -> (desired.invoke(spatializer) as Int) in RELATIVE_WORLD..RELATIVE_DEVICE
            else -> return null
        }
        HeadTrackerState(requested, spatializer.isHeadTrackerAvailable &&
            (actual.invoke(spatializer) as Int) in RELATIVE_WORLD..RELATIVE_DEVICE)
    }.getOrNull()

    fun set(value: Boolean) {
        val spatializer = audio.spatializer
        val output = target()
        if (hasTracker.invoke(spatializer, output) == true) {
            setEnabled.invoke(spatializer, value, output)
        } else {
            check(activeTracker(spatializer) && audio.soleMediaOutput(address) != null)
            setDesired.invoke(spatializer, if (value) RELATIVE_WORLD else DISABLED)
        }
    }

    private companion object {
        // android.media.Spatializer.HEAD_TRACKING_MODE_* on the tested Android framework.
        const val DISABLED = -1
        const val RELATIVE_WORLD = 1
        const val RELATIVE_DEVICE = 2
    }
}
