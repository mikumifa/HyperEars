package dev.hyperears.presentation

import dev.hyperears.integration.*
import dev.hyperears.ui.dashboard.DeviceSessionSnapshot
import dev.hyperears.ui.dashboard.DeviceSessionUiProjector
import org.junit.Assert.*
import org.junit.Test

class SettingsArtworkTest {
    private val model = requireNotNull(EarbudAdapterRegistry.resolve(
        EarbudIdentity(deviceName = "FreeClip 2", standardHeadset = true),
    )).snapshot().copy(presentationId = HuaweiMiLinkPresentationIds.FREECLIP_2)
    private val clip = EarbudState(
        adapter = model,
        lifecycle = DeviceLifecycle(
            systemProfile = SystemProfileState.CONNECTED,
            protocolHandshake = ProtocolHandshakeState.CONFIRMED,
        ),
    )

    @Test
    fun pro5OnlyAcceptsItsOwnArtworkAndMatchingGrants() {
        val pro = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = "FreeBuds Pro 5", standardHeadset = true),
        )).snapshot().copy(
            presentationId = HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5,
            batterySource = BatterySource.PRIVATE_PROTOCOL,
        )
        val live = reported(EarbudBattery(
            left = BatteryReading(100, false), right = BatteryReading(99, false), case = BatteryReading(72, false),
        ))
        val current = live.copy(adapter = pro)
        assertEquals(99, SettingsArtwork.levels(current)?.summary)
        val base = "content://dev.hyperears.art/model/freebudspro5"
        val allowed = listOf(".png", "-left.png", "-right.png", "-case.png").map { base + it }
        assertEquals(allowed, listOf(5, 7, 8, 9).map { SettingsArtwork.query(current, it, allowed::contains) })
        assertEquals(listOf("100", "99", "72"), (10..12).map { SettingsArtwork.query(current, it, allowed::contains) })
        assertEquals("true", SettingsArtwork.query(current, 6, allowed::contains))
        val wrong = current.copy(adapter = pro.copy(artwork = model.artwork))
        assertNull(SettingsArtwork.levels(wrong))
        for (key in 5..12) {
            assertNull(SettingsArtwork.query(live, key, allowed::contains))
            assertNull(SettingsArtwork.query(current, key) { it.contains("freeclip2") })
            assertNull(SettingsArtwork.value(wrong, key))
        }
    }

    @Test
    fun mainImageAndGenericHeaderWithoutComponentTelemetry() {
        assertEquals("Default", SettingsArtwork.value(clip, 17))
        assertEquals("content://dev.hyperears.art/model/freeclip2.png", SettingsArtwork.value(clip, 5))
        for (key in 0..32) if (key != 5 && key != 17) assertNull(SettingsArtwork.value(clip, key))
        val other = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = "FreeClip", standardHeadset = true),
        )).snapshot()
        for (state in listOf(
            clip.copy(lifecycle = DeviceLifecycle()),
            clip.copy(lifecycle = clip.lifecycle.copy(protocolHandshake = ProtocolHandshakeState.PENDING)),
            clip.copy(adapter = other),
            clip.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH)),
            clip.copy(adapter = model.copy(presentationId = null)),
            clip.copy(adapter = model.copy(artwork = other.artwork)),
        )) {
            assertNull(SettingsArtwork.value(state, 5))
            assertNull(SettingsArtwork.value(state, 17))
        }
    }

    private fun reported(battery: EarbudBattery) = clip.copy(
        adapter = model.copy(batterySource = BatterySource.PRIVATE_PROTOCOL),
    ).withFeature(BatteryFeatureState(battery))

    @Test
    fun summaryUsesOnlyAvailableEarsEvenWhenOverallOrCaseDisagree() {
        fun summary(l: Int?, r: Int?) = SettingsArtwork.levels(reported(EarbudBattery(
            overall = BatteryReading(100, false),
            left = BatteryReading(l, false), right = BatteryReading(r, false),
            case = BatteryReading(3, false), independentEars = true,
        )))?.summary
        assertEquals(96, summary(97, 96))
        assertEquals(96, summary(96, 97))
        assertEquals(0, summary(0, 90))
        assertEquals(85, summary(85, null))
        assertEquals(73, summary(null, 73))
        assertNull(summary(null, null))
        assertNull(SettingsArtwork.levels(reported(EarbudBattery.fromAggregate(100))))
    }

    @Test
    fun invalidSessionsAndFallbackNeverSupplyPreciseLevels() {
        val live = reported(EarbudBattery(left = BatteryReading(96, false)))
        val adapter = requireNotNull(live.adapter)
        for (state in listOf(
            live.copy(lifecycle = DeviceLifecycle()),
            live.copy(lifecycle = live.lifecycle.copy(protocolHandshake = ProtocolHandshakeState.PENDING)),
            live.copy(lifecycle = live.lifecycle.copy(privateTransport = PrivateTransportState.IDLE)),
            live.copy(lifecycle = live.lifecycle.copy(
                controlOwnership = ControlOwnership.EXTERNAL_APP,
                externalControlApp = ControlAppSpec("test.vendor", "Vendor"),
            )),
            live.copy(adapter = adapter.copy(resolution = AdapterResolution.FAMILY_MATCH)),
            live.copy(adapter = adapter.copy(batterySource = BatterySource.SYSTEM_AGGREGATE)),
        )) assertNull(SettingsArtwork.levels(state))
    }

    @Test
    fun refreshTracksEachVisibleComponentEvenIfTheMinimumIsUnchanged() {
        fun levels(l: Int, box: Int, rev: Long = 1) = SettingsArtwork.levels(reported(EarbudBattery(
            left = BatteryReading(l, false), right = BatteryReading(90, false), case = BatteryReading(box, true),
        )).copy(revision = rev))
        val before = levels(97, 68)
        assertEquals(before, levels(97, 68, 2))
        assertNotEquals(before, levels(96, 68))
        assertNotEquals(before, levels(97, 67))
        assertEquals(before?.summary, levels(96, 68)?.summary)
    }

    @Test
    fun publishesSeparateProductImagesAndLivePercentagesOnly() {
        val state = reported(EarbudBattery(
            overall = BatteryReading(73, false),
            left = BatteryReading(0, false),
            right = BatteryReading(100, false),
            case = BatteryReading(75, false),
            independentEars = true,
        ))
        assertEquals("true", SettingsArtwork.value(state, 6))
        for ((key, name) in mapOf(7 to "left", 8 to "right", 9 to "case")) {
            assertEquals("content://dev.hyperears.art/model/freeclip2-$name.png", SettingsArtwork.value(state, key))
        }
        assertEquals("0", SettingsArtwork.value(state, 10))
        assertEquals("100", SettingsArtwork.value(state, 11))
        assertEquals("75", SettingsArtwork.value(state, 12))
        for (key in 0..32) {
            if (!SettingsArtwork.supports(key)) assertNull(SettingsArtwork.value(state, key))
            assertNull(SettingsArtwork.value(state.copy(lifecycle = DeviceLifecycle()), key))
        }
    }

    @Test
    fun settingsCanReadEachLevelWithItsCorrespondingImagePermission() {
        val state = reported(EarbudBattery(
            left = BatteryReading(100, false), right = BatteryReading(89, false), case = BatteryReading(72, false),
        ))
        val icons = (7..9).map { requireNotNull(SettingsArtwork.value(state, it)) }
        val all = icons + requireNotNull(SettingsArtwork.value(state, 5))
        assertEquals("true", SettingsArtwork.query(state, 6, all::contains))
        assertEquals(listOf("100", "89", "72"), (10..12).map { SettingsArtwork.query(state, it, all::contains) })
        for ((index, uri) in icons.withIndex()) {
            val remaining = all - uri
            assertNull(SettingsArtwork.query(state, 6, remaining::contains))
            assertNull(SettingsArtwork.query(state, 7 + index, remaining::contains))
            assertNull(SettingsArtwork.query(state, 10 + index, remaining::contains))
            assertEquals("Default", SettingsArtwork.query(state, 17, remaining::contains))
            assertEquals(uri, SettingsArtwork.query(state, 7 + index) { it == uri })
            assertNotNull(SettingsArtwork.query(state, 10 + index) { it == uri })
        }
        for (key in 0..32) assertNull(SettingsArtwork.query(state, key) { false })
    }

    @Test
    fun aggregateAndRetainedCaseAreNotComponentReports() {
        val system = reported(EarbudBattery.fromSystemAggregate(91))
        val aggregate = reported(EarbudBattery.fromAggregate(92))
        val caseOnly = reported(EarbudBattery(case = BatteryReading(60, false)))
        for (state in listOf(system, aggregate, caseOnly)) {
            for (key in 6..12) assertNull(SettingsArtwork.value(state, key))
            assertEquals("Default", SettingsArtwork.value(state, 17))
        }
        val right = reported(EarbudBattery(right = BatteryReading(89, false))).copy(retainedCasePercent = 55)
        assertEquals("true", SettingsArtwork.value(right, 6))
        assertNull(SettingsArtwork.value(right, 10))
        assertEquals("89", SettingsArtwork.value(right, 11))
        assertNull(SettingsArtwork.value(right, 12))
        val standard = right.copy(adapter = model.copy(batterySource = BatterySource.SYSTEM_AGGREGATE))
        for (key in 6..12) assertNull(SettingsArtwork.value(standard, key))
    }

    @Test
    fun closedCasesAreTransparentDistinctFromWholeDeviceImages() {
        val root = java.io.File("src/main/res/drawable-nodpi")
        for (model in listOf("freeclip_2", "freebuds_pro_5")) {
            val closed = java.io.File(root, "headset_huawei_${model}_closed.png")
            val image = javax.imageio.ImageIO.read(closed)
            assertEquals(600, image.width)
            assertEquals(600, image.height)
            assertEquals(0, image.getRGB(0, 0) ushr 24)
            assertEquals(255, image.getRGB(300, 300) ushr 24)
            assertFalse(closed.readBytes().contentEquals(java.io.File(root, "headset_huawei_${model}_case.png").readBytes()))
        }
    }

    @Test
    fun dashboardRespectsSessionAndModelBoundaries() {
        fun image(state: EarbudState) = DeviceSessionUiProjector.project(DeviceSessionSnapshot(state, "a")).artwork
        assertEquals("headset_huawei_freeclip_2_case", image(clip)?.value)
        assertEquals(model.artwork.device, image(clip))
        assertNull(image(clip.copy(lifecycle = DeviceLifecycle())))
        assertNull(image(clip.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH))))
    }
}
