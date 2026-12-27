package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** T0023 and M0004 noise cancellation only. Awareness uses overlapping level bytes. */
@Serializable
enum class HuaweiAncDepth(val wire: Int) {
    SMART(3), LIGHT(1), BALANCED(0), DEEP(2),
}

// Existing users of the T0023 API keep the same source and serialized enum values.
typealias FreeBudsPro5Level = HuaweiAncDepth

@Serializable
@SerialName("huawei.freebuds_pro5.anc_level")
data class FreeBudsPro5AncState(val level: HuaweiAncDepth?) : DeviceFeatureState {
    @Transient
    override val featureId: String = FEATURE_ID

    companion object {
        const val FEATURE_ID = "huawei.freebuds_pro5.anc_level"
    }
}

@Serializable
@SerialName("huawei.freebuds_pro5.set_anc_level")
data class SetFreeBudsPro5Level(val level: HuaweiAncDepth) : ControlRequest

@Serializable
@SerialName("huawei.freelace_pro2.anc_level")
data class FreeLacePro2AncState(val level: HuaweiAncDepth?) : DeviceFeatureState {
    @Transient
    override val featureId: String = FEATURE_ID

    companion object {
        const val FEATURE_ID = "huawei.freelace_pro2.anc_level"
    }
}

@Serializable
@SerialName("huawei.freelace_pro2.set_anc_level")
data class SetFreeLacePro2Level(val level: HuaweiAncDepth) : ControlRequest

/** Keep the wire format shared, but never accept a different model's state or request. */
internal abstract class HuaweiAncExtension(featureId: String) : HuaweiProtocolExtension {
    final override val featureIds = setOf(featureId)

    protected abstract fun requested(request: ControlRequest): HuaweiAncDepth?
    protected abstract fun reported(adapter: EarbudAdapter): HuaweiAncDepth?
    protected abstract fun report(level: HuaweiAncDepth?): DeviceFeatureState

    // OFF, awareness and unknown ANC levels must clear the previous confirmed depth.
    final override fun state(mode: HuaweiFreebudsSppCodec.NoiseMode, level: Int?) = report(
        if (mode == HuaweiFreebudsSppCodec.NoiseMode.ANC) {
            HuaweiAncDepth.entries.firstOrNull { it.wire == level }
        } else null,
    )

    final override fun supportsRequest(adapter: EarbudAdapter, request: ControlRequest): Boolean {
        val desired = requested(request) ?: return false
        val current = reported(adapter) ?: return false
        return adapter.effectiveCapabilities().noiseControl && adapter.runtimeState().noiseMode == NoiseMode.ANC &&
            current != desired
    }

    final override fun encode(request: ControlRequest): ByteArray? = requested(request)?.let {
        HuaweiFreebudsSppCodec.noiseLevelCommand(HuaweiFreebudsSppCodec.NoiseMode.ANC, it.wire)
    }

    final override fun readback(request: ControlRequest): List<ByteArray> =
        if (requested(request) != null) listOf(HuaweiFreebudsSppCodec.queryNoiseState) else emptyList()
}

internal object FreeBudsPro5Anc : HuaweiAncExtension(FreeBudsPro5AncState.FEATURE_ID) {
    override fun acceptsState(state: DeviceFeatureState) = state is FreeBudsPro5AncState
    override fun requested(request: ControlRequest) = (request as? SetFreeBudsPro5Level)?.level
    override fun reported(adapter: EarbudAdapter) = adapter.runtimeState().features.get<FreeBudsPro5AncState>()?.level
    override fun report(level: HuaweiAncDepth?) = FreeBudsPro5AncState(level)
}

internal object FreeLacePro2Anc : HuaweiAncExtension(FreeLacePro2AncState.FEATURE_ID) {
    override fun acceptsState(state: DeviceFeatureState) = state is FreeLacePro2AncState
    override fun requested(request: ControlRequest) = (request as? SetFreeLacePro2Level)?.level
    override fun reported(adapter: EarbudAdapter) = adapter.runtimeState().features.get<FreeLacePro2AncState>()?.level
    override fun report(level: HuaweiAncDepth?) = FreeLacePro2AncState(level)
}
