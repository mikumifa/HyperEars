package dev.hyperears.presentation

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import dev.hyperears.bridge.ModuleContract
import dev.hyperears.hook.HookContext
import dev.hyperears.hook.ModuleLog
import dev.hyperears.hook.maskBluetoothAddress
import dev.hyperears.integration.HeadsetFormFactor
import java.lang.reflect.Method

/** Reuses the native AirPods connection notification, with a call-scoped read-only state source. */
internal class NativeConnectionHint(
    private val context: Context,
    private val stateGetter: Method,
) : HookContext(), NativeConnectionPresenter {
    private val current = ThreadLocal<NativeHeadsetProjection?>()
    private lateinit var notificationType: Class<*>
    private var singleBatteryResource: Method? = null

    override fun install() {
        notificationType = findClass("com.android.bluetooth.ble.app.MiuiBluetoothNotification")
        NativeMembers.method(notificationType, "showConnectToastForAirPods",
            Int::class.javaPrimitiveType!!, BluetoothDevice::class.java, Int::class.javaPrimitiveType!!)
        require(stateGetter.parameterTypes.contentEquals(arrayOf(String::class.java, Context::class.java)))
        require(stateGetter.returnType == Array<String>::class.java)
        hookBefore(stateGetter) {
            val state = current.get() ?: return@hookBefore
            if (args[0] != state.address) return@hookBefore
            // This native getter uses a different ordering from the popup Controller's getter.
            result = arrayOf("false", state.left.percent?.toString() ?: "-",
                "false", state.right.percent?.toString() ?: "-",
                state.chargingCase.percent?.toString() ?: "-", state.left.charging.toString(),
                state.right.charging.toString(), state.chargingCase.charging.toString(), "", "true")
        }
        runCatching {
            val resource = NativeMembers.method(notificationType, "getResourceUri",
                String::class.java, String::class.java)
            hookBefore(resource) {
                val state = current.get() ?: return@hookBefore
                if (args[1] != null) return@hookBefore
                val slot = args[0] as? String
                val video = state.connectionVideo(context, slot)
                if (video != null) result = video
                else if (state.singleBattery && slot == "single_battery_head" && state.form == HeadsetFormFactor.TWS) {
                    result = resource.invoke(instance, state.singleBatteryHintArtwork, null)
                }
            }
            singleBatteryResource = resource
        }.onFailure { ModuleLog.debug("NativeHint", "single-battery TWS resource entry unavailable") }
    }

    override fun show(
        projection: NativeHeadsetProjection,
        device: BluetoothDevice,
        latest: () -> NativeHeadsetProjection?,
    ): NativePresentationResult {
        if (latest() == null) return NativePresentationResult.NO_DEVICE
        if (!projection.canShowConnectionHint) {
            ModuleLog.debug("NativeHint", "not submitted: usable ear battery unavailable " +
                "form=${projection.form} single=${projection.singleBattery}")
            return NativePresentationResult.NO_BATTERY
        }
        val native = NativeMembers.field(notificationType, "mMiuiBluetoothNotification").get(null)
            ?: return NativePresentationResult.HOST_UNAVAILABLE
        if (projection.singleBattery && projection.form == HeadsetFormFactor.TWS &&
            runCatching { singleBatteryResource?.invoke(native, projection.singleBatteryHintArtwork, null) }
                .getOrNull() == null) {
            ModuleLog.debug("NativeHint", "not submitted: single-battery TWS resource unavailable")
            return NativePresentationResult.RESOURCE_UNAVAILABLE
        }
        val previous = current.get()
        current.set(projection)
        return try {
            NativeMembers.method(notificationType, "showConnectToastForAirPods",
                Int::class.javaPrimitiveType!!, BluetoothDevice::class.java, Int::class.javaPrimitiveType!!)
                .invoke(native, 2, device, if (projection.singleBattery) 3 else 0)
            ModuleLog.debug("NativeHint", "submitted address=${maskBluetoothAddress(projection.address)} " +
                "left=${projection.left.percent} right=${projection.right.percent} single=${projection.singleBattery}")
            NativePresentationResult.SUBMITTED
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }

}

/** Keep the host's MP4 template and lifetime. Only the model-specific video URI changes. */
@android.annotation.SuppressLint("DiscouragedApi")
internal fun NativeHeadsetProjection.connectionVideo(context: Context, slot: String?): Uri? {
    val name = videoForSlot(slot) ?: return null
    return runCatching {
        val pkg = ModuleContract.MODULE_PACKAGE
        val resources = context.packageManager.getResourcesForApplication(pkg)
        val id = resources.getIdentifier(name, "raw", pkg)
        if (id == 0) return null
        "android.resource://$pkg/$id".toUri()
    }.getOrNull()
}
