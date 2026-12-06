// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffMediaPolicyTest {

    @Test
    fun enablesTransportHoldOnScreenOffAndReleasesOnWake() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertTrue(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertTrue(policy.autoHoldApplied)

        assertEquals(ScreenOffHoldAction.ReleaseHoldDelayed, policy.onScreenOn())
        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onUserPresent())
        assertTrue(policy.shouldApply(HoldMode.Off))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn())
    }

    @Test
    fun disabledSettingDoesNothingOnScreenOff() {
        val policy = ScreenOffMediaPolicy(enabled = false, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOff())
        assertFalse(policy.shouldApply(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn())
    }

    @Test
    fun manualFullLockIsNotOverriddenOnWake() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        policy.onManualHoldMode(HoldMode.FullLock)
        assertFalse(policy.autoHoldApplied)
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn())
        assertEquals(ScreenOffHoldAction.None, policy.onUserPresent())
    }

    @Test
    fun fastWakeDuringInFlightScreenOffTriggersImmediateRelease() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onScreenOff())
        assertEquals(ScreenOffHoldAction.None, policy.onScreenOn())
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
    fun togglingSettingReconcilesCurrentScreenState() {
        val policy = ScreenOffMediaPolicy(enabled = false, screenInteractive = false)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onSettingChanged(true, isInteractive = false))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.ReleaseHoldNow, policy.onSettingChanged(false, isInteractive = false))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.Off))
        assertFalse(policy.autoHoldApplied)
    }

    @Test
    fun reattachWhileScreenOffReappliesTransportHold() {
        val policy = ScreenOffMediaPolicy(enabled = true, screenInteractive = true)
        assertEquals(ScreenOffHoldAction.EnableTransportHold, policy.onCaseAttached(isInteractive = false))
        assertEquals(ScreenOffHoldAction.None, policy.onHoldApplied(HoldMode.TransportOnly))
        assertEquals(ScreenOffHoldAction.None, policy.onCaseAttached(isInteractive = true))
        assertFalse(policy.autoHoldApplied)
    }
}
