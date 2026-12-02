// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeAutoSwitchControllerTest {
    private val kumiShort = "org.mindone.snapcase/.ime.SnapStripImeService"
    private val kumiFull = "org.mindone.snapcase/org.mindone.snapcase.ime.SnapStripImeService"
    private val gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
    private val heliboard = "helium314.keyboard/.latin.LatinIME"

    @Test
    fun canonicalizesShortAndFullComponentNames() {
        assertEquals(kumiFull, ImeAutoSwitchController.canonicalImeId(kumiShort))
        assertEquals(kumiFull, ImeAutoSwitchController.canonicalImeId(kumiFull))
        assertTrue(ImeAutoSwitchController.sameIme(kumiShort, kumiFull))
        assertFalse(ImeAutoSwitchController.sameIme(kumiShort, gboard))
        assertNull(ImeAutoSwitchController.canonicalImeId("   "))
    }

    @Test
    fun disabledToggleAlwaysNoOps() {
        val state = ImeAutoSwitchState(enabled = false, savedPreviousImeId = gboard, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), gboard, canWriteSecureSettings = true)
        assertEquals(ImeSwitchDecision.NoOp, ImeAutoSwitchController.decide(true, state, sys))
        assertEquals(ImeSwitchDecision.NoOp, ImeAutoSwitchController.decide(false, state, sys))
    }

    @Test
    fun attachWithPermissionSavesCurrentAndSwitchesToKumi() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), gboard, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys)
        assertEquals(ImeSwitchDecision.SwitchToKumi(kumiImeId = kumiShort, savedPreviousImeId = gboard), decision)
    }

    @Test
    fun detachWithPermissionRestoresExactSavedIme() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(heliboard, gboard, kumiShort), kumiFull, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = gboard,
                preferPrevious = false,
                useSecureSettings = true,
                useImeServiceFallback = false,
            ),
            decision,
        )
    }

    @Test
    fun repeatedAttachedEventDoesNotOverrideManualUserSwitch() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, heliboard, kumiShort), heliboard, canWriteSecureSettings = true)
        assertEquals(ImeSwitchDecision.NoOp, ImeAutoSwitchController.decide(attached = true, state = state, system = sys))
    }

    @Test
    fun detachDoesNotClobberManualSwitchAwayFromKumi() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, heliboard, kumiShort), heliboard, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = null, lastAppliedAttached = false), decision)
    }

    @Test
    fun attachWithoutPermissionRecordsPreviousForDetachRestore() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), gboard, canWriteSecureSettings = false)
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = gboard, lastAppliedAttached = true), decision)
    }

    @Test
    fun detachWithoutPermissionUsesImeServiceWithSavedTarget() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), kumiShort, canWriteSecureSettings = false)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = gboard,
                preferPrevious = false,
                useSecureSettings = false,
                useImeServiceFallback = true,
            ),
            decision,
        )
    }

    @Test
    fun detachFallsBackWhenSavedImeWasDisabled() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(heliboard, kumiShort), kumiShort, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = heliboard,
                preferPrevious = true,
                useSecureSettings = true,
                useImeServiceFallback = true,
            ),
            decision,
        )
    }

    @Test
    fun initialDetachedBaselineDoesNotKickUserOutOfManuallyChosenKumi() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = null)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), kumiShort, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = null, lastAppliedAttached = false), decision)
    }

    @Test
    fun offlineDetachAcrossRebootRestoresSavedIme() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), kumiShort, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = gboard,
                preferPrevious = false,
                useSecureSettings = true,
                useImeServiceFallback = false,
            ),
            decision,
        )
    }

    @Test
    fun attachDoesNotOverwriteSavedPreviousWithKumiItself() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), kumiFull, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = gboard, lastAppliedAttached = true), decision)
    }

    @Test
    fun attachWhenKumiImeIsNotEnabledDoesNotSwitch() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard), gboard, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = null, lastAppliedAttached = true), decision)
    }

    @Test
    fun forceSyncSwitchesImmediatelyWhenPermissionJustGranted() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), gboard, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys, forceSync = true)
        assertEquals(ImeSwitchDecision.SwitchToKumi(kumiImeId = kumiShort, savedPreviousImeId = gboard), decision)
    }

    @Test
    fun forceSyncWhileDetachedDoesNotKickUserOutOfManuallyChosenKumi() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = null)
        val sys = ImeSystemSnapshot(kumiShort, listOf(gboard, kumiShort), kumiShort, canWriteSecureSettings = true)
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys, forceSync = true)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = null, lastAppliedAttached = false), decision)
    }
}
