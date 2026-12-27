package dev.hyperears.hook

import dev.hyperears.integration.*
import dev.hyperears.presentation.NativeHeadsetProjection
import dev.hyperears.presentation.SettingsArtwork
import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.*
import org.junit.Test

class FreeLacePro2PresentationTest {
    private val address = "02:00:00:00:00:04"
    private val card = HuaweiMiLinkPresentationIds.FREELACE_PRO_2
    private val live = DeviceLifecycle(
        SystemProfileState.CONNECTED, PrivateTransportState.CONNECTED, ProtocolHandshakeState.CONFIRMED,
    )
    private val adapter = requireNotNull(EarbudAdapterRegistry.resolve(
        EarbudIdentity(deviceName = "HUAWEI FreeLace Pro 2", standardHeadset = true),
    ))

    private fun state() = EarbudState(
        address = address, lifecycle = live, adapter = adapter.snapshot(), features = adapter.runtimeState().features,
    )

    private fun report(percent: Int) {
        adapter.receive(HuaweiFreebudsSppCodec.packet(
            0x0108, listOf(1 to byteArrayOf(percent.toByte()), 3 to byteArrayOf(1)),
        ))
    }

    @Test
    fun singleIconOneLivePercentageAndOneVideoSlot() {
        adapter.onSystemBatteryChanged(80)
        assertNull(SettingsArtwork.levels(state()))
        assertNull(state().nearbyBattery())
        report(73)
        val current = state()
        val model = adapter.snapshot()
        assertEquals(HeadsetFormFactor.NECKBAND, model.formFactor)
        assertEquals(MiLinkCarrierIdentity.HEADPHONES_DEVICE_ID, MiLinkCarrierIdentity.deviceId(model))
        assertSame(FreeLacePro2CardAdapter, MiLinkCardAdapterRegistry.resolve(card))
        assertTrue(model.supportsMediaShortcut())
        assertEquals("headset_huawei_freelace_pro_2", current.modelArtwork()?.value)
        assertTrue(java.io.File("src/main/res/drawable-nodpi/headset_huawei_freelace_pro_2.png").isFile)
        assertEquals(MediaTarget.AVAILABLE, mediaTarget(address, current) { listOf("02:00:00:00:00:02") })
        assertEquals(MediaTarget.CURRENT, mediaTarget(address, current) { listOf(address) })
        assertEquals(MediaTarget.UNAVAILABLE, mediaTarget("02:00:00:00:00:02", current) { listOf(address) })
        val native = requireNotNull(NativeHeadsetProjection.from(current))
        assertTrue(native.singleBattery)
        assertTrue(native.canShowConnectionHint)
        assertEquals(73, native.left.percent)
        assertFalse(native.right.available || native.chargingCase.available)
        assertNull(native.artwork.chargingCase)
        assertEquals("headset_huawei_freelace_pro_2_connect", native.videoForSlot("single_battery_head"))
        assertNull(native.videoForSlot("earphone_left_inear"))
        assertEquals(listOf(-1, -1, 73, 0, 0, 1), current.nearbyBattery()?.levels)
        val main = "content://dev.hyperears.art/model/freelacepro2.png"
        assertEquals(main, SettingsArtwork.query(current, 5) { it == main })
        assertNull(SettingsArtwork.query(current, 5) { false })
        for (key in 6..12) assertNull(SettingsArtwork.value(current, key))
        assertEquals(73, SettingsArtwork.levels(current)?.summary)
        report(72)
        assertEquals(72, SettingsArtwork.levels(state())?.summary)
        assertEquals(72, state().nearbyBattery()?.reading?.percent)
        adapter.resetProtocolSession()
        assertNull(SettingsArtwork.levels(state()))
        assertNull(state().nearbyBattery())
    }

    @Test
    fun onlyLiveNeckbandControlsAndNoTwsIndependentSpatial() {
        report(68)
        assertFalse(FreeLacePro2CardAdapter.supports(state(), address, NoiseMode.ANC))
        adapter.receive(HuaweiFreebudsSppCodec.packet(0x2B2A, listOf(1 to byteArrayOf(3, 1))))
        val current = state()
        assertTrue(FreeLacePro2CardAdapter.supports(current, address, NoiseMode.ANC))
        assertFalse(FreeBudsPro5CardAdapter.supports(current, address, NoiseMode.ANC))
        assertEquals(HuaweiAncDepth.SMART, current.huaweiLevelFor(address, card))
        assertEquals(listOf("智慧动态", "轻度", "均衡", "深度"), HuaweiAncDepth.entries.map { it.label(card) })
        assertNull(current.huaweiLevelFor(address, HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5))
        assertNull(current.withFeature(HuaweiSpatialState(HuaweiSpatialMode.TRACKING)).huaweiSpatialFor(address))
        for (invalid in listOf(
            current.copy(address = "02:00:00:00:00:02"),
            current.copy(lifecycle = live.copy(privateTransport = PrivateTransportState.RECOVERING)),
            current.copy(lifecycle = live.copy(protocolHandshake = ProtocolHandshakeState.PENDING)),
            current.copy(lifecycle = live.copy(
                controlOwnership = ControlOwnership.EXTERNAL_APP, externalControlApp = adapter.controlApps.first(),
            )),
        )) {
            assertNull(invalid.huaweiLevelFor(address, card))
            assertFalse(FreeLacePro2CardAdapter.supports(invalid, address, NoiseMode.ANC))
        }
    }
}
