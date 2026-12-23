package dev.hyperears.hook

import dev.hyperears.integration.*
import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.*
import org.junit.Test

class HuaweiSpatialControlTest {
    private var reported: HuaweiSpatialMode? = HuaweiSpatialMode.OFF
    private var phone = false
    private var eligible = true
    private val writes = mutableListOf<SetHuaweiSpatialMode>()
    private val control = HuaweiSpatialControl({ reported }, { eligible }, { phone }, { phone = false; true }, writes::add)

    @Test
    fun waitForConfirmationAndHandleTimeoutOrRouteChange() {
        assertTrue(control.select(SpatialMode.TRACKING))
        assertEquals(SpatialMode.OFF, control.status()?.mode)
        assertTrue(control.status()!!.pending)
        assertFalse(control.select(SpatialMode.IMMERSIVE))
        control.cancelWait()
        assertEquals(SpatialMode.OFF, control.status()?.mode)
        assertTrue(control.select(SpatialMode.IMMERSIVE))
        reported = HuaweiSpatialMode.FIXED
        assertFalse(control.status()!!.pending)
        assertEquals(SpatialMode.IMMERSIVE, control.status()?.mode)
        eligible = false
        assertFalse(control.select(SpatialMode.OFF))
        eligible = true
        reported = null
        assertFalse(control.select(SpatialMode.TRACKING))
        assertEquals(listOf(HuaweiSpatialMode.TRACKING, HuaweiSpatialMode.FIXED), writes.map { it.mode })
    }

    @Test
    fun phoneEffectMustBeExplicitlyDisabledBeforeActivatingHeadsetRendering() {
        phone = true
        assertFalse(control.select(SpatialMode.TRACKING))
        assertTrue(phone)
        assertTrue(control.select(SpatialMode.OFF))
        assertFalse(phone)
        assertTrue(writes.isEmpty())
        assertTrue(control.select(SpatialMode.TRACKING))
        reported = HuaweiSpatialMode.TRACKING
        assertEquals(SpatialMode.TRACKING, control.status()?.mode)
        assertFalse(control.status()!!.pending)
    }

    @Test
    fun onlyTheBoundConfirmedHeadsetWithModuleOwnershipMaySwitch() {
        val address = "02:00:00:00:00:01"
        val live = DeviceLifecycle(
            SystemProfileState.CONNECTED, PrivateTransportState.CONNECTED, ProtocolHandshakeState.CONFIRMED,
        )
        for (name in listOf("FreeClip 2", "FreeBuds Pro 5")) {
            val adapter = requireNotNull(EarbudAdapterRegistry.resolve(
                EarbudIdentity(deviceName = name, standardHeadset = true),
            ))
            adapter.receive(HuaweiFreebudsSppCodec.packet(0x0108, listOf(2 to byteArrayOf(92, 87, 56))))
            val model = adapter.snapshot()
            val pending = EarbudState(address = address, lifecycle = live, adapter = model)
            assertNull(pending.huaweiSpatialFor(address))
            val state = pending.withFeature(HuaweiSpatialState(HuaweiSpatialMode.TRACKING))
            assertEquals(HuaweiSpatialMode.TRACKING, state.huaweiSpatialFor(address))
            assertNull(state.huaweiSpatialFor("02:00:00:00:00:02"))
            assertNull(state.copy(adapter = model.standardIntegrationProjection()).huaweiSpatialFor(address))
            assertNull(state.copy(lifecycle = live.copy(
                controlOwnership = ControlOwnership.EXTERNAL_APP, externalControlApp = model.controlApps.first(),
            )).huaweiSpatialFor(address))
        }
    }
}
