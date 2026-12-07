// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffMediaPolicyTest {

    @Test
    fun enablesTransportHoldOnScreenOffAndReleasesOnUnlockedWake() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertTrue(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.autoHoldApplied)

        assertEquals(ScreenOffHoldAction.ReleaseHoldDelayed, policy.onScreenOn(isKeyguardLocked = false))
        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onUserPresent())
        assertTrue(policy.shouldApply(HoldMode.Off))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn(isKeyguardLocked = false))
    }

    @Test
    fun keepsTransportHoldWhenWakingOntoLockscreenUntilUnlocked() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.autoHoldApplied)

        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn(isKeyguardLocked = true))
        assertTrue(policy.shouldApply(HoldMode.TransportOnly))
        assertFalse(policy.shouldApply(HoldMode.Off))

        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onUserPresent())
        assertTrue(policy.shouldApply(HoldMode.Off))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
    }

    @Test
    fun enablesTransportHoldOnLockscreenWakeIfNotYetApplied() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = false)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOn(isKeyguardLocked = true))
        assertTrue(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.autoHoldApplied)
    }

    @Test
    fun disabledSettingDoesNothingOnScreenOff() {
        val policy = ScreenOffMediaPolicy(enabled = false, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOff())
        assertFalse(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn(isKeyguardLocked = true))
    }

    @Test
    fun manualFullLockIsNotOverriddenOnWake() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        policy.onManualHoldMode(HoldMode.FullLock)
        assertFalse(policy.autoHoldApplied)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOn(isKeyguardLocked = true))
        policy.onManualHoldMode(HoldMode.FullLock)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn(isKeyguardLocked = false))
        assertEquals(ScreenOffHoldAction.None, policy.onUserPresent())
    }

    @Test
    fun fastWakeOntoLockscreenDuringInFlightScreenOffKeepsTransportHold() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOn(isKeyguardLocked = true))
        assertTrue(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.autoHoldApplied)
    }

    @Test
    fun fastUnlockDuringInFlightScreenOffTriggersImmediateRelease() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn(isKeyguardLocked = false))
        assertFalse(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.shouldApply(HoldMode.Off))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
    }

    @Test
    fun fastSleepDuringInFlightReleaseReappliesTransportHold() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onUserPresent())
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onHoldApplied(HoldMode.Off))
    }

    @Test
    fun togglingSettingReconcilesCurrentScreenAndKeyguardState() {
        val policy = ScreenOffMediaPolicy(enabled = false, screenInteractive = true, keyguardLocked = true)
        assertEquals(
            ScreenOffHoldAction.EnableTransportHold,
            policy.onSettingChanged(true, isInteractive = true, isKeyguardLocked = true),
        )
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(
            ScreenOffHoldAction.ReleaseHoldNow,
            policy.onSettingChanged(false, isInteractive = true, isKeyguardLocked = true),
        )
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
    }

    @Test
    fun reattachWhileLockedOrScreenOffReappliesTransportHold() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(
            ScreenOffHoldAction.EnableTransportHold,
            policy.onCaseAttached(isInteractive = true, isKeyguardLocked = true),
        )
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(
            ScreenOffHoldAction.None,
            policy.onCaseAttached(isInteractive = true, isKeyguardLocked = false),
        )
        assertFalse(policy.autoHoldApplied)
    }

    @Test
    fun delayedReleaseCancelsIfKeyguardReengagesBeforeDelayExpires() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.ReleaseHoldDelayed, policy.onScreenOn(isKeyguardLocked = false))
        policy.syncState(isInteractive = true, isKeyguardLocked = true)
        assertFalse(policy.shouldApply(HoldMode.Off))
    }
}
