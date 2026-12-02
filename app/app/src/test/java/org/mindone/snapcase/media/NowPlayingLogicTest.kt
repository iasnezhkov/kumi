// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingLogicTest {
    @Test
    fun formatsMinutesSecondsAndHours() {
        assertEquals("0:00", NowPlayingMath.formatDurationMs(0L))
        assertEquals("0:00", NowPlayingMath.formatDurationMs(-500L))
        assertEquals("3:05", NowPlayingMath.formatDurationMs(185_000L))
        assertEquals("1:02:09", NowPlayingMath.formatDurationMs(3_729_000L))
    }

    @Test
    fun interpolatesPlaybackPositionWithinDurationBounds() {
        assertEquals(
            12_500L,
            NowPlayingMath.interpolatedPositionMs(
                positionMs = 10_000L,
                durationMs = 60_000L,
                isPlaying = true,
                playbackSpeed = 1f,
                updatedAtMs = 1_000L,
                nowMs = 3_500L,
            ),
        )
        assertEquals(
            60_000L,
            NowPlayingMath.interpolatedPositionMs(
                positionMs = 59_000L,
                durationMs = 60_000L,
                isPlaying = true,
                playbackSpeed = 1f,
                updatedAtMs = 1_000L,
                nowMs = 10_000L,
            ),
        )
        assertEquals(
            10_000L,
            NowPlayingMath.interpolatedPositionMs(
                positionMs = 10_000L,
                durationMs = 60_000L,
                isPlaying = false,
                playbackSpeed = 1f,
                updatedAtMs = 1_000L,
                nowMs = 9_000L,
            ),
        )
    }

    @Test
    fun selectsPlayingSessionOverPausedAndMetadataOverEmpty() {
        assertEquals(-1, NowPlayingMath.pickPreferredControllerIndex(emptyList()))
        assertEquals(
            1,
            NowPlayingMath.pickPreferredControllerIndex(
                listOf(
                    SessionCandidate(isPlaying = false, isActiveState = true, hasMetadata = true),
                    SessionCandidate(isPlaying = true, isActiveState = true, hasMetadata = true),
                ),
            ),
        )
        assertEquals(
            1,
            NowPlayingMath.pickPreferredControllerIndex(
                listOf(
                    SessionCandidate(isPlaying = false, isActiveState = false, hasMetadata = false),
                    SessionCandidate(isPlaying = false, isActiveState = true, hasMetadata = true),
                ),
            ),
        )
    }

    @Test
    fun chargerResumeTrackerFiresOnlyOnPlayingDetachWithPowerAndQuickReattach() {
        val tracker = ChargerResumeTracker()
        tracker.onUsbDetached(nowMs = 10_000L, wasPlaying = true)
        tracker.onPowerConnected(nowMs = 10_300L)
        assertTrue(tracker.onKumiHeadphonesAttached(nowMs = 11_200L))
        assertFalse(tracker.onKumiHeadphonesAttached(nowMs = 11_400L))

        tracker.onPowerConnected(nowMs = 20_000L)
        tracker.onUsbDetached(nowMs = 20_200L, wasPlaying = false)
        assertFalse(tracker.onKumiHeadphonesAttached(nowMs = 20_900L))

        tracker.onUsbDetached(nowMs = 30_000L, wasPlaying = true)
        tracker.onPowerConnected(nowMs = 30_100L)
        assertFalse(tracker.onKumiHeadphonesAttached(nowMs = 35_000L))

        tracker.onUsbDetached(nowMs = 40_000L, wasPlaying = true)
        assertFalse(tracker.onKumiHeadphonesAttached(nowMs = 40_800L))
    }
}
