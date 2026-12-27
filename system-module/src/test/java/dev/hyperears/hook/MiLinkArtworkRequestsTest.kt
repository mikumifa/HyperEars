package dev.hyperears.hook

import dev.hyperears.integration.HeadsetArtworkId
import org.junit.Assert.*
import org.junit.Test

class MiLinkArtworkRequestsTest {
    private val clip = HeadsetArtworkId("headset_huawei_freeclip_2_case")
    private val pro = HeadsetArtworkId("headset_huawei_freebuds_pro_5_milink")
    private val requests = ArtworkRequests<Any>()
    private val row = Any()

    @Test
    fun swappedRowsIgnoreOldImagesEvenWhenCallbacksArriveInReverseOrder() {
        val other = Any()
        val oldLeft = requireNotNull(requests.begin(row, "a", clip))
        val oldRight = requireNotNull(requests.begin(other, "b", pro))
        val left = requireNotNull(requests.begin(row, "b", pro))
        val right = requireNotNull(requests.begin(other, "a", clip))
        assertTrue(requests.finish(other, right))
        assertFalse(requests.finish(other, oldRight))
        assertFalse(requests.finish(row, oldLeft))
        assertTrue(requests.finish(row, left))
        assertFalse(requests.finish(row, left))
    }

    @Test
    fun repeatedUpdatesSharePendingRequestButNewSessionGetsItsOwnDelivery() {
        val old = requireNotNull(requests.begin(row, "a", pro))
        assertNull(requests.begin(row, "a", pro))
        requests.cancel(row)
        val current = requireNotNull(requests.begin(row, "a", pro))
        assertFalse(requests.finish(row, old))
        assertTrue(requests.finish(row, current))
    }

    @Test
    fun newAddressWithTheSameModelAndModulePauseInvalidatePendingWork() {
        val first = requireNotNull(requests.begin(row, "a", clip))
        val second = requireNotNull(requests.begin(row, "b", clip))
        assertFalse(requests.finish(row, first))
        requests.clear()
        assertFalse(requests.finish(row, second))
    }

    @Test
    fun disconnectReleasesOnlyTicketsForTheDepartingAddress() {
        val other = Any()
        val old = requireNotNull(requests.begin(row, "a", clip))
        val stillActive = requireNotNull(requests.begin(other, "b", clip))
        requests.disconnect("a")
        val next = requireNotNull(requests.begin(row, "a", clip))
        assertFalse(requests.finish(row, old))
        assertTrue(requests.finish(other, stillActive))
        assertTrue(requests.finish(row, next))
    }
}
