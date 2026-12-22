package dev.hyperears.hook

import dev.hyperears.integration.*
import org.junit.Assert.*
import org.junit.Test

class MiLinkNearbyBatteryTest {
    private fun session(name: String, address: String, id: MiLinkCardPresentationId, battery: EarbudBattery) =
        EarbudState(
            address = address,
            deviceName = name,
            lifecycle = DeviceLifecycle(
                systemProfile = SystemProfileState.CONNECTED,
                protocolHandshake = ProtocolHandshakeState.CONFIRMED,
            ),
            adapter = requireNotNull(EarbudAdapterRegistry.resolve(
                EarbudIdentity(deviceName = name, standardHeadset = true),
            )).snapshot().copy(presentationId = id, batterySource = BatterySource.PRIVATE_PROTOCOL),
        ).withFeature(BatteryFeatureState(battery))

    private val clip = session("FreeClip 2", "02:00:00:00:00:AB", HuaweiMiLinkPresentationIds.FREECLIP_2,
        EarbudBattery(left = BatteryReading(73, false), right = BatteryReading(59, true),
            case = BatteryReading(12, false), overall = BatteryReading(90, false), independentEars = true))
    private val pro = session("FreeBuds Pro 5", "02:00:00:00:00:CD", HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5,
        EarbudBattery(right = BatteryReading(0, false)))
    private val both = listOf(clip, pro)

    @Test
    fun foldedCardFollowsTheProjectedAddressAcrossBothMediaSwitches() {
        val route = MiLinkFoldedCard()
        val a = requireNotNull(clip.address)
        val b = requireNotNull(pro.address)
        for ((primary, secondary) in listOf(a to b, b to a, a to b)) {
            route.onTypeRead(primary, false)
            route.onTypeRead(secondary, true)
            for (states in listOf(both, both.reversed())) {
                assertFalse(route.shouldRestore("nearby", "headset", primary, null, states) { false })
                assertTrue(route.shouldRestore("nearby", "headset", secondary, null, states) { false })
                assertFalse(route.shouldRestore("nearby", "headset", secondary, null, states) { true })
            }
        }
    }

    @Test
    fun foldedCardIgnoresUnprojectedStaleAmbiguousOrUnrelatedRequests() {
        val route = MiLinkFoldedCard()
        val b = requireNotNull(pro.address)
        fun restore(
            id: String? = b, mac: String? = null, category: String = "nearby",
            type: String = "headset", states: List<EarbudState> = both,
        ) = route.shouldRestore(category, type, id, mac, states) { false }
        assertFalse(restore())
        route.onTypeRead(b.replace(":", "").lowercase(), true)
        assertTrue(restore())
        assertFalse(restore(mac = clip.address))
        assertFalse(restore(id = null, mac = b))
        assertFalse(restore(id = pro.deviceName, mac = b))
        assertFalse(restore(type = "third_headset"))
        assertFalse(restore(category = "mijia"))
        assertFalse(restore(states = both + pro))
        assertFalse(restore(states = listOf(clip)))
        assertFalse(restore(states = listOf(pro.copy(lifecycle = DeviceLifecycle()))))
        route.forget(b)
        assertFalse(restore())
        route.onTypeRead(b, true)
        route.clear()
        assertFalse(restore())
    }

    @Test
    fun twoAddressesInEitherOrderKeepTheirOwnLevelsAndFlags() {
        for (states in listOf(both, both.reversed())) {
            val a = states.batteryForRow("nearby", "third_headset", null, "0200000000ab")
            val b = states.batteryForRow("nearby", "third_headset", pro.address, null)
            assertEquals(listOf(12, 73, 59, 0, 0, 1), a?.levels)
            assertEquals(BatteryReading(59, true), a?.reading)
            assertEquals(listOf(-1, -1, 0, 0, 0, 0), b?.levels)
            assertEquals(BatteryReading(0, false), b?.reading)
        }
    }

    @Test
    fun neverTakeOverNativeUnrelatedAmbiguousOrRecycledRows() {
        assertNull(both.batteryForRow("nearby", "headset", null, clip.address))
        assertNull(both.batteryForRow("other", "third_headset", null, clip.address))
        assertNull(both.batteryForRow("nearby", "third_headset", null, clip.deviceName))
        assertNull(both.batteryForRow("nearby", "third_headset", pro.address, clip.address))
        assertNull(listOf(pro).batteryForRow("nearby", "third_headset", null, clip.address))
        assertNull((both + clip).batteryForRow("nearby", "third_headset", null, clip.address))
    }

    @Test
    fun missingEarsDisconnectedAndUnconfirmedSessionsStayWithHost() {
        val model = requireNotNull(clip.adapter)
        val previous = clip.copy(lifecycle = DeviceLifecycle())
        val upcoming = clip.copy(lifecycle = clip.lifecycle.copy(protocolHandshake = ProtocolHandshakeState.PENDING))
        for (state in listOf(
            previous, upcoming, clip.copy(adapter = model.copy(presentationId = null)),
            clip.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH)),
            clip.copy(adapter = model.copy(batterySource = BatterySource.SYSTEM_AGGREGATE)),
            clip.withFeature(BatteryFeatureState(EarbudBattery(case = BatteryReading(100, true)))),
        )) assertNull(state.nearbyBattery())
        val fresh = clip.withFeature(BatteryFeatureState(EarbudBattery(left = BatteryReading(37, false))))
        assertEquals(37, listOf(pro, fresh).batteryForRow("nearby", "third_headset", null, clip.address)?.reading?.percent)
    }
}
