// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineOutVolumePolicyTest {
    @Test
    fun snapshotOnEnableCapturesBelowMaxAndSkipsAtOrAboveMax() {
        assertEquals(LineOutVolumePolicy.Snapshot(8, 25), LineOutVolumePolicy.snapshotOnEnable(8, 25))
        assertEquals(LineOutVolumePolicy.Snapshot(0, 25), LineOutVolumePolicy.snapshotOnEnable(0, 25))
        assertNull(LineOutVolumePolicy.snapshotOnEnable(25, 25))
        assertNull(LineOutVolumePolicy.snapshotOnEnable(26, 25))
        assertNull(LineOutVolumePolicy.snapshotOnEnable(-1, 25))
        assertNull(LineOutVolumePolicy.snapshotOnEnable(5, 0))
        assertNull(LineOutVolumePolicy.snapshotOnEnable(5, -1))
    }

    @Test
    fun restoreNeverRaisesVolumeAboveCurrent() {
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = -1, cur = 8, maxVol = 15))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = 15, cur = 6, maxVol = 15))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = 15, cur = 13, maxVol = 15))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = 25, cur = 0, maxVol = 25))
    }

    @Test
    fun restoreLowersVolumeWhenBelowCurrentIncludingMute() {
        assertEquals(13, LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = -1, cur = 25, maxVol = 25))
        assertEquals(8, LineOutVolumePolicy.restoreTarget(saved = 8, savedMax = 25, cur = 25, maxVol = 25))
        assertEquals(0, LineOutVolumePolicy.restoreTarget(saved = 0, savedMax = 25, cur = 25, maxVol = 25))
    }

    @Test
    fun restoreScalesAcrossStepChangesWithoutRoundingUpOrMutingAudibleStep() {
        assertEquals(21, LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = 15, cur = 25, maxVol = 25))
        assertEquals(7, LineOutVolumePolicy.restoreTarget(saved = 13, savedMax = 25, cur = 15, maxVol = 15))
        assertEquals(1, LineOutVolumePolicy.restoreTarget(saved = 1, savedMax = 60, cur = 25, maxVol = 25))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 1, savedMax = 60, cur = 1, maxVol = 25))
    }

    @Test
    fun restoreHandlesCorruptLegacyAndBoundaryValuesWithoutThrowing() {
        assertNull(LineOutVolumePolicy.restoreTarget(saved = -1, savedMax = 25, cur = 25, maxVol = 25))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 5, savedMax = 15, cur = 5, maxVol = 0))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 5, savedMax = 15, cur = 5, maxVol = -1))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = 20, savedMax = -1, cur = 15, maxVol = 15))
        assertNull(LineOutVolumePolicy.restoreTarget(saved = Int.MAX_VALUE, savedMax = 15, cur = 25, maxVol = 25))
        assertEquals(15, LineOutVolumePolicy.restoreTarget(saved = Int.MAX_VALUE, savedMax = 15, cur = 25, maxVol = 15))
    }

    @Test
    fun shouldClearSavedSnapshotOnlyWhenRealCaseConfirmsLineOutOff() {
        assertTrue(LineOutVolumePolicy.shouldClearSavedSnapshot(simulated = false, confirmedLineOut = false))
        assertFalse(LineOutVolumePolicy.shouldClearSavedSnapshot(simulated = true, confirmedLineOut = false))
        assertFalse(LineOutVolumePolicy.shouldClearSavedSnapshot(simulated = false, confirmedLineOut = true))
        assertFalse(LineOutVolumePolicy.shouldClearSavedSnapshot(simulated = false, confirmedLineOut = null))
    }
}
