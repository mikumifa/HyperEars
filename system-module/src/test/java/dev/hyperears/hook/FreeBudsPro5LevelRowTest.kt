package dev.hyperears.hook

import dev.hyperears.integration.*
import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FreeBudsPro5LevelRowTest {
    private val address = "02:00:00:00:00:01"
    private val live = DeviceLifecycle(
        SystemProfileState.CONNECTED, PrivateTransportState.CONNECTED, ProtocolHandshakeState.CONFIRMED,
    )

    @Test
    fun onlyNewReportsChangeTheTitleAction() {
        assertEquals(LevelChange.NONE, levelChange(null, null))
        for (level in FreeBudsPro5Level.entries) {
            assertEquals(LevelChange.SHOW, levelChange(null, level))
            assertEquals(LevelChange.NONE, levelChange(level, level))
            assertEquals(LevelChange.HIDE, levelChange(level, null))
            for (other in FreeBudsPro5Level.entries.filterNot { it == level }) {
                assertEquals(LevelChange.UPDATE, levelChange(level, other))
            }
        }
    }

    @Test
    fun menuLabelsFollowTheConfirmedProtocolLevel() {
        val labels = FreeBudsPro5Level.entries.map { it.wire to it.label(HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5) }
        assertEquals(listOf(3 to "智慧双擎", 1 to "轻度", 0 to "均衡", 2 to "深度"), labels)
    }

    @Test
    fun selectorRequiresConfirmedPro5AncAtTheBoundAddress() {
        val adapter = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = "FreeBuds Pro 5", standardHeadset = true),
        ))
        adapter.receive(HuaweiFreebudsSppCodec.packet(0x0108, listOf(2 to byteArrayOf(100, 93, 71))))
        val pending = EarbudState(address = address, lifecycle = live, adapter = adapter.snapshot())
        assertNull(pending.huaweiLevelFor(address, HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5))
        adapter.receive(HuaweiFreebudsSppCodec.packet(0x2B2A, listOf(1 to byteArrayOf(3, 1))))
        val model = adapter.snapshot()
        val state = pending.copy(adapter = model, features = adapter.runtimeState().features)
        assertEquals(FreeBudsPro5Level.SMART, state.huaweiLevelFor(address, HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5))
        for (other in listOf(
            state.copy(address = "02:00:00:00:00:02"),
            state.copy(lifecycle = DeviceLifecycle()),
            state.copy(lifecycle = live.copy(protocolHandshake = ProtocolHandshakeState.PENDING)),
            state.copy(lifecycle = live.copy(privateTransport = PrivateTransportState.RECOVERING)),
            state.copy(lifecycle = live.copy(
                controlOwnership = ControlOwnership.EXTERNAL_APP, externalControlApp = model.controlApps.first(),
            )),
            state.copy(adapter = model.standardIntegrationProjection()),
            state.copy(adapter = model.copy(presentationId = HuaweiMiLinkPresentationIds.FREECLIP_2)),
            state.copy(adapter = model.copy(id = "huawei-freebuds-family")),
            state.withFeature(NoiseModeFeatureState(NoiseMode.OFF)),
            state.withFeature(NoiseModeFeatureState(NoiseMode.TRANSPARENCY)),
            state.withFeature(FreeBudsPro5AncState(null)),
        )) assertNull(other.huaweiLevelFor(address, HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5))
    }
}
