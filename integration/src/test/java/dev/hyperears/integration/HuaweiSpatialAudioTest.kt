package dev.hyperears.integration

import dev.hyperears.protocol.huawei.HuaweiFreebudsSppCodec
import org.junit.Assert.*
import org.junit.Test

class HuaweiSpatialAudioTest {
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val query = bytes("5a000a002bb4010118020003009b3f")
    private val battery = HuaweiFreebudsSppCodec.packet(0x0108, listOf(2 to byteArrayOf(95, 94, 70)))
    // Same channel 1 responses on FreeClip 2 and FreeBuds Pro 5. Order deliberately differs from UI.
    private val reports = mapOf(
        HuaweiSpatialMode.OFF to bytes("5a000c002bb4010118020100030100d72a"),
        HuaweiSpatialMode.FIXED to bytes("5a000c002bb40101180201020301003a42"),
        HuaweiSpatialMode.TRACKING to bytes("5a000c002bb4010118020101030100a19e"),
    )
    private val writes = mapOf(
        HuaweiSpatialMode.OFF to bytes("5a0009002bb401011802010060ed"),
        HuaweiSpatialMode.FIXED to bytes("5a0009002bb401011802010240af"),
        HuaweiSpatialMode.TRACKING to bytes("5a0009002bb401011802010170cc"),
    )
    private fun models() = listOf(HuaweiFreeClip2Adapter(), HuaweiFreeBudsPro5Adapter())
    private fun EarbudAdapter.mode() = runtimeState().features.get<HuaweiSpatialState>()?.mode

    @Test
    fun confirmedModeAndBatteryAreBothRequiredInEachSession() {
        val request = SetHuaweiSpatialMode(HuaweiSpatialMode.TRACKING)
        for (adapter in models()) {
            assertArrayEquals(query, adapter.beginHandshake().commands.last())
            assertArrayEquals(query, adapter.queryState(HuaweiSpatialState.FEATURE_ID).single())
            assertNull(adapter.receive(reports.getValue(HuaweiSpatialMode.OFF)).handshake)
            assertFalse(adapter.executeControl(request).accepted)
            adapter.receive(battery)
            assertTrue(adapter.supportsControl(request))
            adapter.resetProtocolSession()
            assertNull(adapter.mode())
            adapter.receive(battery)
            assertFalse(adapter.supportsControl(request))
        }
    }

    @Test
    fun roundTripEveryModeWithoutTreatingAnEchoAsAReport() {
        for (adapter in models()) {
            adapter.receive(battery + reports.getValue(HuaweiSpatialMode.TRACKING))
            for ((mode, report) in reports) {
                val previous = adapter.mode()
                val request = SetHuaweiSpatialMode(mode)
                assertEquals(request, ControlRequestTransport.decode(ControlRequestTransport.encode(request)))
                val result = adapter.executeControl(request)
                assertTrue(result.accepted)
                assertArrayEquals(writes.getValue(mode), result.commands.single())
                assertArrayEquals(query, result.readback.single())
                adapter.receive(result.commands.single() + report.copyOfRange(0, 7))
                assertEquals(previous, adapter.mode())
                adapter.receive(report.copyOfRange(7, report.size))
                assertEquals(mode, adapter.mode())
                assertFalse(adapter.supportsControl(request))
                val snapshot = adapter.runtimeState().features
                assertEquals(snapshot, FeatureStateTransport.decode(FeatureStateTransport.encode(snapshot)))
                assertFalse(adapter.effectiveCapabilities().noiseControl)
            }
        }
    }

    @Test
    fun invalidWrongFeatureAndPartialPacketsNeverGrantControl() {
        val adapter = HuaweiFreeBudsPro5Adapter()
        adapter.receive(battery)
        fun frame(id: Int, mode: Int, scene: ByteArray = byteArrayOf(1)) =
            HuaweiFreebudsSppCodec.packet(0x2BB4, listOf(
                1 to byteArrayOf(id.toByte()), 2 to byteArrayOf(mode.toByte()), 3 to scene,
            ))
        for (bad in listOf(query, frame(23, 1), frame(24, 3), frame(24, 1, byteArrayOf()),
            frame(24, 1).also { it[11] = 0 }, writes.getValue(HuaweiSpatialMode.FIXED))) {
            adapter.receive(bad)
            assertNull(adapter.mode())
        }
        adapter.receive(frame(24, 2))
        assertEquals(HuaweiSpatialMode.FIXED, adapter.mode())
    }

    @Test
    fun switchingSpatialModesDoesNotChangePro5NoiseControls() {
        val adapter = HuaweiFreeBudsPro5Adapter()
        val anc = bytes("5a000a002b2a010203010201052025")
        adapter.receive(battery + anc + reports.getValue(HuaweiSpatialMode.FIXED))
        assertTrue(adapter.executeControl(SetHuaweiSpatialMode(HuaweiSpatialMode.TRACKING)).accepted)
        adapter.receive(reports.getValue(HuaweiSpatialMode.TRACKING))
        assertEquals(FreeBudsPro5Level.SMART, adapter.runtimeState().features.get<FreeBudsPro5AncState>()?.level)
        assertTrue(adapter.executeControl(SetFreeBudsPro5Level(FreeBudsPro5Level.LIGHT)).accepted)
        adapter.receive(bytes("5a000a002b2a01020000020105b843"))
        assertEquals(HuaweiSpatialMode.TRACKING, adapter.mode())
    }

    @Test
    fun noFamilyOrEarlierModelGetsTheNewProtocol() {
        for (adapter in listOf(HuaweiFreeClipAdapter(), HuaweiFreebudsFamilyAdapter(), HuaweiFreeBuds4Adapter())) {
            assertFalse(adapter.beginHandshake().commands.any { it.contentEquals(query) })
            adapter.receive(battery + reports.getValue(HuaweiSpatialMode.OFF))
            assertNull(adapter.mode())
            assertTrue(adapter.queryState(HuaweiSpatialState.FEATURE_ID).isEmpty())
            assertFalse(adapter.supportsControl(SetHuaweiSpatialMode(HuaweiSpatialMode.FIXED)))
        }
    }
}
