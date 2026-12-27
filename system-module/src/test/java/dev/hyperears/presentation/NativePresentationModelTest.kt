package dev.hyperears.presentation

import dev.hyperears.integration.*
import dev.hyperears.settings.HeadsetConnectionPresentation
import org.junit.Assert.*
import org.junit.Test

class NativePresentationModelTest {
    private fun state(battery: EarbudBattery, privateBattery: Boolean = false) = EarbudState(
        adapter = StandardEarbudAdapter().snapshot().copy(
            batterySource = if (privateBattery) BatterySource.PRIVATE_PROTOCOL else BatterySource.SYSTEM_AGGREGATE,
        ),
        address = "02:00:00:00:00:01",
        lifecycle = DeviceLifecycle(systemProfile = SystemProfileState.CONNECTED),
    ).withFeature(BatteryFeatureState(battery))

    @Test
    fun huaweiModelsProjectOneSidedTelemetryAndResolveAllThreeIslandSlots() {
        verifySlots("FreeClip 2", "headset_huawei_freeclip_2")
        verifySlots("FreeBuds Pro 5", "headset_huawei_freebuds_pro_5")
    }

    private fun verifySlots(name: String, base: String) {
        val model = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = name, standardHeadset = true),
        )).snapshot()
        val report = EarbudBattery(left = BatteryReading(0, false), case = BatteryReading(77, false),
            overall = BatteryReading(60, false), independentEars = true)
        val p = requireNotNull(NativeHeadsetProjection.from(state(report, true).copy(
            adapter = model.copy(batterySource = BatterySource.PRIVATE_PROTOCOL),
        )))
        assertFalse(p.singleBattery)
        assertTrue(p.showCaseInPopup)
        assertEquals(0, p.left.percent)
        assertNull(p.right.percent)
        assertEquals(77, p.chargingCase.percent)
        val popup = PopupArtwork.from(p)
        assertEquals(p.artwork.headset, popup.headset.id)
        assertEquals(p.artwork.chargingCase, popup.chargingCase.id)
        assertEquals(HeadsetArtwork.EARBUDS.headset, popup.headset.fallback)
        assertEquals(HeadsetArtwork.EARBUDS.chargingCase, popup.chargingCase.fallback)
        assertEquals(base, p.artwork.headset.value)
        assertEquals("${base}_case", p.artwork.chargingCase?.value)
        for (image in listOf(base, "${base}_case", "${base}_left", "${base}_right")) {
            assertTrue(java.io.File("src/main/res/drawable-nodpi/$image.png").isFile)
        }
        mapOf("earphone" to "", "earphone_left_inear" to "_left",
            "earphone_right_no_inear" to "_right").forEach { (slot, suffix) ->
            val video = p.videoForSlot(slot)
            assertEquals("${base}${suffix}_connect", video)
            assertTrue(java.io.File("src/main/res/raw/$video.mp4").length() > 1024)
        }
        assertNull(p.videoForSlot("single_battery_head"))
        assertNull(p.videoForSlot("other"))
        assertEquals(p.connectionVideoName, p.copy(singleBattery = true).videoForSlot("single_battery_head"))
    }

    @Test
    fun connectionVideoAndPopupUseTheSameConfirmedModelArtwork() {
        val base = state(EarbudBattery.fromSystemAggregate(76))
        listOf(
            "HUAWEI FreeLace Pro 2" to "headset_huawei_freelace_pro_2",
            "INZONE H9 II" to "headset_sony_inzone_h9_ii",
            "WH-1000XM6" to "headset_sony_wh_1000xm6",
        ).forEach { (name, image) ->
            val adapter = requireNotNull(EarbudAdapterRegistry.resolve(
                EarbudIdentity(deviceName = name, standardHeadset = true),
            ))
            val p = requireNotNull(NativeHeadsetProjection.from(base.copy(adapter = adapter.snapshot())))
            assertEquals(image, p.artwork.headset.value)
            assertEquals("${image}_connect", p.connectionVideoName)
            assertTrue(java.io.File("src/main/res/raw/${p.connectionVideoName}.mp4").isFile)
            assertNull(p.copy(artwork = HeadsetArtwork.HEADPHONES).connectionVideoName)
            assertNull(p.copy(form = HeadsetFormFactor.TWS).connectionVideoName)
        }
    }

    @Test
    fun aggregateNeverBecomesTwoIndependentBatteryReadings() {
        for (privateBattery in listOf(false, true)) {
            val p = requireNotNull(NativeHeadsetProjection.from(state(EarbudBattery.fromAggregate(30), privateBattery)))
            assertTrue(p.singleBattery)
            assertEquals(30, p.left.percent)
            assertNull(p.right.percent)
            assertNull(p.chargingCase.percent)
        }
    }

    @Test
    fun partialTelemetryPreservesZeroChargingAndUnknownComponents() {
        val p = requireNotNull(NativeHeadsetProjection.from(state(EarbudBattery(
            left = BatteryReading(0, true), right = BatteryReading(null, false),
            case = BatteryReading(76, false)), true)))
        assertFalse(p.singleBattery)
        assertEquals(0, p.left.percent)
        assertTrue(p.left.charging)
        assertNull(p.right.percent)
        assertEquals(76, p.chargingCase.percent)
    }

    @Test
    fun connectedHintWaitsForRealEarBatteryWithoutFabricatingComponents() {
        val unknown = state(EarbudBattery(), true)
        val headphones = unknown.copy(adapter = unknown.adapter!!.copy(formFactor = HeadsetFormFactor.HEADPHONES))
        assertFalse(requireNotNull(NativeHeadsetProjection.from(headphones)).canShowConnectionHint)
        assertTrue(requireNotNull(NativeHeadsetProjection.from(
            headphones.withFeature(BatteryFeatureState(EarbudBattery.fromAggregate(20))))).canShowConnectionHint)
        assertTrue(requireNotNull(NativeHeadsetProjection.from(
            state(EarbudBattery.fromAggregate(20)))).canShowConnectionHint)
        assertFalse(requireNotNull(NativeHeadsetProjection.from(
            state(EarbudBattery(case = BatteryReading(80, false)), true))).canShowConnectionHint)
        assertTrue(requireNotNull(NativeHeadsetProjection.from(
            state(EarbudBattery(left = BatteryReading(0, false)), true))).canShowConnectionHint)
    }

    @Test
    fun everyRegisteredAdapterCanPresentSystemBatteryBeforeProtocolConfirmation() {
        EarbudAdapterRegistry.adapters.forEach { adapter ->
            val initial = EarbudState(
                adapter = adapter.snapshot(),
                address = "02:00:00:00:00:01",
                lifecycle = DeviceLifecycle(systemProfile = SystemProfileState.CONNECTED),
            ).withFeature(BatteryFeatureState(EarbudBattery.fromSystemAggregate(100)))
            val projection = requireNotNull(NativeHeadsetProjection.from(initial))
            assertTrue(adapter.id, projection.canShowConnectionHint)
            assertTrue(adapter.id, projection.singleBattery)
            assertEquals(adapter.id, 100, projection.left.percent)
            assertNull(adapter.id, projection.right.percent)
            assertNull(adapter.id, projection.chargingCase.percent)
            assertEquals(adapter.id,
                if (adapter.formFactor == HeadsetFormFactor.TWS) "earphone" else "single_battery_head",
                projection.singleBatteryHintArtwork)
        }
    }

    @Test
    fun ceramicsXLogKeepsAggregateTelemetryAndAllConfirmedNoiseModes() {
        val adapter = RoseLuliXAdapter()
        adapter.onSystemBatteryChanged(100)
        adapter.receive(byteArrayOf(0x00, 0x27, 0x02, 0x00, 0x03, 0x0C, 0x01, 0x02))
        // This unclassified report appeared before disconnection; it proves no battery fields.
        adapter.receive(byteArrayOf(0x09, 0xFF.toByte(), 0, 0, 1, 9, 1, 0x0B, 0, 0, 0x1E))
        assertEquals(BatterySource.SYSTEM_AGGREGATE, adapter.snapshot().batterySource)
        assertEquals(NoiseMode.entries.toSet(), adapter.snapshot().supportedNoiseModes)
        val input = state(EarbudBattery.fromSystemAggregate(100)).copy(adapter = adapter.snapshot())
        val projection = requireNotNull(NativeHeadsetProjection.from(input))
        assertTrue(projection.canShowConnectionHint)
        assertTrue(projection.singleBattery)
        assertEquals(100, projection.left.percent)
        assertFalse(projection.showCaseInPopup)
    }

    @Test
    fun popupShowsKnownCaseWithoutChangingChargeStateAndClearsUnknownCase() {
        val battery = EarbudBattery(
            left = BatteryReading(100, false), right = BatteryReading(100, false),
            case = BatteryReading(99, false),
        )
        val projected = requireNotNull(NativeHeadsetProjection.from(state(battery, true)))
        assertTrue(projected.showCaseInPopup)
        assertEquals(battery.case, projected.chargingCase)
        assertFalse(projected.left.charging)
        assertFalse(projected.right.charging)
        val zero = requireNotNull(NativeHeadsetProjection.from(
            state(battery.copy(case = BatteryReading(0, false)), true)))
        assertTrue(zero.showCaseInPopup)
        val unknown = requireNotNull(NativeHeadsetProjection.from(
            state(battery.copy(case = BatteryReading(null, false)), true)))
        assertFalse(unknown.showCaseInPopup)
        val aggregate = requireNotNull(NativeHeadsetProjection.from(
            state(EarbudBattery.fromAggregate(80))))
        assertFalse(aggregate.showCaseInPopup)
        val headphoneState = state(battery, true).let {
            it.copy(adapter = it.adapter!!.copy(formFactor = HeadsetFormFactor.HEADPHONES))
        }
        assertFalse(requireNotNull(NativeHeadsetProjection.from(headphoneState)).showCaseInPopup)
    }

    @Test
    fun protocolAvailabilityDoesNotChangePhysicalConnectionEligibility() {
        val state = state(EarbudBattery.fromAggregate(52)).copy(lifecycle = DeviceLifecycle(
            systemProfile = SystemProfileState.CONNECTED,
            privateTransport = PrivateTransportState.DORMANT,
            protocolHandshake = ProtocolHandshakeState.PENDING,
        ))
        assertFalse(state.connected)
        assertNotNull(NativeHeadsetProjection.from(state))
        assertNull(NativeHeadsetProjection.from(state.copy(lifecycle = DeviceLifecycle())))
    }

    @Test
    fun replayReconnectAndUnknownOwnershipCannotGenerateDuplicateHints() {
        val gate = ConnectionPresentationGate()
        val connected = HeadsetConnection("physical-1", 100)
        val pending = NativePresentationMetadata(connected)
        assertFalse(gate.tryPresent(pending, 150) { fail("Unconfirmed ownership"); true })
        val admitted = pending.copy(admission = NativeAdmission.HYPEREARS)
        assertTrue(gate.tryPresent(admitted, 200) { true })
        assertFalse(gate.tryPresent(admitted, 300) { fail("Duplicate submission"); true })
        assertFalse(gate.tryPresent(admitted.copy(admission = NativeAdmission.SYSTEM), 300) { true })
        assertFalse(gate.tryPresent(admitted.copy(connection = HeadsetConnection("replay", 100), replay = true), 400) { true })
        assertFalse(gate.tryPresent(admitted.copy(connection = HeadsetConnection("replay", 100)), 500) { true })
        assertTrue(gate.tryPresent(admitted.copy(connection = HeadsetConnection("physical-2", 400)), 500) { true })
        assertFalse(gate.tryPresent(admitted.copy(connection = HeadsetConnection("old", 0)), 20_000) { true })
    }

    @Test
    fun waitingForHuaweiTelemetryDoesNotConsumeAnotherDevicesHint() {
        val gate = ConnectionPresentationGate()
        val clip = NativePresentationMetadata(HeadsetConnection("clip", 100), NativeAdmission.HYPEREARS)
        val buds = clip.copy(connection = HeadsetConnection("buds", 150))
        val model = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = "FreeClip 2", standardHeadset = true),
        )).snapshot().copy(batterySource = BatterySource.SYSTEM_AGGREGATE)
        assertFalse(gate.tryPresent(clip, 200) { model.componentBatteryGraceMs(100) == 0L })
        assertTrue(gate.tryPresent(buds, 250) { NativeFlowState().busyReason(false) == null })
        assertFalse(gate.tryPresent(clip, 300) { NativeFlowState().busyReason(false, ownWindow = true) == null })
        val reported = model.copy(batterySource = BatterySource.PRIVATE_PROTOCOL)
        assertTrue(gate.tryPresent(clip, 350) { reported.componentBatteryGraceMs(250) == 0L })
        assertFalse(gate.tryPresent(clip, 4_100) { fail("Stale grace timer"); true })
        assertFalse(gate.tryPresent(buds, 4_200) { fail("Duplicate hint"); true })
    }

    @Test
    fun blockedPresentationCanSubmitOnALaterEventWithoutDuplicateOrLateDisplay() {
        val gate = ConnectionPresentationGate()
        val admitted = NativePresentationMetadata(HeadsetConnection("physical", 100), NativeAdmission.HYPEREARS)
        assertFalse(gate.tryPresent(admitted, 200) { false })
        assertFalse(gate.tryPresent(admitted, 300) { false })
        assertTrue(gate.tryPresent(admitted, 400) { true })
        assertFalse(gate.tryPresent(admitted, 500) { fail("Already submitted"); true })
        val expired = admitted.copy(connection = HeadsetConnection("expired", 100))
        assertFalse(gate.tryPresent(expired, 200) { false })
        assertFalse(gate.tryPresent(expired, 10_101) { fail("Expired connection"); true })
    }

    @Test
    fun replayCannotCancelALiveConnectionWaitingForAdmissionOrBattery() {
        val gate = ConnectionPresentationGate()
        val pending = NativePresentationMetadata(HeadsetConnection("physical", 100))
        assertFalse(gate.tryPresent(pending, 150) { fail("Not admitted"); true })
        assertFalse(gate.tryPresent(pending.copy(replay = true), 200) { fail("Replay"); true })
        val admitted = pending.copy(admission = NativeAdmission.HYPEREARS)
        assertFalse(gate.tryPresent(admitted, 300) { false })
        assertFalse(gate.tryPresent(admitted.copy(replay = true), 400) { fail("Replay"); true })
        assertTrue(gate.tryPresent(admitted, 500) { true })
        assertFalse(gate.tryPresent(admitted, 600) { fail("Duplicate"); true })
    }

    @Test
    fun smartUsesTheNativeSceneWhileExplicitChoicesDoNotRequireIt() {
        assertEquals(NativePresentationTarget.POPUP,
            resolveNativePresentationTarget(HeadsetConnectionPresentation.SMART, true))
        assertEquals(NativePresentationTarget.ISLAND,
            resolveNativePresentationTarget(HeadsetConnectionPresentation.SMART, false))
        assertNull(resolveNativePresentationTarget(HeadsetConnectionPresentation.SMART, null))
        for (scene in listOf(true, false, null)) {
            assertEquals(NativePresentationTarget.POPUP,
                resolveNativePresentationTarget(HeadsetConnectionPresentation.BATTERY_POPUP, scene))
            assertEquals(NativePresentationTarget.ISLAND,
                resolveNativePresentationTarget(HeadsetConnectionPresentation.SYSTEM_HINT, scene))
            assertNull(resolveNativePresentationTarget(HeadsetConnectionPresentation.OFF, scene))
        }
    }
}
