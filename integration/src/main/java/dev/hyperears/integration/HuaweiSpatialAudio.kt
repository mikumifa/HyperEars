package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Earbud-side rendering, independent of the Android Spatializer. */
@Serializable
enum class HuaweiSpatialMode { OFF, FIXED, TRACKING }

@Serializable
@SerialName("huawei.independent_spatial")
data class HuaweiSpatialState(val mode: HuaweiSpatialMode) : DeviceFeatureState {
    @Transient
    override val featureId: String = FEATURE_ID

    companion object {
        const val FEATURE_ID = "huawei.independent_spatial"
    }
}

@Serializable
@SerialName("huawei.set_independent_spatial")
data class SetHuaweiSpatialMode(val mode: HuaweiSpatialMode) : ControlRequest

internal fun HuaweiSpatialMode.wireMode() = when (this) {
    HuaweiSpatialMode.OFF -> HuaweiFreebudsSppCodec.SpatialMode.OFF
    HuaweiSpatialMode.FIXED -> HuaweiFreebudsSppCodec.SpatialMode.FIXED
    HuaweiSpatialMode.TRACKING -> HuaweiFreebudsSppCodec.SpatialMode.TRACKING
}

internal fun HuaweiFreebudsSppCodec.SpatialMode.toSpatialState() = HuaweiSpatialState(
    when (this) {
        HuaweiFreebudsSppCodec.SpatialMode.OFF -> HuaweiSpatialMode.OFF
        HuaweiFreebudsSppCodec.SpatialMode.FIXED -> HuaweiSpatialMode.FIXED
        HuaweiFreebudsSppCodec.SpatialMode.TRACKING -> HuaweiSpatialMode.TRACKING
    },
)
