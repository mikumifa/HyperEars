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
    private var token: String? = "session-a"
    private var disable: () -> Boolean = { phone = false; true }
    private val control = HuaweiSpatialControl(
        { reported }, { eligible }, { phone }, { disable() }, { token }, writes::add,
    )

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
    fun oneTapDisablesPhoneAndRequestsEitherHeadsetMode() {
        for (mode in listOf(HuaweiSpatialMode.FIXED, HuaweiSpatialMode.TRACKING)) {
            phone = true
            reported = HuaweiSpatialMode.OFF
            assertTrue(control.select(mode.button))
            assertFalse(phone)
            assertEquals(mode, writes.single().mode)
            assertEquals(SpatialMode.OFF, control.status()?.mode)
            reported = mode
            assertFalse(control.status()!!.pending)
            writes.clear()
        }
    }

    @Test
    fun deferredPhoneConfirmationSendsOnceWithoutAnotherTap() {
        phone = true
        disable = { true }
        assertTrue(control.select(SpatialMode.TRACKING))
        assertTrue(control.waitingForPhone)
        assertFalse(control.select(SpatialMode.IMMERSIVE))
        assertTrue(control.advance())
        assertTrue(writes.isEmpty())
        phone = false
        assertTrue(control.status()!!.pending)
        assertTrue(writes.isEmpty())
        assertTrue(control.advance())
        assertFalse(control.waitingForPhone)
        assertFalse(control.advance())
        assertEquals(HuaweiSpatialMode.TRACKING, writes.single().mode)
        reported = HuaweiSpatialMode.TRACKING
        assertFalse(control.status()!!.pending)
    }

    @Test
    fun timeoutOrLostSessionCannotWriteToAnotherOutput() {
        phone = true
        disable = { true }
        for (cancel in listOf<() -> Unit>(
            { control.cancelWait() }, { eligible = false }, { reported = null }, { token = null }, { token = "new" },
        )) {
            token = "session-a"
            reported = HuaweiSpatialMode.OFF
            eligible = true
            phone = true
            assertTrue(control.select(SpatialMode.IMMERSIVE))
            cancel()
            phone = false
            assertFalse(control.advance())
            assertFalse(control.waitingForPhone)
            assertTrue(writes.isEmpty())
        }
    }

    @Test
    fun refusedOrFailedPhoneChangeNeverEnablesHeadset() {
        phone = true
        disable = { false }
        assertFalse(control.select(SpatialMode.TRACKING))
        disable = { error("effect unavailable") }
        assertFalse(control.select(SpatialMode.IMMERSIVE))
        assertFalse(control.status()!!.pending)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun offTurnsOffBothEffectsAndSkipsAnUnnecessaryHeadsetWrite() {
        phone = true
        assertTrue(control.select(SpatialMode.OFF))
        assertFalse(phone)
        assertTrue(writes.isEmpty())
        phone = true
        reported = HuaweiSpatialMode.TRACKING
        assertTrue(control.select(SpatialMode.OFF))
        assertFalse(phone)
        assertEquals(HuaweiSpatialMode.OFF, writes.single().mode)
    }

    @Test
    fun alreadySelectedHeadsetModeOnlyNeedsThePhoneEffectDisabled() {
        phone = true
        reported = HuaweiSpatialMode.FIXED
        assertTrue(control.select(SpatialMode.IMMERSIVE))
        assertFalse(phone)
        assertFalse(control.status()!!.pending)
        assertTrue(writes.isEmpty())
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
