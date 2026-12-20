package dev.hyperears.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiLinkSpatialAudioTest {
    @Test
    fun aSensorNameAloneCannotEnableOrSelectTracking() {
        val writes = mutableListOf<Boolean>()
        val control = SpatialEffectControl({ true }, { false }, { writes.add(it) })
        assertFalse(control.select(SpatialMode.TRACKING))
        assertTrue(writes.isEmpty())
        val pending = HeadTrackerState(enabled = true, active = false)
        assertEquals(SpatialMode.TRACKING, SpatialReadback(true, pending).mode)
        assertTrue(SpatialReadback(true, pending).waitingForTracking)
        assertFalse(SpatialReadback(true, pending.copy(active = true)).waitingForTracking)
        assertEquals(SpatialMode.TRACKING, SpatialReadback(true, pending.copy(active = true)).mode)
        assertEquals(SpatialMode.OFF, SpatialReadback(false, pending.copy(active = true)).mode)
    }

    @Test
    fun trackingChangesOnlyForTheConfirmedDevice() {
        var effect = false
        var tracking = false
        val control = SpatialEffectControl({ true }, { effect }, { effect = it },
            { HeadTrackerState(tracking, tracking) }, { tracking = it })
        assertTrue(control.select(SpatialMode.TRACKING))
        assertTrue(effect && tracking)
        assertTrue(control.select(SpatialMode.IMMERSIVE))
        assertTrue(effect && !tracking)
        assertTrue(control.select(SpatialMode.TRACKING))
        assertTrue(control.select(SpatialMode.OFF))
        assertTrue(!tracking && !effect)
    }

    @Test
    fun routeChangeWhileActivatingEffectDoesNotEnableAnotherTracker() {
        var active = true
        var writes = 0
        val control = SpatialEffectControl({ active }, { false }, { active = false },
            { HeadTrackerState(false, false) }, { writes++ })
        assertFalse(control.select(SpatialMode.TRACKING))
        assertEquals(0, writes)
    }

    @Test
    fun aReadNeverWritesAndARequestWaitsForSystemReadback() {
        var reported = false
        val writes = mutableListOf<Boolean>()
        val control = SpatialEffectControl({ true }, { reported }, { writes.add(it) })
        assertEquals(false, control.current()?.enabled)
        assertTrue(control.select(SpatialMode.OFF))
        assertTrue(writes.isEmpty())
        assertTrue(control.select(SpatialMode.IMMERSIVE))
        assertEquals(false, control.current()?.enabled)
        reported = true
        assertEquals(true, control.current()?.enabled)
        assertTrue(control.select(SpatialMode.OFF))
        assertEquals(listOf(true, false), writes)
    }

    @Test
    fun inactiveCardCannotReadOrChangeTheOtherOutputsEffect() {
        var reads = 0
        var writes = 0
        val control = SpatialEffectControl({ false }, { reads++; true }, { writes++ })
        assertNull(control.current()?.enabled)
        assertFalse(control.select(SpatialMode.IMMERSIVE))
        assertEquals(0, reads)
        assertEquals(0, writes)
    }

    @Test
    fun losingRouteDuringReadCancelsWrite() {
        var routed = true
        var writes = 0
        val control = SpatialEffectControl({ routed }, { routed = false; false }, { writes++ })
        assertFalse(control.select(SpatialMode.IMMERSIVE))
        assertEquals(0, writes)
    }

    @Test
    fun unavailableEffectsNeverImplyOffOrTriggerRetries() {
        var writes = 0
        val unavailable = SpatialEffectControl({ true }, { throw SecurityException() }, { writes++ })
        assertNull(unavailable.current())
        assertFalse(unavailable.select(SpatialMode.IMMERSIVE))
        assertEquals(0, writes)
        val denied = SpatialEffectControl({ true }, { true }, { writes++; throw SecurityException() })
        assertFalse(denied.select(SpatialMode.OFF))
        assertEquals(1, writes)
        assertEquals(true, denied.current()?.enabled)
    }
}
