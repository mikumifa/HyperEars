package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuaweiFreeClipAdapterTest {
    private val adapter = HuaweiFreeClip2Adapter()

    @Test
    fun registryResolvesOnlyTheHardwareVerifiedClipModelExactly() {
        assertTrue(
            EarbudAdapterRegistry.resolve(identity("HUAWEI FreeClip 2")) is
                HuaweiFreeClip2Adapter,
        )
        assertTrue(
            EarbudAdapterRegistry.resolve(identity("FreeClip 2")) is HuaweiFreeClip2Adapter,
        )
        assertTrue(
            EarbudAdapterRegistry.resolve(identity("HUAWEI FreeClip")) is
                HuaweiFreeClipAdapter,
        )
        assertTrue(
            EarbudAdapterRegistry.resolve(identity("FreeClip")) is HuaweiFreeClipAdapter,
        )
        assertFalse(
            EarbudAdapterRegistry.resolve(identity("HUAWEI FreeClip 2")) is
                HuaweiFreeClipAdapter,
        )
        assertFalse(
            EarbudAdapterRegistry.resolve(identity("HUAWEI FreeBuds Pro 3")) is
                HuaweiFreeClip2Adapter,
        )
    }

    @Test
    fun exactAdapterStartsFromTheLockedStandardProjection() {
        assertEquals(AdapterResolution.EXACT_MATCH, adapter.snapshot().resolution)
        assertEquals(HeadsetFormFactor.TWS, adapter.snapshot().formFactor)
        assertNull(adapter.snapshot().presentationId)
        assertFalse(adapter.snapshot().capabilities.noiseControl)
        assertTrue(adapter.snapshot().capabilities.battery)
        assertEquals(BatterySource.SYSTEM_AGGREGATE, adapter.snapshot().batterySource)
        assertTrue(adapter.snapshot().privateProtocolRequired)
        assertTrue(adapter.snapshot().supportedNoiseModes.isEmpty())
    }

    @Test
    fun handshakeAndRefreshQueryBatteryAndSpatialWithoutNoise() {
        assertEquals(
            listOf(HuaweiFreebudsSppCodec.queryBattery.toList(), HuaweiFreebudsSppCodec.querySpatial.toList()),
            adapter.beginHandshake().commands.map(ByteArray::toList),
        )

        val refresh = adapter.executeControl(StandardControlRequest.Refresh)
        assertTrue(refresh.accepted)
        assertEquals(
            listOf(HuaweiFreebudsSppCodec.queryBattery.toList(), HuaweiFreebudsSppCodec.querySpatial.toList()),
            refresh.commands.map(ByteArray::toList),
        )
        assertEquals(
            listOf(HuaweiFreebudsSppCodec.queryBattery.toList()),
            adapter.queryState(BatteryFeatureState.FEATURE_ID).map(ByteArray::toList),
        )
        assertTrue(adapter.queryState(NoiseModeFeatureState.FEATURE_ID).isEmpty())
    }

    @Test
    fun validBatteryEvidenceConfirmsTheSessionAndPromotesComponentBattery() {
        val result = adapter.receive(batteryFrame())

        assertEquals(HandshakeResult.Ready, result.handshake)
        assertEquals(BatterySource.PRIVATE_PROTOCOL, adapter.snapshot().batterySource)
        val battery = adapter.runtimeState().battery
        assertEquals(16, battery.left.percent)
        assertEquals(32, battery.right.percent)
        assertEquals(48, battery.case.percent)
        assertEquals(64, battery.overall.percent)
        assertTrue(battery.independentEars)
        assertFalse(battery.displayAggregate)
        assertEquals(HuaweiMiLinkPresentationIds.FREECLIP_2, adapter.snapshot().presentationId)
        assertTrue(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot()))
        assertFalse(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot().standardIntegrationProjection()))
        assertFalse(adapter.snapshot().capabilities.noiseControl)
    }

    @Test
    fun noiseFramesCannotConfirmOrDriveTheBatteryOnlyProfile() {
        val noiseState = adapter.receive(
            HuaweiFreebudsSppCodec.packet(
                0x2B2A,
                listOf(1 to byteArrayOf(0x00, 0x01)),
            ),
        )
        val noiseNotify = adapter.receive(
            HuaweiFreebudsSppCodec.packet(0x2B03, emptyList()),
        )

        assertNull(noiseState.handshake)
        assertNull(noiseNotify.handshake)
        assertTrue(noiseState.commands.isEmpty())
        assertTrue(noiseNotify.commands.isEmpty())
        assertFalse(adapter.snapshot().capabilities.noiseControl)
        assertTrue(adapter.snapshot().supportedNoiseModes.isEmpty())
        assertNull(adapter.runtimeState().noiseMode)
    }

    @Test
    fun noiseModeWritesAreAlwaysRejected() {
        NoiseMode.entries.forEach { mode ->
            assertFalse(
                adapter.executeControl(StandardControlRequest.SetNoiseMode(mode)).accepted,
            )
        }
    }

    @Test
    fun protocolResetRestoresSystemBatteryUntilFreshEvidenceArrives() {
        adapter.onSystemBatteryChanged(72)
        adapter.receive(batteryFrame())
        assertEquals(BatterySource.PRIVATE_PROTOCOL, adapter.snapshot().batterySource)

        adapter.resetProtocolSession()
        assertNull(adapter.snapshot().presentationId)
        assertFalse(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot()))
        adapter.onSystemBatteryChanged(72)

        assertEquals(BatterySource.SYSTEM_AGGREGATE, adapter.snapshot().batterySource)
        assertEquals(72, adapter.runtimeState().battery.overall.percent)
        assertNull(adapter.runtimeState().battery.case.percent)
        assertFalse(adapter.snapshot().capabilities.noiseControl)
    }

    @Test
    fun privateChannelFailureUsesTheExistingDormantRecoveryPath() {
        assertEquals(
            InitialProtocolFailureResolution.KeepDormant,
            adapter.onInitialProtocolUnavailable(),
        )
    }

    @Test
    fun corruptFramesAndAckCannotEnableTheCardAndReconnectRequiresNewEvidence() {
        val corrupt = batteryFrame().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        for (frame in listOf(corrupt, HuaweiFreebudsSppCodec.packet(0x0108, emptyList()))) {
            assertNull(adapter.receive(frame).handshake)
            assertNull(adapter.snapshot().presentationId)
        }
        adapter.receive(batteryFrame())
        adapter.resetProtocolSession()
        assertNull(adapter.snapshot().presentationId)
        assertEquals(HandshakeResult.Ready, adapter.receive(batteryFrame()).handshake)
        assertEquals(HuaweiMiLinkPresentationIds.FREECLIP_2, adapter.snapshot().presentationId)
        val first = HuaweiFreeClipAdapter()
        first.receive(batteryFrame())
        assertNull(first.snapshot().presentationId)
        assertFalse(first.runtimeState().battery.independentEars)
        assertEquals(HeadsetArtwork.EARBUDS, first.snapshot().artwork)
    }

    @Test
    fun nearNamesNativeAndShadowDevicesStayOutOfTheExactProfile() {
        listOf(identity("FreeClip 2 Pro"), identity("LE-HUAWEI FreeClip 2"),
            identity("FreeClip 2").copy(nativeSystemEarbud = true),
            identity("FreeClip 2").copy(standardHeadset = false)).forEach {
            assertFalse(adapter.matches(it))
        }
    }

    @Test
    fun provisionalReadingWaitsOnlyUntilReportOrDeadlineForThisModel() {
        val initial = adapter.snapshot()
        assertEquals(4000L, initial.componentBatteryGraceMs(0))
        assertEquals(1L, initial.componentBatteryGraceMs(3999))
        assertEquals(0L, initial.componentBatteryGraceMs(4000))
        assertEquals(0L, initial.componentBatteryGraceMs(-1))
        assertEquals(0L, initial.standardIntegrationProjection().componentBatteryGraceMs(100))
        assertEquals(0L, HuaweiFreeClipAdapter().snapshot().componentBatteryGraceMs(100))
        adapter.receive(batteryFrame())
        assertEquals(0L, adapter.snapshot().componentBatteryGraceMs(100))
    }

    private fun batteryFrame(): ByteArray = HuaweiFreebudsSppCodec.packet(
        0x0108,
        listOf(
            1 to byteArrayOf(0x40),
            2 to byteArrayOf(0x10, 0x20, 0x30),
            3 to byteArrayOf(0x00, 0x01, 0x00),
        ),
    )

    private fun identity(name: String): EarbudIdentity = EarbudIdentity(
        deviceName = name,
        standardHeadset = true,
    )
}
