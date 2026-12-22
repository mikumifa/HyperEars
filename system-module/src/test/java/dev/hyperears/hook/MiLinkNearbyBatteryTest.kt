package dev.hyperears.hook

import android.database.Cursor
import dev.hyperears.integration.*
import java.lang.reflect.Proxy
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

    // MatrixCursor itself is an Android stub in JVM tests. Exercise the same forward scan and
    // verify that the caller's cursor position survives both normal and early returns.
    private fun exported(first: EarbudState, second: EarbudState, pinned: Boolean = false): Cursor {
        val columns = listOf("category", "deviceType", "id", "pinTime", "priority")
        val rows = listOf(
            listOf("nearby", "headset", first.address, if (pinned) 123L else null, 0),
            listOf("nearby", "watch", "unrelated", null, 1),
            listOf("nearby", "third_headset", second.address, null, 2),
        )
        var pos = -1
        return Proxy.newProxyInstance(Cursor::class.java.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            fun value() = rows[pos][args[0] as Int]
            when (method.name) {
                "getColumnIndex" -> columns.indexOf(args[0])
                "getPosition" -> pos
                "moveToPosition" -> { pos = args[0] as Int; pos in rows.indices }
                "moveToNext" -> ++pos in rows.indices
                "getString" -> value() as String?
                "getLong" -> value() as Long? ?: 0L
                "getInt" -> value() as Int
                "isNull" -> value() == null
                else -> error(method.name)
            }
        } as Cursor
    }

    @Test
    fun foldedOrderSurvivesRouteChangesWithoutMovingOtherRows() {
        val order = MiLinkFoldedOrder()
        val initial = exported(clip, pro)
        assertEquals(mapOf(0 to 0, 2 to 2), order.project(initial, both))
        assertEquals(-1, initial.position)
        val reversed = exported(pro, clip)
        reversed.moveToPosition(1)
        assertEquals(mapOf(0 to 2, 2 to 0), order.project(reversed, both.reversed()))
        assertEquals(1, reversed.position)
        assertEquals(mapOf(0 to 0, 2 to 2), order.project(initial, both))
        order.clear(clip.address)
        assertEquals(mapOf(0 to 0, 2 to 2), order.project(reversed, both))
    }

    @Test
    fun pinSingleDeviceAndDuplicateAddressDoNotClaimSlots() {
        val order = MiLinkFoldedOrder()
        val pinned = exported(clip, pro, pinned = true)
        assertTrue(order.project(pinned, both).isEmpty())
        assertEquals(-1, pinned.position)
        assertTrue(order.project(exported(clip, pro), listOf(clip)).isEmpty())
        assertTrue(order.project(exported(clip, clip), both).isEmpty())
        assertEquals(mapOf(0 to 0, 2 to 2), order.project(exported(pro, clip), both))
    }
}
