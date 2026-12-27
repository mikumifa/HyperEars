package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec

internal data class HuaweiProtocolProfile(
    val noiseModes: Set<NoiseMode>,
    val extension: HuaweiProtocolExtension? = null,
    val independentSpatial: Boolean = false,
    val preferComponentBattery: Boolean = false,
    val singleUnit: Boolean = false,
) {
    val noiseTelemetryEnabled: Boolean get() = noiseModes.isNotEmpty()

    init {
        require(NoiseMode.WIND !in noiseModes) {
            "Huawei FreeBuds SPP does not define a wind-noise mode"
        }
        require(extension == null || noiseTelemetryEnabled) {
            "Huawei protocol extensions require a noise-capable profile"
        }
    }
}

/** Optional model-specific state and control behavior layered over the shared Huawei session. */
internal interface HuaweiProtocolExtension {
    val featureIds: Set<String>

    fun acceptsState(state: DeviceFeatureState): Boolean

    fun supportsRequest(adapter: EarbudAdapter, request: ControlRequest): Boolean

    fun encode(request: ControlRequest): ByteArray?

    fun state(mode: HuaweiFreebudsSppCodec.NoiseMode, level: Int?): DeviceFeatureState?

    fun controlPolicy(request: ControlRequest): ControlExecutionPolicy? = null

    fun readback(request: ControlRequest): List<ByteArray> = emptyList()
}

internal abstract class HuaweiFreebudsProtocolAdapter(
    endpointPrefix: String,
    channelNumbers: List<Int>,
    private val profile: HuaweiProtocolProfile,
) : StandardEarbudAdapter() {
    override val privateProtocolRequired: Boolean = true
    override val transportReadiness: TransportReadiness = TransportReadiness.PROTOCOL_HANDSHAKE
    override val transports: List<EarbudTransportSpec> = channelNumbers.map { channel ->
        RfcommEndpointSpec.Channel(
            number = channel,
            id = "$endpointPrefix-channel-$channel",
        )
    }
    override val controlApps: List<ControlAppSpec> = listOf(
        ControlAppCatalog.huaweiSmartAudio,
        ControlAppCatalog.huaweiAiLife,
    )

    override val featureStateContract: DeviceFeatureStateContract =
        StandardDeviceFeatureStateContract.extending { _, state ->
            (profile.independentSpatial && state is HuaweiSpatialState) ||
                profile.extension?.acceptsState(state) == true
        }

    override val controlRequestContract: ControlRequestContract =
        StandardControlRequestContract.extending { adapter, request ->
            if (request is SetHuaweiSpatialMode) {
                profile.independentSpatial && adapter.effectiveBatterySource() == BatterySource.PRIVATE_PROTOCOL &&
                    adapter.runtimeState().features.get<HuaweiSpatialState>()?.mode?.let { it != request.mode } == true
            } else profile.extension?.supportsRequest(adapter, request) == true
        }

    override fun createProtocolSession(): ProtocolSession = HuaweiFreebudsProtocolSession(profile)

    override fun controlPolicy(request: ControlRequest): ControlExecutionPolicy =
        if (profile.independentSpatial && request is SetHuaweiSpatialMode) {
            ControlExecutionPolicy(readbackDelayMs = 450)
        } else profile.extension?.controlPolicy(request) ?: super.controlPolicy(request)

    override fun onProtocolReset() {
        super.onProtocolReset()
        if (profile.independentSpatial) removeFeatureState(HuaweiSpatialState.FEATURE_ID)
        if (profile.extension is HuaweiAncExtension) profile.extension.featureIds.forEach { removeFeatureState(it) }
    }

    override fun onInitialProtocolUnavailable(): InitialProtocolFailureResolution =
        InitialProtocolFailureResolution.KeepDormant
}

