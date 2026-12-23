package dev.hyperears.hook

import dev.hyperears.integration.ControlOwnership
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.HuaweiSpatialMode
import dev.hyperears.integration.HuaweiSpatialState
import dev.hyperears.integration.SetHuaweiSpatialMode

/** Never use a stored vendor mode for a different device or while the vendor app owns the session. */
internal fun EarbudState.huaweiSpatialFor(address: String): HuaweiSpatialMode? {
    val model = adapter ?: return null
    if (!connected || !handshakeAccepted || !privateChannelConnected ||
        lifecycle.controlOwnership != ControlOwnership.MODULE || !this.address.equals(address, true) ||
        !HuaweiMiLinkPresentationIds.hasConfirmedCard(model)
    ) return null
    return features.get<HuaweiSpatialState>()?.mode
}

internal val HuaweiSpatialMode.button: SpatialMode
    get() = when (this) {
        HuaweiSpatialMode.OFF -> SpatialMode.OFF
        HuaweiSpatialMode.FIXED -> SpatialMode.IMMERSIVE
        HuaweiSpatialMode.TRACKING -> SpatialMode.TRACKING
    }

/** Keep the last earbud report selected while a command is in flight. Never infer head motion. */
internal class HuaweiSpatialControl(
    private val report: () -> HuaweiSpatialMode?,
    private val eligible: () -> Boolean,
    private val phoneActive: () -> Boolean,
    private val disablePhone: () -> Boolean,
    private val send: (SetHuaweiSpatialMode) -> Unit,
) {
    data class Status(val mode: SpatialMode, val phoneActive: Boolean, val pending: Boolean) {
        fun allows(target: SpatialMode) = !pending && (!phoneActive || target == SpatialMode.OFF)
    }

    private var pending: HuaweiSpatialMode? = null

    fun hasReport() = report() != null

    fun status(): Status? = runCatching {
        val mode = report() ?: return null
        if (!eligible()) return null
        if (mode == pending) pending = null
        Status(mode.button, phoneActive(), pending != null)
    }.getOrNull()

    fun select(target: SpatialMode): Boolean {
        val current = status() ?: return false
        if (!current.allows(target)) return false
        // When the phone effect is on the row explicitly offers to turn that effect off first.
        if (current.phoneActive) return runCatching(disablePhone).getOrDefault(false)
        if (current.mode == target) return true
        val requested = HuaweiSpatialMode.entries.single { it.button == target }
        pending = requested
        return runCatching { send(SetHuaweiSpatialMode(requested)) }
            .onFailure { pending = null }.isSuccess
    }

    fun cancelWait() { pending = null }
}
