// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mindone.snapcase.data.AppSettings

class ImeAutoSwitchControllerTest {
    private val kumiShort = "org.mindone.snapcase/.ime.SnapStripImeService"
    private val kumiFull = "org.mindone.snapcase/org.mindone.snapcase.ime.SnapStripImeService"
    private val gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
    private val heliboard = "helium314.keyboard/.latin.LatinIME"
    private val voiceIme = "com.google.android.tts/com.google.android.apps.speech.tts.googletts.settings.asr.voiceime.VoiceInputMethodService"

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

    @Test
    fun appSettingsDefaultsAutoSwitchOnForZeroPermissionDetachRestore() {
        assertTrue(AppSettings().imeAutoSwitchOnCase)
    }

    @Test
    fun detachFallbackSkipsAuxiliaryVoiceIme() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(voiceIme, gboard, kumiShort),
            currentImeId = kumiShort,
            canWriteSecureSettings = false,
            auxiliaryImeIds = setOf(voiceIme),
        )
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys)
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = gboard,
                preferPrevious = true,
                useSecureSettings = false,
                useImeServiceFallback = true,
            ),
            decision,
        )
    }

    @Test
    fun attachNeverOverwritesSavedPreviousWithAuxiliaryVoiceIme() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = false)
        val sys = ImeSystemSnapshot(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(voiceIme, gboard, kumiShort),
            currentImeId = voiceIme,
            canWriteSecureSettings = false,
            auxiliaryImeIds = setOf(voiceIme),
        )
        val decision = ImeAutoSwitchController.decide(attached = true, state = state, system = sys)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = gboard, lastAppliedAttached = true), decision)
    }

    @Test
    fun liveDetachRestoresEvenWhenLastAppliedAttachedWasStaleOrNull() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = null, lastAppliedAttached = null)
        val sys = ImeSystemSnapshot(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(voiceIme, gboard, kumiShort),
            currentImeId = kumiShort,
            canWriteSecureSettings = false,
            auxiliaryImeIds = setOf(voiceIme),
        )
        val decision = ImeAutoSwitchController.decide(
            attached = false,
            state = state,
            system = sys,
            liveDetach = true,
        )
        assertEquals(
            ImeSwitchDecision.RestorePrevious(
                targetImeId = gboard,
                preferPrevious = true,
                useSecureSettings = false,
                useImeServiceFallback = true,
            ),
            decision,
        )
    }

    @Test
    fun detachKeepsKumiWhenAnotherHardwareKeyboardIsAttached() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, kumiShort),
            currentImeId = kumiShort,
            canWriteSecureSettings = false,
            otherHardwareKeyboardAttached = true,
        )
        val decision = ImeAutoSwitchController.decide(
            attached = false,
            state = state,
            system = sys,
            liveDetach = true,
        )
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = gboard, lastAppliedAttached = false), decision)
    }

    @Test
    fun detachDoesNotRestoreWhenKumiIsTheOnlyEnabledIme() {
        val state = ImeAutoSwitchState(enabled = true, savedPreviousImeId = gboard, lastAppliedAttached = true)
        val sys = ImeSystemSnapshot(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(kumiShort),
            currentImeId = kumiShort,
            canWriteSecureSettings = false,
        )
        val decision = ImeAutoSwitchController.decide(attached = false, state = state, system = sys, liveDetach = true)
        assertEquals(ImeSwitchDecision.UpdateTracking(savedPreviousImeId = null, lastAppliedAttached = false), decision)
    }

    @Test
    fun executeRestoreWaitsForAsyncSwitchByIdWithoutCallingSwitchToPrevious() = runBlocking {
        var active = kumiShort
        var prevCalls = 0
        var awaitCalls = 0
        val ok = ImeAutoSwitchController.executeRestore(
            targetImeId = gboard,
            preferPrevious = false,
            switchById = { id -> active = id },
            switchToPrevious = {
                prevCalls++
                true
            },
            switchToNext = { false },
            leftKumi = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
            awaitChange = {
                awaitCalls++
                !ImeAutoSwitchController.sameIme(active, kumiShort)
            },
        )
        assertTrue(ok)
        assertEquals(1, awaitCalls)
        assertEquals(0, prevCalls)
    }

    @Test
    fun executeRestoreEscapesIntraKumiSubtypeTrapWhenSwitchToPreviousStaysOnKumi() = runBlocking {
        var active = kumiShort
        var switchByIdTarget: String? = null
        val ok = ImeAutoSwitchController.executeRestore(
            targetImeId = gboard,
            preferPrevious = true,
            switchById = { id ->
                switchByIdTarget = id
                active = id
            },
            switchToPrevious = { true },
            switchToNext = { false },
            leftKumi = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
            awaitChange = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
        )
        assertTrue(ok)
        assertEquals(gboard, switchByIdTarget)
    }

    @Test
    fun executeRestoreReturnsFalseWhenAllAttemptsLeaveKumiActive() = runBlocking {
        val ok = ImeAutoSwitchController.executeRestore(
            targetImeId = gboard,
            preferPrevious = false,
            switchById = {},
            switchToPrevious = { true },
            switchToNext = { true },
            leftKumi = { false },
            awaitChange = { false },
        )
        assertFalse(ok)
    }

    @Test
    fun inputViewSuppressedWhileDetachRestoreIsPending() {
        assertFalse(
            SnapStripImeService.shouldShowInputView(
                stripEnabled = true,
                editableInput = true,
                actualPasswordField = false,
                hasHardwareKeyboard = false,
                alwaysShowStrip = true,
                userDismissed = false,
                showOnTypingOnly = true,
                typingActive = false,
                suppressForRestore = true,
            ),
        )
        assertFalse(
            SnapStripImeService.shouldShowOnRequest(
                flags = 1,
                stripEnabled = true,
                editableInput = true,
                actualPasswordField = false,
                hasHardwareKeyboard = false,
                alwaysShowStrip = true,
                userDismissed = false,
                showOnTypingOnly = true,
                typingActive = false,
                suppressForRestore = true,
            ),
        )
        assertTrue(
            SnapStripImeService.shouldShowInputView(
                stripEnabled = true,
                editableInput = true,
                actualPasswordField = false,
                hasHardwareKeyboard = false,
                alwaysShowStrip = true,
                userDismissed = false,
                showOnTypingOnly = true,
                typingActive = false,
                suppressForRestore = false,
            ),
        )
    }
}