/** HUAWEI FreeBuds 4 profile: channel 1 with ANC/off and no transparency or depth controls. */
internal class HuaweiFreeBuds4Adapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freebuds-4",
    channelNumbers = listOf(1),
    profile = FREEBUDS_4_PROFILE,
) {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val resolution: AdapterResolution = AdapterResolution.EXACT_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freebuds-4"
        private val MODEL_NAMES = setOf("huaweifreebuds4", "freebuds4")

        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeBuds 4", AdapterResolution.EXACT_MATCH, ::HuaweiFreeBuds4Adapter,
        ) { identity ->
            StandardEarbudAdapter.definition.matches(identity) &&
                identity.normalizedName in MODEL_NAMES
        }
    }
}

/**
 * HUAWEI FreeClip (first generation): open-ear clip TWS without noise control.
 *
 * Hardware verification confirmed automatic matching, RFCOMM Channel 1 and
 * component battery through `01 27` / `01 08`.
 * Its firmware also mirrors `2B 04` / `2B 2A` mode state even though this model has no
 * cancellation or transparency hardware. The battery-only profile therefore never queries,
 * publishes, nor accepts noise modes; the firmware echo is not capability evidence.
 */
internal class HuaweiFreeClipAdapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freeclip",
    channelNumbers = listOf(1),
    profile = FREECLIP_PROFILE,
) {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val resolution: AdapterResolution = AdapterResolution.EXACT_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freeclip"
        private val MODEL_NAMES = setOf("huaweifreeclip", "freeclip")

        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeClip", AdapterResolution.EXACT_MATCH, ::HuaweiFreeClipAdapter,
        ) { identity ->
            StandardEarbudAdapter.definition.matches(identity) &&
                identity.normalizedName in MODEL_NAMES
        }
    }
}

/** HUAWEI FreeClip 2: hardware-verified component battery without noise control. */
internal class HuaweiFreeClip2Adapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freeclip-2",
    channelNumbers = listOf(1),
    profile = FREECLIP_PROFILE.copy(independentSpatial = true, preferComponentBattery = true),
) {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val artwork = HeadsetArtwork(
        HeadsetArtworkId("headset_huawei_freeclip_2"),
        HeadsetArtworkId("headset_huawei_freeclip_2_case"),
        device = HeadsetArtworkId("headset_huawei_freeclip_2_case"),
    )
    override val miLinkCardPresentationId: MiLinkCardPresentationId?
        get() = HuaweiMiLinkPresentationIds.FREECLIP_2.takeIf {
            effectiveBatterySource() == BatterySource.PRIVATE_PROTOCOL
        }
    override val resolution: AdapterResolution = AdapterResolution.EXACT_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freeclip-2"
        private val MODEL_NAMES = setOf("huaweifreeclip2", "freeclip2")

        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeClip 2", AdapterResolution.EXACT_MATCH, ::HuaweiFreeClip2Adapter,
        ) { identity ->
            StandardEarbudAdapter.definition.matches(identity) &&
                identity.normalizedName in MODEL_NAMES
        }
    }
}

/** HUAWEI FreeBuds Pro 5 (T0023). Battery and mode support require independent reports. */
internal class HuaweiFreeBudsPro5Adapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freebuds-pro-5",
    channelNumbers = listOf(1),
    profile = HUAWEI_FAMILY_PROFILE.copy(
        independentSpatial = true,
        preferComponentBattery = true,
        extension = FreeBudsPro5Anc,
    ),
) {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val artwork = HeadsetArtwork(
        HeadsetArtworkId("headset_huawei_freebuds_pro_5"),
        HeadsetArtworkId("headset_huawei_freebuds_pro_5_case"),
        device = HeadsetArtworkId("headset_huawei_freebuds_pro_5_milink"),
    )
    override val miLinkCardPresentationId: MiLinkCardPresentationId?
        get() = HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5.takeIf {
            effectiveBatterySource() == BatterySource.PRIVATE_PROTOCOL
        }
    override val resolution: AdapterResolution = AdapterResolution.EXACT_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freebuds-pro-5"
        private val MODEL_NAMES = setOf("huaweifreebudspro5", "freebudspro5")

        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeBuds Pro 5", AdapterResolution.EXACT_MATCH, ::HuaweiFreeBudsPro5Adapter,
        ) { identity ->
            StandardEarbudAdapter.definition.matches(identity) &&
                identity.normalizedName in MODEL_NAMES
        }
    }
}

