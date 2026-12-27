package dev.hyperears.hook

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.AttributionSource
import android.content.Context
import android.os.Binder
import android.os.Handler
import dev.hyperears.integration.PlatformReservedHeadsetPolicy
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.runtime.EarbudSessionService
import dev.hyperears.runtime.toEarbudIdentity
import dev.hyperears.settings.ModuleSettingsRuntime
import dev.hyperears.presentation.SettingsArtwork

internal class BluetoothProcessHook : HookContext() {
    private fun isSettings(source: AttributionSource): Boolean =
        source.packageName == SettingsArtwork.SETTINGS && source.uid == Binder.getCallingUid() &&
            source.uid == android.os.Process.SYSTEM_UID

    override fun install() {
        // Run after the platform caller and permission checks. Leave existing metadata intact.
        runCatching {
            val getter = findMethod(
                "com.android.bluetooth.btservice.AdapterServiceBinder", "getMetadata",
                BluetoothDevice::class.java, Int::class.javaPrimitiveType!!, AttributionSource::class.java,
            )
            require(getter.returnType == ByteArray::class.java)
            hookAfter(getter) {
                if (result != null || ModuleRuntimeGate.paused) return@hookAfter
                val key = args[1] as? Int ?: return@hookAfter
                if (!SettingsArtwork.supports(key)) return@hookAfter
                val source = args[2] as? AttributionSource ?: return@hookAfter
                if (!isSettings(source)) return@hookAfter
                val device = args[0] as? BluetoothDevice ?: return@hookAfter
                runCatching {
                    EarbudSessionService.settingsArtwork(device.address, key, Binder.getCallingPid(), source.uid)
                }.getOrNull()?.let { result = it.toByteArray() }
            }
        }.onFailure { ModuleLog.debug("Bluetooth", "Optional Settings artwork unavailable") }

        // Settings reads its connection summary separately from the three metadata rings.
        runCatching {
            val getter = findMethod(
                "com.android.bluetooth.btservice.AdapterServiceBinder", "getBatteryLevel",
                BluetoothDevice::class.java, AttributionSource::class.java,
            )
            require(getter.returnType == Int::class.javaPrimitiveType)
            hookAfter(getter) {
                val native = result as? Int ?: return@hookAfter
                // Preserve service errors and permission-denied sentinels.
                if (native !in 0..100 || ModuleRuntimeGate.paused) return@hookAfter
                val source = args[1] as? AttributionSource ?: return@hookAfter
                if (!isSettings(source)) return@hookAfter
                val device = args[0] as? BluetoothDevice ?: return@hookAfter
                runCatching { EarbudSessionService.settingsBattery(device.address) }
                    .getOrNull()?.let { result = it }
            }
        }.onFailure { ModuleLog.debug("Bluetooth", "Optional Settings battery summary unavailable") }

        runCatching {
            hookAfter(
                findMethod(
                    "com.android.bluetooth.btservice.AdapterService",
                    "onCreate",
                ),
            ) {
                EarbudSessionService.onCreate(instance as? Context)
            }
        }.onFailure {
            ModuleLog.warn("Bluetooth", "AdapterService.onCreate hook unavailable", it)
        }

        runCatching {
            hookBefore(
                findMethod(
                    "com.android.bluetooth.btservice.AdapterService",
                    "onDestroy",
                ),
            ) {
                EarbudSessionService.onDestroy()
            }
        }.onFailure {
            ModuleLog.warn("Bluetooth", "AdapterService.onDestroy hook unavailable", it)
        }

        runCatching {
            hookAfter(
                findClass("com.android.bluetooth.a2dp.A2dpService").instanceMethod(
                    "handleConnectionStateChanged", Void.TYPE, BluetoothDevice::class.java, Integer.TYPE, Integer.TYPE,
                ),
            ) {
                val device = args.getOrNull(0) as? BluetoothDevice ?: return@hookAfter
                val previousState = args.getOrNull(1) as? Int ?: return@hookAfter
                val currentState = args.getOrNull(2) as? Int ?: return@hookAfter
                if (previousState == currentState) return@hookAfter

                val dispatch = Runnable {
                    handleA2dpState(device, currentState)
                }
                val handler = runCatching { getObjectField(instance, "mHandler") as? Handler }
                    .getOrNull()
                if (handler != null) handler.post(dispatch) else dispatch.run()
            }
        }.onFailure {
            ModuleLog.warn("Bluetooth", "A2dpService state hook unavailable", it)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleA2dpState(
        device: BluetoothDevice,
        state: Int,
    ) {
        if (state == BluetoothProfile.STATE_DISCONNECTING ||
            state == BluetoothProfile.STATE_DISCONNECTED
        ) {
            EarbudSessionService.unregisterDevice(device)
            return
        }
        if (state != BluetoothProfile.STATE_CONNECTED) return
        runCatching { device.address }.getOrNull()?.let(EarbudSessionService::onPhysicalConnected)
        if (ModuleRuntimeGate.paused) return

        val identity = device.toEarbudIdentity()
        val address = runCatching { device.address }.getOrNull()
        if (PlatformReservedHeadsetPolicy.reserves(identity)) {
            ModuleLog.debug(
                "Bluetooth",
                "platform-reserved address=${maskBluetoothAddress(address)}",
            )
            return
        }
        val registered = EarbudSessionService.registerDevice(device, identity)
        ModuleLog.debug(
            "Bluetooth",
            "A2DP state=$state registered=$registered " +
                "forced=${address?.let { ModuleSettingsRuntime.current.forcedAdapterIds[it] }} " +
                "address=${maskBluetoothAddress(address)}",
        )
    }
}
