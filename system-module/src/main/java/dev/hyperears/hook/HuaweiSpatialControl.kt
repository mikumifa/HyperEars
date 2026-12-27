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
        !HuaweiMiLinkPresentationIds.supportsIndependentSpatial(model)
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
    private val session: () -> String?,
    private val send: (SetHuaweiSpatialMode) -> Unit,
) {
    data class Status(val mode: SpatialMode, val phoneActive: Boolean, val pending: Boolean)

    private data class Request(val mode: HuaweiSpatialMode, val session: String, val waitingForPhone: Boolean)
    private var request: Request? = null
    val waitingForPhone get() = request?.waitingForPhone == true

    fun hasReport() = report() != null

    /** Passive renders never send commands, even if a system broadcast arrives during disablePhone. */
    fun status(): Status? {
        val status = runCatching {
            val token = session() ?: return@runCatching null
            val mode = report() ?: return@runCatching null
            if (!eligible()) return@runCatching null
            val active = phoneActive()
            request?.let {
                if (it.session != token || (!active && it.mode == mode)) cancelWait()
            }
            Status(mode.button, active, request != null)
        }.getOrNull()
        if (status == null) cancelWait()
        return status
    }

    fun select(target: SpatialMode): Boolean {
        val current = status() ?: return false
        if (current.pending) return false
        if (!current.phoneActive && current.mode == target) return true
        val token = session() ?: return false
        val mode = HuaweiSpatialMode.entries.single { it.button == target }
        request = Request(mode, token, waitingForPhone = true)
        if (current.phoneActive && !runCatching(disablePhone).getOrDefault(false)) {
            cancelWait()
            return false
        }
        return advance()
    }

    /** Revalidate the original session and output after HyperOS has applied the effect change. */
    fun advance(): Boolean {
        val next = request?.takeIf { it.waitingForPhone } ?: return false
        val current = status() ?: return false
        if (request != next) return !current.phoneActive && current.mode == next.mode.button
        if (current.phoneActive) return true
        request = next.copy(waitingForPhone = false)
        return runCatching { send(SetHuaweiSpatialMode(next.mode)) }
            .onFailure { cancelWait() }.isSuccess
    }

    fun cancelWait() { request = null }
}
