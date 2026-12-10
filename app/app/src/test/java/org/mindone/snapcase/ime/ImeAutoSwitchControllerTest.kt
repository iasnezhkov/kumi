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

    @Test
    fun detachedPassThroughCyclesLanguagesInBothDirectionsOnSameVirtualIme() {
        val en = ImeSubtypeRef(gboard, index = 0)
        val ru = ImeSubtypeRef(gboard, index = 1)
        val ja = ImeSubtypeRef(gboard, index = 2)
        val subtypes = mapOf(gboard to listOf(en, ru, ja))

        val fromEn = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, kumiShort),
            subtypesByIme = subtypes,
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = en.index,
        )
        assertEquals(DetachedPassThroughTarget(gboard, ru.index), fromEn)

        val fromRu = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, kumiShort),
            subtypesByIme = subtypes,
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = ru.index,
        )
        assertEquals(DetachedPassThroughTarget(gboard, ja.index), fromRu)

        val fromJa = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, kumiShort),
            subtypesByIme = subtypes,
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = ja.index,
        )
        assertEquals(DetachedPassThroughTarget(gboard, en.index), fromJa)
    }

    @Test
    fun detachedPassThroughSkipsAuxiliarySubtypesInsideVirtualIme() {
        val en = ImeSubtypeRef(gboard, index = 0)
        val ru = ImeSubtypeRef(gboard, index = 1)
        val voice = ImeSubtypeRef(gboard, index = 2, isAuxiliary = true, mode = "voice")
        val target = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, voiceIme, kumiShort),
            auxiliaryImeIds = setOf(voiceIme),
            subtypesByIme = mapOf(gboard to listOf(en, ru, voice)),
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = ru.index,
        )
        assertEquals(DetachedPassThroughTarget(gboard, en.index), target)
    }

    @Test
    fun detachedPassThroughSwitchesToSecondVirtualImeWhenOriginHasOneLanguage() {
        val gboardEn = ImeSubtypeRef(gboard, index = 0)
        val heliEn = ImeSubtypeRef(heliboard, index = 0)
        val target = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, heliboard, kumiShort),
            subtypesByIme = mapOf(gboard to listOf(gboardEn), heliboard to listOf(heliEn)),
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = gboardEn.index,
        )
        assertEquals(DetachedPassThroughTarget(heliboard, heliEn.index), target)
    }

    @Test
    fun detachedPassThroughReturnsToSingleLanguageVirtualImeInsteadOfStayingOnKumi() {
        val en = ImeSubtypeRef(gboard, index = 0)
        val target = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(gboard, kumiShort),
            subtypesByIme = mapOf(gboard to listOf(en)),
            lastSubtypeImeId = gboard,
            lastSubtypeIndex = en.index,
        )
        assertEquals(DetachedPassThroughTarget(gboard, en.index), target)
    }

    @Test
    fun detachedPassThroughReturnsNullWhenOnlyKumiAndAuxiliaryImesEnabled() {
        assertNull(
            ImeAutoSwitchController.pickDetachedPassThroughTarget(
                kumiImeId = kumiShort,
                enabledImeIds = listOf(kumiShort, voiceIme),
                auxiliaryImeIds = setOf(voiceIme),
            ),
        )
    }

    @Test
    fun detachedPassThroughFallsBackToSavedPreviousWhenOriginUnknown() {
        val target = ImeAutoSwitchController.pickDetachedPassThroughTarget(
            kumiImeId = kumiShort,
            enabledImeIds = listOf(heliboard, gboard, kumiShort),
            lastSubtypeImeId = null,
            lastSubtypeIndex = null,
            savedPreviousImeId = gboard,
        )
        assertEquals(DetachedPassThroughTarget(gboard, null), target)
    }

    @Test
    fun shouldPassThroughDetachedEnforcesAllHardwareTriStateRestartAndLazyGuards() {
        var virtualChecks = 0
        val countVirtual = {
            virtualChecks++
            true
        }
        assertTrue(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = true,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = false,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertEquals(1, virtualChecks)
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = null,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = false,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = false,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = false,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = true,
                editableInput = true,
                restarting = true,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = false,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = true,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = true,
                detachPending = false,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = true,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = true,
                guardAllowsArm = true,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertFalse(
            ImeAutoSwitchController.shouldPassThroughDetached(
                autoSwitchEnabled = true,
                editableInput = true,
                restarting = false,
                caseAttached = false,
                otherHardwareKeyboardAttached = false,
                anyCaseUsbPresent = false,
                detachPending = false,
                guardAllowsArm = false,
                hasNonAuxVirtualIme = countVirtual,
            ),
        )
        assertEquals(1, virtualChecks)
    }

    @Test
    fun detachedPassThroughGuardBreaksPingPongLoopAndClearsAfterCooldown() {
        val guard = DetachedPassThroughGuard(windowMs = 2_000L, maxArmsInWindow = 3, cooldownMs = 2_500L)
        assertTrue(guard.canArm(1_000L))
        assertTrue(guard.recordArm(1_000L))
        assertTrue(guard.recordArm(1_400L))
        assertTrue(guard.recordArm(1_800L))
        assertFalse(guard.canArm(1_900L))
        assertFalse(guard.recordArm(2_000L))
        assertFalse(guard.canArm(4_299L))
        assertTrue(guard.canArm(4_300L))

        guard.recordFailure(5_000L)
        assertFalse(guard.canArm(6_000L))
        assertTrue(guard.canArm(7_500L))

        guard.recordFailure(8_000L)
        guard.reset()
        assertTrue(guard.canArm(8_100L))
    }

    @Test
    fun executeDetachedPassThroughPrefersTargetSubtypeSwitch() = runBlocking {
        var active = kumiShort
        var subtypeCalls = 0
        var idCalls = 0
        val ok = ImeAutoSwitchController.executeDetachedPassThrough(
            targetImeId = gboard,
            hasTargetSubtype = true,
            switchByIdAndSubtype = {
                subtypeCalls++
                active = gboard
            },
            switchById = {
                idCalls++
                active = it
            },
            switchToPrevious = { false },
            leftKumi = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
            awaitChange = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
        )
        assertTrue(ok)
        assertEquals(1, subtypeCalls)
        assertEquals(0, idCalls)
    }

    @Test
    fun executeDetachedPassThroughFallsBackToIdWhenTargetSubtypeNull() = runBlocking {
        var active = kumiShort
        var idTarget: String? = null
        val ok = ImeAutoSwitchController.executeDetachedPassThrough(
            targetImeId = gboard,
            hasTargetSubtype = false,
            switchByIdAndSubtype = {},
            switchById = {
                idTarget = it
                active = it
            },
            switchToPrevious = { false },
            leftKumi = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
            awaitChange = { !ImeAutoSwitchController.sameIme(active, kumiShort) },
        )
        assertTrue(ok)
        assertEquals(gboard, idTarget)
    }
}