/** M0004 has one battery. Only a real whole-device report can activate its MiLink card. */
internal class HuaweiFreeLacePro2Adapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freelace-pro-2",
    channelNumbers = listOf(1),
    profile = HUAWEI_FAMILY_PROFILE.copy(singleUnit = true, extension = FreeLacePro2Anc),
) {
    override val id = ID
    override val displayName: String get() = definition.displayName
    override val formFactor = HeadsetFormFactor.NECKBAND
    override val artwork = HeadsetArtwork(HeadsetArtworkId("headset_huawei_freelace_pro_2"))
    override val miLinkCardPresentationId: MiLinkCardPresentationId?
        get() = HuaweiMiLinkPresentationIds.FREELACE_PRO_2.takeIf {
            effectiveBatterySource() == BatterySource.PRIVATE_PROTOCOL
        }
    override val resolution = AdapterResolution.EXACT_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freelace-pro-2"
        private val MODEL_NAMES = setOf("huaweifreelacepro2", "freelacepro2")
        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeLace Pro 2", AdapterResolution.EXACT_MATCH, ::HuaweiFreeLacePro2Adapter,
        ) { identity ->
            StandardEarbudAdapter.definition.matches(identity) && identity.normalizedName in MODEL_NAMES
        }
    }
}

/** Let the first valid report win over the provisional Android reading, within one connection. */
fun AdapterSnapshot.componentBatteryGraceMs(ageMs: Long): Long {
    if (formFactor.singleUnit || HuaweiMiLinkPresentationIds.forModel(id) == null || resolution != AdapterResolution.EXACT_MATCH ||
        !privateProtocolRequired || batterySource != BatterySource.SYSTEM_AGGREGATE || ageMs !in 0L..3_999L
    ) return 0L
    return 4_000L - ageMs
}

object HuaweiMiLinkPresentationIds {
    val FREECLIP_2 = MiLinkCardPresentationId(HuaweiFreeClip2Adapter.ID)
    val FREEBUDS_PRO_5 = MiLinkCardPresentationId(HuaweiFreeBudsPro5Adapter.ID)
    val FREELACE_PRO_2 = MiLinkCardPresentationId(HuaweiFreeLacePro2Adapter.ID)

    internal fun forModel(id: String): MiLinkCardPresentationId? = when (id) {
        HuaweiFreeClip2Adapter.ID -> FREECLIP_2
        HuaweiFreeBudsPro5Adapter.ID -> FREEBUDS_PRO_5
        HuaweiFreeLacePro2Adapter.ID -> FREELACE_PRO_2
        else -> null
    }

    fun hasConfirmedCard(adapter: AdapterSnapshot): Boolean =
        adapter.resolution == AdapterResolution.EXACT_MATCH && adapter.presentationId != null &&
            adapter.presentationId == forModel(adapter.id) && adapter.batterySource == BatterySource.PRIVATE_PROTOCOL

    fun supportsIndependentSpatial(adapter: AdapterSnapshot): Boolean =
        hasConfirmedCard(adapter) && (adapter.presentationId == FREECLIP_2 || adapter.presentationId == FREEBUDS_PRO_5)

    fun supportsMediaShortcut(adapter: AdapterSnapshot): Boolean =
        hasConfirmedCard(adapter) && adapter.capabilities.audioHandoff
}

internal class HuaweiFreebudsFamilyAdapter : HuaweiFreebudsProtocolAdapter(
    endpointPrefix = "huawei-freebuds-family",
    channelNumbers = listOf(1, 16),
    profile = HUAWEI_FAMILY_PROFILE,
) {
    override val id: String = ID
    override val displayName: String get() = definition.displayName
    override val resolution: AdapterResolution = AdapterResolution.FAMILY_MATCH

    override fun matches(identity: EarbudIdentity): Boolean = definition.matches(identity)

    companion object {
        const val ID = "huawei-freebuds-family"
        private val HUAWEI_AUDIO_PREFIXES = setOf(
            "huaweifreebuds",
            "freebuds",
            "huaweifreeclip",
            "freeclip",
            "huaweifreelace",
            "freelace",
        )

        internal val definition = AdapterDefinition(
            ID, "HUAWEI FreeBuds protocol family", AdapterResolution.FAMILY_MATCH, ::HuaweiFreebudsFamilyAdapter,
        ) { identity ->
            if (!StandardEarbudAdapter.definition.matches(identity)) return@AdapterDefinition false
            val name = identity.normalizedName
            HUAWEI_AUDIO_PREFIXES.any(name::startsWith)
        }
    }
}

