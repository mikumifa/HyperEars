package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.*
import org.junit.Test

class HuaweiFreeLacePro2AdapterTest {
    private val adapter = HuaweiFreeLacePro2Adapter()
    private val id = EarbudIdentity(deviceName = "HUAWEI FreeLace Pro 2", standardHeadset = true)

    private fun frame(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun packet(cmd: Int, vararg params: Pair<Int, ByteArray>) =
        HuaweiFreebudsSppCodec.packet(cmd, params.toList())
    private fun report(level: Int, mode: Int = 1) =
        packet(0x2B2A, 1 to byteArrayOf(level.toByte(), mode.toByte()))
    private fun current() = adapter.runtimeState().features.get<FreeLacePro2AncState>()?.level
    // Complete Channel 1 responses, including the misleading 46/100/0 tuple.
    private val battery = frame("5a001800010801012e02032e640003030000000402140a05020101633d")
    private val ack = frame("5a0006002b040201003171")

    @Test
    fun exactAliasesWithoutClaimingTheOriginalProOrLe() {
        for (name in listOf(id.deviceName, "FreeLace Pro2", "HUAWEI FreeLace Pro 2")) {
            assertTrue(EarbudAdapterRegistry.resolve(id.copy(deviceName = name)) is HuaweiFreeLacePro2Adapter)
        }
        for (name in listOf("FreeLace Pro", "HUAWEI FreeLace Pro 2i", "FreeLace", "FreeLace Pro 20")) {
            assertTrue(EarbudAdapterRegistry.resolve(id.copy(deviceName = name)) is HuaweiFreebudsFamilyAdapter)
        }
        assertFalse(adapter.matches(id.copy(nativeSystemEarbud = true)))
        assertFalse(adapter.matches(id.copy(standardHeadset = false)))
        assertFalse(adapter.matches(id.copy(deviceName = "LE-HUAWEI FreeLace Pro 2")))
    }

    @Test
    fun onlyValidWholeBatteryOpensTheCardAndNeverEnablesNoiseOrTracking() {
        assertEquals(1, (adapter.transports.single() as RfcommEndpointSpec.Channel).number)
        val queries = adapter.beginHandshake().commands
        assertEquals(2, queries.size)
        assertArrayEquals(HuaweiFreebudsSppCodec.queryBattery, queries[0])
        assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, queries[1])
        adapter.onSystemBatteryChanged(70)
        assertEquals(0L, adapter.snapshot().componentBatteryGraceMs(0L))
        val parts = 2 to byteArrayOf(33, 34, 75)
        for (bad in listOf(
            ack, battery.copyOf().also { it[it.lastIndex]++ }, packet(0x0108, parts),
            packet(0x0108, 1 to byteArrayOf(101), parts), battery.copyOfRange(0, 5),
        )) assertNull(adapter.receive(bad).handshake)
        assertNull(adapter.snapshot().presentationId)
        assertEquals(HandshakeResult.Ready, adapter.receive(battery.copyOfRange(5, battery.size)).handshake)
        val first = adapter.runtimeState().battery
        assertEquals(BatteryReading(46, false), first.overall)
        assertFalse(first.left.available || first.right.available || first.case.available)
        adapter.receive(packet(0x0127, 1 to byteArrayOf(62), parts, 3 to byteArrayOf(1)))
        val b = adapter.runtimeState().battery
        assertEquals(BatteryReading(62, true), b.overall)
        assertFalse(b.left.available || b.right.available || b.case.available)
        assertEquals(HuaweiMiLinkPresentationIds.FREELACE_PRO_2, adapter.snapshot().presentationId)
        assertFalse(adapter.snapshot().capabilities.noiseControl)
        assertFalse(HuaweiMiLinkPresentationIds.supportsIndependentSpatial(adapter.snapshot()))
        assertFalse(adapter.executeControl(SetHuaweiSpatialMode(HuaweiSpatialMode.TRACKING)).accepted)
    }

    @Test
    fun modesAndDepthsWaitForFreshReportsAcrossIpcAndReconnect() {
        adapter.receive(battery + report(0, 0))
        for ((mode, wire, response) in listOf(
            Triple(NoiseMode.TRANSPARENCY, "02ff", frame("5a0007002b2a010201020642")),
            Triple(NoiseMode.OFF, "0000", frame("5a0007002b2a010200001531")),
            Triple(NoiseMode.ANC, "01ff", frame("5a0007002b2a010203015043")),
        )) {
            val write = adapter.executeControl(StandardControlRequest.SetNoiseMode(mode))
            assertTrue(write.accepted)
            assertArrayEquals(frame("5a0007002b040102$wire"), write.commands.single().copyOf(10))
            assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, write.readback.single())
            adapter.receive(response)
            assertEquals(mode, adapter.runtimeState().noiseMode)
        }
        assertEquals(HuaweiAncDepth.SMART, current())
        assertFalse(adapter.executeControl(SetFreeBudsPro5Level(HuaweiAncDepth.LIGHT)).accepted)
        for ((depth, wire, response) in listOf(
            Triple(HuaweiAncDepth.LIGHT, 1, "5a0007002b2a010201013621"),
            Triple(HuaweiAncDepth.BALANCED, 0, "5a0007002b2a010200010510"),
            Triple(HuaweiAncDepth.DEEP, 2, "5a0007002b2a010202016372"),
            Triple(HuaweiAncDepth.SMART, 3, "5a0007002b2a010203015043"),
        )) {
            val before = current()
            val request = SetFreeLacePro2Level(depth)
            assertEquals(request, ControlRequestTransport.decode(ControlRequestTransport.encode(request)))
            val write = adapter.executeControl(request)
            assertTrue(write.accepted)
            assertArrayEquals(packet(0x2B04, 1 to byteArrayOf(1, wire.toByte())), write.commands.single())
            assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, write.readback.single())
            adapter.receive(ack)
            assertEquals(before, current())
            adapter.receive(frame(response))
            assertEquals(depth, current())
            assertFalse(adapter.executeControl(request).accepted)
            val features = adapter.runtimeState().features
            assertEquals(features, FeatureStateTransport.decode(FeatureStateTransport.encode(features)))
        }
        for (unavailable in listOf(report(2, 2), report(0, 0), report(255), report(4))) {
            adapter.receive(report(3))
            adapter.receive(unavailable)
            assertNull(current())
            assertFalse(adapter.executeControl(SetFreeLacePro2Level(HuaweiAncDepth.LIGHT)).accepted)
        }
        adapter.receive(report(3))
        adapter.resetProtocolSession()
        assertNull(current())
        assertNull(adapter.snapshot().presentationId)
        assertFalse(adapter.snapshot().capabilities.noiseControl)
    }
}
