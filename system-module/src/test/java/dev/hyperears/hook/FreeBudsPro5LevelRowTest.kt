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
    fun selectorRequiresConfirmedPro5AncAtTheBoundAddress() {
        val adapter = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = "FreeBuds Pro 5", standardHeadset = true),
        ))
        adapter.receive(HuaweiFreebudsSppCodec.packet(0x0108, listOf(2 to byteArrayOf(100, 93, 71))))
        val pending = EarbudState(address = address, lifecycle = live, adapter = adapter.snapshot())
        assertNull(pending.pro5LevelFor(address))
        adapter.receive(HuaweiFreebudsSppCodec.packet(0x2B2A, listOf(1 to byteArrayOf(3, 1))))
        val model = adapter.snapshot()
        val state = pending.copy(adapter = model, features = adapter.runtimeState().features)
        assertEquals(FreeBudsPro5Level.SMART, state.pro5LevelFor(address))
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
            state.withFeature(NoiseModeFeatureState(NoiseMode.TRANSPARENCY)),
            state.withFeature(FreeBudsPro5AncState(null)),
        )) assertNull(other.pro5LevelFor(address))
    }
}
