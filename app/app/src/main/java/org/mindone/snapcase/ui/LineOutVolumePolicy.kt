// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui

internal object LineOutVolumePolicy {
    data class Snapshot(val volume: Int, val max: Int)

    fun snapshotOnEnable(cur: Int, maxVol: Int): Snapshot? =
        if (maxVol > 0 && cur in 0 until maxVol) Snapshot(cur, maxVol) else null

    fun restoreTarget(saved: Int, savedMax: Int, cur: Int, maxVol: Int): Int? {
        if (maxVol <= 0 || saved < 0 || cur <= 0) return null
        val raw = if (savedMax > 0 && savedMax != maxVol) {
            saved.toLong() * maxVol / savedMax
        } else {
            saved.toLong()
        }
        val scaled = raw.coerceIn(0L, maxVol.toLong()).toInt()
        val kept = if (saved > 0) scaled.coerceAtLeast(1) else scaled
        return minOf(kept, cur).takeIf { it < cur }
    }

    fun shouldClearSavedSnapshot(simulated: Boolean, confirmedLineOut: Boolean?): Boolean =
        !simulated && confirmedLineOut == false
}