private class HuaweiFreebudsProtocolSession(
    private val profile: HuaweiProtocolProfile,
) : ProtocolSession {
    private val decoder = HuaweiFreebudsSppCodec.Decoder()
    private var handshakePublished = false
    private var pendingNoiseRefresh = false

    override fun initialReadCommands(): List<ByteArray> = telemetryQueries()

    override fun encode(request: ControlRequest): List<ByteArray> = when (request) {
        StandardControlRequest.Refresh -> telemetryQueries()
        is StandardControlRequest.SetNoiseMode ->
            request.mode
                .takeIf(profile.noiseModes::contains)
                ?.let { listOf(HuaweiFreebudsSppCodec.noiseModeCommand(it.toHuaweiWireMode())) }
                .orEmpty()

        is SetHuaweiSpatialMode -> if (profile.independentSpatial) {
            listOf(HuaweiFreebudsSppCodec.spatialCommand(request.mode.wireMode()))
        } else emptyList()

        else -> profile.extension?.encode(request)?.let(::listOf).orEmpty()
    }

    override fun query(request: TelemetryQuery): List<ByteArray> = when (request) {
        TelemetryQuery.RefreshAll -> telemetryQueries()
        is TelemetryQuery.RefreshFeature -> when {
            request.featureId == HuaweiSpatialState.FEATURE_ID && profile.independentSpatial ->
                listOf(HuaweiFreebudsSppCodec.querySpatial)

            request.featureId == BatteryFeatureState.FEATURE_ID ->
                listOf(HuaweiFreebudsSppCodec.queryBattery)

            request.featureId == NoiseModeFeatureState.FEATURE_ID ||
                request.featureId in profile.extension?.featureIds.orEmpty() ->
                listOf(HuaweiFreebudsSppCodec.queryNoiseState)
                    .takeIf { profile.noiseTelemetryEnabled }
                    .orEmpty()

            else -> emptyList()
        }
    }

    override fun readback(request: ControlRequest): List<ByteArray> = when (request) {
        is StandardControlRequest.SetNoiseMode ->
            listOf(HuaweiFreebudsSppCodec.queryNoiseState)
                .takeIf { profile.noiseTelemetryEnabled }
                .orEmpty()

        is SetHuaweiSpatialMode -> query(TelemetryQuery.RefreshFeature(HuaweiSpatialState.FEATURE_ID))

        else -> profile.extension?.readback(request).orEmpty()
    }

    override fun drainImmediateCommands(): List<ByteArray> {
        if (!pendingNoiseRefresh) return emptyList()
        pendingNoiseRefresh = false
        return listOf(HuaweiFreebudsSppCodec.queryNoiseState)
    }

    override fun offer(bytes: ByteArray): List<ProtocolEvent> = buildList {
        decoder.offer(bytes).forEach { frameBytes ->
            val frame = HuaweiFreebudsSppCodec.parseFrame(frameBytes) ?: return@forEach
            if (profile.independentSpatial && frame.command == HuaweiFreebudsSppCodec.CMD_MBB_FEATURE) {
                HuaweiFreebudsSppCodec.parseSpatialReport(frame)?.let {
                    add(ProtocolEvent.FeatureStateChanged(it.toSpatialState()))
                }
                return@forEach
            }
            if (frame.command == HuaweiFreebudsSppCodec.CMD_NOISE_CHANGE_NOTIFY) {
                if (profile.noiseTelemetryEnabled) pendingNoiseRefresh = true
                return@forEach
            }

            HuaweiFreebudsSppCodec.parseBatteryFrame(frameBytes)?.let { report ->
                val battery = if (profile.singleUnit) {
                    // The neckband also sends a TWS-shaped tuple (e.g. 46, 100, 0). Only TLV 1 is a battery.
                    if (report.globalPercent == null) return@forEach
                    report.copy(leftPercent = null, rightPercent = null, casePercent = null)
                } else report
                add(
                    ProtocolEvent.FeatureStateChanged(
                        BatteryFeatureState(
                            EarbudBattery(
                                independentEars = profile.preferComponentBattery && battery.globalPercent != null &&
                                    (battery.leftPercent != null || battery.rightPercent != null),
                                left = BatteryReading(battery.leftPercent, charging = false),
                                right = BatteryReading(battery.rightPercent, charging = false),
                                case = BatteryReading(battery.casePercent, charging = false),
                                overall = BatteryReading(
                                    battery.globalPercent,
                                    charging = battery.isCharging,
                                ),
                            ),
                        ),
                    ),
                )
                add(ProtocolEvent.CapabilitiesIdentified(battery = true))
                publishHandshakeIfNeeded()
                return@forEach
            }

            if (profile.noiseTelemetryEnabled) {
                HuaweiFreebudsSppCodec.parseNoiseState(frameBytes)?.let { state ->
                    val mode = state.mode.toDomainMode()
                    if (mode in profile.noiseModes) {
                        add(ProtocolEvent.FeatureStateChanged(NoiseModeFeatureState(mode)))
                        profile.extension?.state(state.mode, state.level)?.let { extensionState ->
                            add(ProtocolEvent.FeatureStateChanged(extensionState))
                        }
                        add(
                            ProtocolEvent.CapabilitiesIdentified(
                                battery = false,
                                noiseModes = profile.noiseModes,
                            ),
                        )
                        publishHandshakeIfNeeded()
                    }
                }
            }
        }
    }

    override fun reset() {
        decoder.reset()
        handshakePublished = false
        pendingNoiseRefresh = false
    }

    private fun telemetryQueries(): List<ByteArray> = buildList {
        add(HuaweiFreebudsSppCodec.queryBattery)
        if (profile.noiseTelemetryEnabled) add(HuaweiFreebudsSppCodec.queryNoiseState)
        if (profile.independentSpatial) add(HuaweiFreebudsSppCodec.querySpatial)
    }

    private fun MutableList<ProtocolEvent>.publishHandshakeIfNeeded() {
        if (handshakePublished) return
        handshakePublished = true
        add(ProtocolEvent.HandshakeAccepted)
    }

    private fun HuaweiFreebudsSppCodec.NoiseMode.toDomainMode(): NoiseMode = when (this) {
        HuaweiFreebudsSppCodec.NoiseMode.ANC -> NoiseMode.ANC
        HuaweiFreebudsSppCodec.NoiseMode.OFF -> NoiseMode.OFF
        HuaweiFreebudsSppCodec.NoiseMode.TRANSPARENCY -> NoiseMode.TRANSPARENCY
    }
}

internal fun NoiseMode.toHuaweiWireMode(): HuaweiFreebudsSppCodec.NoiseMode = when (this) {
    NoiseMode.ANC -> HuaweiFreebudsSppCodec.NoiseMode.ANC
    NoiseMode.OFF -> HuaweiFreebudsSppCodec.NoiseMode.OFF
    NoiseMode.TRANSPARENCY -> HuaweiFreebudsSppCodec.NoiseMode.TRANSPARENCY
    NoiseMode.WIND -> error("Huawei FreeBuds SPP does not define a wind-noise mode")
}

private val FREEBUDS_4_PROFILE = HuaweiProtocolProfile(
    noiseModes = setOf(NoiseMode.ANC, NoiseMode.OFF),
)

private val HUAWEI_FAMILY_PROFILE = HuaweiProtocolProfile(
    noiseModes = setOf(NoiseMode.ANC, NoiseMode.OFF, NoiseMode.TRANSPARENCY),
)

private val FREECLIP_PROFILE = HuaweiProtocolProfile(
    noiseModes = emptySet(),
)
