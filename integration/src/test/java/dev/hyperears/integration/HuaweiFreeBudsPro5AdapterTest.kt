package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.*
import org.junit.Test

class HuaweiFreeBudsPro5AdapterTest {
    private val adapter = HuaweiFreeBudsPro5Adapter()
    private val id = EarbudIdentity(deviceName = "HUAWEI FreeBuds Pro 5", standardHeadset = true)

    // Channel 1 responses from T0023. Keep the extra battery TLVs and complete checksums.
    private fun frame(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val battery = frame("5a001b0001080101640203646448030300000004020a140502000006010af154")
    private val ack = frame("5a0006002b040201003171")
    private val off = frame("5a000a002b2a01020000020105b843")
    private val anc = frame("5a000a002b2a010203010201052025")
    private val ambient = frame("5a000a002b2a0102020202010511a8")

    @Test
    fun selectsOnlyExactClassicModelsBeforeFamilyFallback() {
        for (name in listOf(id.deviceName, "FreeBuds Pro 5", "HUAWEI FreeBuds Pro5")) {
            assertTrue(EarbudAdapterRegistry.resolve(id.copy(deviceName = name)) is HuaweiFreeBudsPro5Adapter)
        }
        assertTrue(EarbudAdapterRegistry.resolve(id.copy(deviceName = "FreeBuds Pro 5i")) is HuaweiFreebudsFamilyAdapter)
        for (other in listOf(id.copy(nativeSystemEarbud = true), id.copy(standardHeadset = false),
            id.copy(deviceName = "LE-HUAWEI FreeBuds Pro 5"), id.copy(deviceName = "FreeBuds Pro 3"),
            id.copy(deviceName = "FreeBuds 5"), id.copy(deviceName = "FreeClip 2"))) {
            assertFalse(adapter.matches(other))
        }
        assertEquals(1, (adapter.transports.single() as RfcommEndpointSpec.Channel).number)
    }

    @Test
    fun rejectsCorruptionAndAckAndDoesNotInferModesFromBattery() {
        assertEquals(4000L, adapter.snapshot().componentBatteryGraceMs(0))
        assertEquals(0L, adapter.snapshot().componentBatteryGraceMs(4000))
        val queries = adapter.beginHandshake().commands
        assertEquals(3, queries.size)
        assertArrayEquals(HuaweiFreebudsSppCodec.querySpatial, queries[2])
        assertArrayEquals(HuaweiFreebudsSppCodec.queryBattery, queries[0])
        assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, queries[1])
        assertNull(adapter.receive(battery.copyOf().also { it[it.lastIndex] = 0 }).handshake)
        assertNull(adapter.receive(ack).handshake)
        assertNull(adapter.snapshot().presentationId)
        assertNull(adapter.receive(battery.copyOfRange(0, 8)).handshake)
        assertEquals(HandshakeResult.Ready, adapter.receive(battery.copyOfRange(8, battery.size)).handshake)
        val b = adapter.runtimeState().battery
        assertEquals(listOf(100, 100, 72), listOf(b.left.percent, b.right.percent, b.case.percent))
        assertFalse(b.displayAggregate)
        assertEquals(HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5, adapter.snapshot().presentationId)
        assertTrue(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot()))
        assertFalse(adapter.snapshot().capabilities.noiseControl)
        assertFalse(adapter.executeControl(StandardControlRequest.SetNoiseMode(NoiseMode.ANC)).accepted)
    }

    @Test
    fun modeWritesPreserveLevelAndUseConfirmedReadback() {
        adapter.receive(off)
        assertNull(adapter.snapshot().presentationId)
        assertEquals(NoiseMode.OFF, adapter.runtimeState().noiseMode)
        for ((mode, wire, response) in listOf(
            Triple(NoiseMode.ANC, "01ff", anc),
            Triple(NoiseMode.TRANSPARENCY, "02ff", ambient),
            Triple(NoiseMode.OFF, "0000", off),
        )) {
            val previous = adapter.runtimeState().noiseMode
            val write = adapter.executeControl(StandardControlRequest.SetNoiseMode(mode))
            assertTrue(write.accepted)
            assertArrayEquals(frame("5a0007002b040102$wire"), write.commands.single().copyOf(10))
            assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, write.readback.single())
            adapter.receive(ack)
            assertEquals(previous, adapter.runtimeState().noiseMode)
            adapter.receive(response)
            assertEquals(mode, adapter.runtimeState().noiseMode)
        }
        assertFalse(adapter.executeControl(StandardControlRequest.SetNoiseMode(NoiseMode.WIND)).accepted)
    }

    private fun report(level: Int) = HuaweiFreebudsSppCodec.packet(
        0x2B2A, listOf(1 to byteArrayOf(level.toByte(), 1), 2 to byteArrayOf(5)),
    )

    private fun current() = adapter.runtimeState().features.get<FreeBudsPro5AncState>()?.level

    @Test
    fun allFourLevelsUseTheVendorOrderAndRequireAnAuthoritativeReport() {
        val states = listOf(FreeBudsPro5Level.LIGHT, FreeBudsPro5Level.BALANCED,
            FreeBudsPro5Level.DEEP, FreeBudsPro5Level.SMART)
        adapter.receive(battery + anc)
        assertEquals(FreeBudsPro5Level.SMART, current())
        for ((level, byte) in states.zip(listOf(1, 0, 2, 3))) {
            val before = current()
            val request = SetFreeBudsPro5Level(level)
            assertEquals(request, ControlRequestTransport.decode(ControlRequestTransport.encode(request)))
            val result = adapter.executeControl(request)
            assertTrue(result.accepted)
            assertArrayEquals(HuaweiFreebudsSppCodec.packet(0x2B04,
                listOf(1 to byteArrayOf(1, byte.toByte()))), result.commands.single())
            assertArrayEquals(HuaweiFreebudsSppCodec.queryNoiseState, result.readback.single())
            assertEquals(before, current())
            adapter.receive(ack)
            adapter.receive(report(byte).also { it[0] = 0 })
            assertEquals(before, current())
            adapter.receive(report(byte))
            assertEquals(level, current())
            assertFalse(adapter.executeControl(request).accepted)
            val features = adapter.runtimeState().features
            assertEquals(features, FeatureStateTransport.decode(FeatureStateTransport.encode(features)))
        }
    }

    @Test
    fun unchangedReportAfterChargingCaseAckDoesNotMoveSelection() {
        adapter.receive(frame("5a001b0001080101640203646447030301010004020a140502010106010ae60d") + anc)
        assertTrue(adapter.executeControl(SetFreeBudsPro5Level(FreeBudsPro5Level.LIGHT)).accepted)
        adapter.receive(ack + anc)
        assertEquals(FreeBudsPro5Level.SMART, current())
        adapter.receive(frame("5a000a002b2a01020200020105fcc0"))
        assertNull(current())
    }

    @Test
    fun neverAppliesPreviousLevelsToTransparencyUnknownReportsOrAnotherSession() {
        val request = SetFreeBudsPro5Level(FreeBudsPro5Level.DEEP)
        assertFalse(adapter.executeControl(request).accepted)
        for (invalid in listOf(ambient, off, report(0xff), report(4))) {
            adapter.receive(anc)
            assertTrue(adapter.supportsControl(request))
            adapter.receive(invalid)
            assertNull(current())
            assertFalse(adapter.executeControl(request).accepted)
        }
        adapter.receive(anc)
        assertFalse(adapter.supportsControl(HuaweiControlRequest.SetAncLevel(HuaweiAncLevel.ULTRA)))
        adapter.resetProtocolSession()
        assertNull(current())
        assertFalse(adapter.supportsControl(request))
        for (other in listOf(HuaweiFreebudsPro3Adapter(), HuaweiFreebudsFamilyAdapter(), HuaweiFreeClip2Adapter())) {
            other.receive(battery + anc)
            assertNull(other.runtimeState().features.get<FreeBudsPro5AncState>())
            assertFalse(other.supportsControl(request))
        }
    }

    @Test
    fun reconnectRequiresFreshEvidenceForEachCapability() {
        adapter.receive(battery + anc)
        assertTrue(adapter.snapshot().capabilities.noiseControl)
        adapter.resetProtocolSession()
        adapter.onSystemBatteryChanged(81)
        assertNull(adapter.snapshot().presentationId)
        assertNull(adapter.runtimeState().noiseMode)
        assertNull(adapter.runtimeState().battery.case.percent)
        assertEquals(81, adapter.runtimeState().battery.overall.percent)
        assertFalse(adapter.snapshot().capabilities.noiseControl)
        assertFalse(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot()))
        adapter.receive(battery)
        assertTrue(HuaweiMiLinkPresentationIds.supportsMediaShortcut(adapter.snapshot()))
        assertFalse(adapter.snapshot().capabilities.noiseControl)
    }
}
