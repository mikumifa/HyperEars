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
    fun projectsOnlyMainImageAndGenericHeaderForConfirmedSession() {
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

    @Test
    fun dashboardRespectsSessionAndModelBoundaries() {
        fun image(state: EarbudState) = DeviceSessionUiProjector.project(DeviceSessionSnapshot(state, "a")).artwork
        assertEquals(model.artwork.headset, image(clip))
        assertNull(image(clip.copy(lifecycle = DeviceLifecycle())))
        assertNull(image(clip.copy(adapter = model.copy(resolution = AdapterResolution.FAMILY_MATCH))))
    }
}
