package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** T0023 noise cancellation only. Awareness uses overlapping level bytes. */
@Serializable
enum class FreeBudsPro5Level(val wire: Int) {
    SMART(3), LIGHT(1), BALANCED(0), DEEP(2),
}

@Serializable
@SerialName("huawei.freebuds_pro5.anc_level")
data class FreeBudsPro5AncState(val level: FreeBudsPro5Level?) : DeviceFeatureState {
    @Transient
    override val featureId: String = FEATURE_ID

    companion object {
        const val FEATURE_ID = "huawei.freebuds_pro5.anc_level"
    }
}

@Serializable
@SerialName("huawei.freebuds_pro5.set_anc_level")
data class SetFreeBudsPro5Level(val level: FreeBudsPro5Level) : ControlRequest

internal object FreeBudsPro5Anc : HuaweiProtocolExtension {
    override val featureIds = setOf(FreeBudsPro5AncState.FEATURE_ID)

    override fun acceptsState(state: DeviceFeatureState) = state is FreeBudsPro5AncState

    // Explicitly replace the previous level on OFF, transparency and unknown firmware values.
    override fun state(mode: HuaweiFreebudsSppCodec.NoiseMode, level: Int?) = FreeBudsPro5AncState(
        if (mode == HuaweiFreebudsSppCodec.NoiseMode.ANC) {
            FreeBudsPro5Level.entries.firstOrNull { it.wire == level }
        } else null,
    )

    override fun supportsRequest(adapter: EarbudAdapter, request: ControlRequest): Boolean {
        if (request !is SetFreeBudsPro5Level || !adapter.effectiveCapabilities().noiseControl) return false
        val state = adapter.runtimeState()
        val current = state.features.get<FreeBudsPro5AncState>()?.level ?: return false
        return state.noiseMode == NoiseMode.ANC && current != request.level
    }

    override fun encode(request: ControlRequest): ByteArray? =
        (request as? SetFreeBudsPro5Level)?.let {
            HuaweiFreebudsSppCodec.noiseLevelCommand(HuaweiFreebudsSppCodec.NoiseMode.ANC, it.level.wire)
        }

    override fun readback(request: ControlRequest): List<ByteArray> =
        if (request is SetFreeBudsPro5Level) listOf(HuaweiFreebudsSppCodec.queryNoiseState) else emptyList()
}
