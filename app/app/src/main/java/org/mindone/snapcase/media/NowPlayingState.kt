// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.media

import android.graphics.Bitmap
import kotlin.math.abs

data class NowPlayingState(
    val hasSessionAccess: Boolean = false,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val appLabel: String? = null,
    val packageName: String? = null,
    val art: Bitmap? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val positionUpdatedAtMs: Long = 0L,
    val volumePercent: Int = 0,
) {
    val hasTrack: Boolean get() = !title.isNullOrBlank() || !artist.isNullOrBlank()
}

data class SessionCandidate(
    val isPlaying: Boolean,
    val isActiveState: Boolean,
    val hasMetadata: Boolean,
)

object NowPlayingMath {
    fun formatDurationMs(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L) / 1000L
        val hours = clamped / 3600L
        val mins = (clamped % 3600L) / 60L
        val secs = clamped % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%d:%02d".format(mins, secs)
        }
    }

    fun interpolatedPositionMs(
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        updatedAtMs: Long,
        nowMs: Long,
    ): Long {
        val base = positionMs.coerceAtLeast(0L)
        val raw = if (!isPlaying || updatedAtMs <= 0L || nowMs <= updatedAtMs) {
            base
        } else {
            val speed = playbackSpeed.coerceIn(0f, 4f)
            base + ((nowMs - updatedAtMs) * speed).toLong()
        }
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw.coerceAtLeast(0L)
    }

    fun pickPreferredControllerIndex(candidates: List<SessionCandidate>): Int {
        if (candidates.isEmpty()) return -1
        candidates.indexOfFirst { it.isPlaying }.takeIf { it >= 0 }?.let { return it }
        candidates.indexOfFirst { it.isActiveState && it.hasMetadata }.takeIf { it >= 0 }?.let { return it }
        candidates.indexOfFirst { it.hasMetadata }.takeIf { it >= 0 }?.let { return it }
        return 0
    }
}

class ChargerResumeTracker(
    private val powerWindowMs: Long = 2_000L,
    private val reattachWindowMs: Long = 2_500L,
) {
    private var lastDetachMs: Long = -1L
    private var wasPlayingAtDetach: Boolean = false
    private var lastPowerConnectedMs: Long = -1L

    fun onUsbDetached(nowMs: Long, wasPlaying: Boolean) {
        lastDetachMs = nowMs
        wasPlayingAtDetach = wasPlaying
    }

    fun onPowerConnected(nowMs: Long) {
        lastPowerConnectedMs = nowMs
    }

    fun onKumiHeadphonesAttached(nowMs: Long): Boolean {
        val detach = lastDetachMs
        val power = lastPowerConnectedMs
        val shouldResume = wasPlayingAtDetach &&
            detach >= 0L &&
            power >= 0L &&
            nowMs >= detach &&
            (nowMs - detach) <= reattachWindowMs &&
            abs(power - detach) <= powerWindowMs
        if (shouldResume || (detach >= 0L && nowMs - detach > reattachWindowMs)) {
            reset()
        }
        return shouldResume
    }

    fun reset() {
        lastDetachMs = -1L
        wasPlayingAtDetach = false
        lastPowerConnectedMs = -1L
    }
}
