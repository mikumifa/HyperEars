package dev.hyperears.hook

import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.BatteryReading
import dev.hyperears.integration.BatterySource
import dev.hyperears.integration.DeviceLifecycle
import dev.hyperears.integration.EarbudBattery
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.standardIntegrationProjection
import dev.hyperears.integration.EarbudAdapterRegistry
import dev.hyperears.integration.EarbudIdentity
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.SystemProfileState
import org.junit.Assert.assertEquals
import org.junit.Test

class MiLinkMediaShortcutTest {
    private val h9 = "02:00:00:00:00:0A"
    private val xm6 = "02:00:00:00:00:0B"

    private fun state(name: String, address: String) = EarbudState(
        address = address,
        adapter = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = name, standardHeadset = true),
        )).snapshot(),
        lifecycle = DeviceLifecycle(systemProfile = SystemProfileState.CONNECTED),
    )

    @Test
    fun pro5OnlyRoutesAndControlsTheLiveModel() {
        val pending = state("HUAWEI FreeBuds Pro 5", h9)
        val id = HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5
        val model = requireNotNull(pending.adapter).copy(
            presentationId = id, batterySource = BatterySource.PRIVATE_PROTOCOL,
        )
        val pro = pending.copy(adapter = model)
        assertEquals(FreeBudsPro5CardAdapter, MiLinkCardAdapterRegistry.resolve(id))
        assertEquals(MediaTarget.CURRENT, mediaTarget(h9, pro) { listOf(h9) })
        assertEquals(MediaTarget.AVAILABLE, mediaTarget(h9, pro) { listOf(xm6) })
        val wrong = pro.copy(adapter = model.copy(presentationId = HuaweiMiLinkPresentationIds.FREECLIP_2))
        for (excluded in listOf(pending, wrong, pro.copy(address = xm6), pro.copy(lifecycle = DeviceLifecycle()),
            pro.copy(adapter = model.standardIntegrationProjection()))) {
            assertEquals(MediaTarget.UNAVAILABLE, mediaTarget(h9, excluded) { error("stale route") })
        }
        val card = FreeBudsPro5CardAdapter
        assertEquals(false, card.supports(pro, h9, NoiseMode.ANC))
        val modes = setOf(NoiseMode.ANC, NoiseMode.TRANSPARENCY, NoiseMode.OFF)
        val active = pro.copy(adapter = model.copy(
            capabilities = model.capabilities.copy(noiseControl = true), supportedNoiseModes = modes,
        ))
        assertEquals(modes, NoiseMode.entries.filter { card.supports(active, h9, it) }.toSet())
        assertEquals(false, card.supports(active, xm6, NoiseMode.ANC))
        assertEquals(false, FreeClip2CardAdapter.supports(active, h9, NoiseMode.ANC))
    }

    @Test
    fun freeClipNeedsLiveEvidenceAndOnlyRoutesItsOwnAddress() {
        val pending = state("HUAWEI FreeClip 2", h9)
        val id = HuaweiMiLinkPresentationIds.FREECLIP_2
        val model = requireNotNull(pending.adapter).copy(
            presentationId = id, batterySource = BatterySource.PRIVATE_PROTOCOL,
        )
        val clip = pending.copy(adapter = model)
        assertEquals(FreeClip2CardAdapter, MiLinkCardAdapterRegistry.resolve(id))
        assertEquals(MediaTarget.CURRENT, mediaTarget(h9, clip) { listOf(h9) })
        assertEquals(MediaTarget.UNAVAILABLE, mediaTarget(h9, clip) { listOf(h9, xm6) })
        val requests = mutableListOf<String>()
        assertEquals(MediaTapResult.REQUESTED, requestMediaOutput(h9, clip, { listOf(xm6) }, requests::add))
        assertEquals(listOf(h9), requests)
        for (excluded in listOf(pending, clip.copy(address = xm6), clip.copy(lifecycle = DeviceLifecycle()),
            clip.copy(adapter = model.standardIntegrationProjection()),
            clip.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH)),
            clip.copy(adapter = model.copy(id = "huawei-freeclip")))) {
            assertEquals(MediaTarget.UNAVAILABLE, mediaTarget(h9, excluded) { error("invalid target") })
        }
        val report = EarbudBattery(left = BatteryReading(0, false), case = BatteryReading(76, false),
            overall = BatteryReading(50, false), independentEars = true)
        assertEquals("左 0%  盒 76%", report.compactLevels())
        assertEquals("耳机 50%", EarbudBattery.fromAggregate(50).compactLevels())
    }

    @Test
    fun cardButtonMarksOnlyTheSoleOutputAndRefusesStaleOrGroupedTargets() {
        val first = state("INZONE H9 II", h9)
        val second = state("WH-1000XM6", xm6)
        assertEquals(MediaTarget.AVAILABLE, mediaTarget(h9, first) { listOf(xm6) })
        assertEquals(MediaTarget.CURRENT, mediaTarget(xm6, second) { listOf(xm6.lowercase()) })
        assertEquals(MediaTarget.AVAILABLE, mediaTarget(xm6, second) { listOf(h9) })
        assertEquals(MediaTarget.CURRENT, mediaTarget(h9, first) { listOf(h9) })
        assertEquals(MediaTarget.UNAVAILABLE, mediaTarget(h9, first) { listOf(h9, xm6) })
        assertEquals(MediaTarget.UNAVAILABLE, mediaTarget(h9, second) { error("stale card") })
    }

    @Test
    fun eitherIconSelectsOnlyTheAddressOfItsOwnRow() {
        val requests = mutableListOf<String>()
        val first = state("INZONE H9 II", h9)
        val second = state("WH-1000XM6", xm6)
        assertEquals(MediaTapResult.REQUESTED, requestMediaOutput(xm6, second, { listOf(h9) }, requests::add))
        assertEquals(MediaTapResult.REQUESTED, requestMediaOutput(h9, first, { listOf(xm6) }, requests::add))
        assertEquals(listOf(xm6, h9), requests)
    }

    @Test
    fun disconnectedReusedUnownedAndUnrelatedRowsKeepDetails() {
        val original = state("INZONE H9 II", h9)
        val model = requireNotNull(original.adapter)
        val excluded = listOf(
            EarbudState(),
            original.copy(lifecycle = DeviceLifecycle()),
            original.copy(address = xm6),
            original.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH)),
            original.copy(adapter = model.copy(capabilities = model.capabilities.copy(audioHandoff = false))),
            state("WH-1000XM5", h9),
            state("WF-1000XM6", h9),
        )
        for (other in excluded) {
            assertEquals(MediaTapResult.DETAILS, requestMediaOutput(h9, other,
                { error("unexpected route read") }, { error("unexpected transfer") }))
        }
    }

    @Test
    fun activeAndGroupedOutputTapsOpenDetails() {
        val target = state("INZONE H9 II", h9)
        for (outputs in listOf(listOf(h9.lowercase()), listOf(xm6, "group-member"))) {
            assertEquals(MediaTapResult.DETAILS, requestMediaOutput(h9, target, { outputs }) {
                error("must not switch")
            })
        }
    }

    @Test
    fun failureDoesNotRetryOrRequestOtherProfiles() {
        val target = state("WH-1000XM6", xm6)
        val requests = mutableListOf<String>()
        assertEquals(MediaTapResult.FAILED, requestMediaOutput(xm6, target, { listOf(h9) }) {
            requests.add(it)
            false
        })
        assertEquals(MediaTapResult.FAILED, requestMediaOutput(xm6, target,
            { throw SecurityException() }, requests::add))
        assertEquals(listOf(xm6), requests)
    }
}
