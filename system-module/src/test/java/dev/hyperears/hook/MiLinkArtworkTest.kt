package dev.hyperears.hook

import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.DeviceLifecycle
import dev.hyperears.integration.EarbudAdapterRegistry
import dev.hyperears.integration.EarbudIdentity
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SonyAdapterRegistry
import dev.hyperears.integration.SonyMiLinkPresentationIds
import dev.hyperears.integration.SystemProfileState
import dev.hyperears.integration.standardIntegrationProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiLinkArtworkTest {
    private fun connected(name: String, suffix: String) = EarbudState(
        adapter = requireNotNull(EarbudAdapterRegistry.resolve(
            EarbudIdentity(deviceName = name, standardHeadset = true),
        )).snapshot(),
        address = "02:00:00:00:00:$suffix",
        deviceName = name,
        lifecycle = DeviceLifecycle(systemProfile = SystemProfileState.CONNECTED),
    )

    private val h9 = connected("INZONE H9 II", "0A")
    private val xm6 = connected("WH-1000XM6", "0B")
    private val states = listOf(h9, xm6)

    @Test
    fun huaweiCardsPreferTheLiveAddressOverARecycledTitle() {
        val pro = connected("FreeBuds Pro 5", "0C")
        val clip = connected("FreeClip 2", "0D")
        val both = listOf(pro, clip)
        assertEquals("headset_huawei_freebuds_pro_5_milink", pro.modelArtwork()?.value)
        assertEquals("headset_huawei_freeclip_2_case", clip.modelArtwork()?.value)
        for (model in both) {
            val source = java.io.File("src/main/res/drawable-nodpi/${model.modelArtwork()?.value}.png")
            val image = javax.imageio.ImageIO.read(source)
            assertEquals(1008, image.width)
            assertEquals(1008, image.height)
            assertTrue(image.colorModel.hasAlpha())
        }
        assertFalse(pro.modelArtwork() == clip.modelArtwork())
        assertEquals(pro.modelArtwork(), both.artworkForRow(pro.address, null, clip.deviceName))
        assertEquals(clip.modelArtwork(), both.artworkForRow(clip.address, null, pro.deviceName))
        assertNull(listOf(clip).artworkForRow(pro.address, null, clip.deviceName))
    }

    @Test
    fun trackerCandidateRequiresExactWhXm6() {
        val adapter = requireNotNull(xm6.adapter)
        assertTrue(SonyAdapterRegistry.hasHeadTrackerCandidate(adapter))
        assertFalse(SonyAdapterRegistry.hasHeadTrackerCandidate(adapter.copy(resolution = AdapterResolution.FAMILY_MATCH)))
        assertFalse(SonyAdapterRegistry.hasHeadTrackerCandidate(requireNotNull(h9.adapter)))
        assertFalse(SonyAdapterRegistry.hasHeadTrackerCandidate(requireNotNull(connected("WF-1000XM6", "0C").adapter)))
    }

    @Test
    fun addressTakesPriorityOverTitleForTwoConnectedHeadsets() {
        assertNotNull(h9.modelArtwork())
        assertEquals(h9.modelArtwork(), states.artworkForRow(h9.address, null, xm6.deviceName))
        assertEquals(xm6.modelArtwork(), states.artworkForRow(null, "02000000000b", h9.deviceName))
        assertNull(states.artworkForRow("02000000000c", null, h9.deviceName))
    }

    @Test
    fun onlyUniqueTitleIsAcceptedWithoutAnAddress() {
        assertEquals(xm6.modelArtwork(), states.artworkForRow(null, "opaque", "wh-1000xm6"))
        assertNull(states.artworkForRow(null, null, null))
        assertNull(states.artworkForRow(null, null, "WH-1000XM6 Pro"))
        val duplicate = connected("WH-1000XM6", "0C")
        assertNull((states + duplicate).artworkForRow(null, null, xm6.deviceName))
    }

    @Test
    fun compactControlsRequireConfirmedModeAndMatchingActiveDevice() {
        val card = SonyHeadphonesCardAdapter
        val address = requireNotNull(h9.address)
        assertFalse(card.supports(h9, address, NoiseMode.ANC))
        val original = requireNotNull(h9.adapter)
        val confirmed = original.copy(
            capabilities = original.capabilities.copy(noiseControl = true),
            supportedNoiseModes = setOf(NoiseMode.ANC, NoiseMode.OFF, NoiseMode.TRANSPARENCY),
            presentationId = SonyMiLinkPresentationIds.HEADPHONES,
        )
        val active = h9.copy(adapter = confirmed)
        assertTrue(card.supports(active, address, NoiseMode.ANC))
        assertFalse(card.supports(active, requireNotNull(xm6.address), NoiseMode.ANC))
        assertFalse(card.supports(active, address, NoiseMode.WIND))
        assertFalse(card.supports(active.copy(lifecycle = DeviceLifecycle()), address, NoiseMode.ANC))
        assertFalse(card.supports(active.copy(adapter = confirmed.standardIntegrationProjection()), address, NoiseMode.ANC))
    }

    @Test
    fun preserveHostIconsForInactiveFamilyAndGenericEntries() {
        assertNull(h9.copy(lifecycle = DeviceLifecycle()).modelArtwork())
        assertNull(h9.copy(adapter = h9.adapter?.copy(resolution = AdapterResolution.FAMILY_MATCH)).modelArtwork())
        assertNull(connected("WH-1000XM5", "0D").modelArtwork())
    }
}
