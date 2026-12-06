// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.remap

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackspacePolicyTest {
    private val selfPkg = "org.mindone.snapcase"
    private val excluded = setOf("com.termux")

    @Test
    fun backspaceAsBackSkipsOwnAppAndExcludedContexts() {
        assertFalse(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = false,
                editable = false,
                fgPkg = selfPkg,
                selfPkg = selfPkg,
                keyTesterActive = false,
                excluded = excluded,
            ),
        )
        assertFalse(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = false,
                editable = false,
                fgPkg = "com.android.settings",
                selfPkg = selfPkg,
                keyTesterActive = true,
                excluded = excluded,
            ),
        )
        assertFalse(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = false,
                editable = false,
                fgPkg = "com.termux",
                selfPkg = selfPkg,
                keyTesterActive = false,
                excluded = excluded,
            ),
        )
        assertFalse(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = true,
                editable = false,
                fgPkg = "com.android.launcher",
                selfPkg = selfPkg,
                keyTesterActive = false,
                excluded = excluded,
            ),
        )
        assertFalse(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = false,
                editable = true,
                fgPkg = "com.android.settings",
                selfPkg = selfPkg,
                keyTesterActive = false,
                excluded = excluded,
            ),
        )
        assertTrue(
            RemapAccessibilityService.shouldInterceptBackspaceAsBack(
                backspaceAsBack = true,
                onHome = false,
                editable = false,
                fgPkg = "com.android.settings",
                selfPkg = selfPkg,
                keyTesterActive = false,
                excluded = excluded,
            ),
        )
    }

    @Test
    fun hardwareMediaGesturesPreventDoubleDelayOnBackspace() {
        assertTrue(RemapAccessibilityService.shouldDelayBackspaceForMedia(mediaDoubleTap = true, hardwareMediaGesturesActive = false))
        assertFalse(RemapAccessibilityService.shouldDelayBackspaceForMedia(mediaDoubleTap = true, hardwareMediaGesturesActive = true))
        assertFalse(RemapAccessibilityService.shouldDelayBackspaceForMedia(mediaDoubleTap = false, hardwareMediaGesturesActive = false))
    }

    @Test
    fun mediaKeysPassThroughToOwnAppWhenUnlocked() {
        assertTrue(RemapAccessibilityService.shouldPassMediaKeyToApp(KeyEvent.KEYCODE_SPACE, locked = false, fgPkg = selfPkg, selfPkg = selfPkg))
        assertTrue(RemapAccessibilityService.shouldPassMediaKeyToApp(KeyEvent.KEYCODE_DEL, locked = false, fgPkg = selfPkg, selfPkg = selfPkg))
        assertFalse(RemapAccessibilityService.shouldPassMediaKeyToApp(KeyEvent.KEYCODE_DEL, locked = true, fgPkg = selfPkg, selfPkg = selfPkg))
        assertFalse(RemapAccessibilityService.shouldPassMediaKeyToApp(KeyEvent.KEYCODE_DEL, locked = false, fgPkg = "com.android.settings", selfPkg = selfPkg))
        assertFalse(RemapAccessibilityService.shouldPassMediaKeyToApp(KeyEvent.KEYCODE_SHIFT_LEFT, locked = false, fgPkg = selfPkg, selfPkg = selfPkg))
    }

    @Test
    fun recentTypingGuardSuppressesMediaDoubleTap() {
        assertFalse(RemapAccessibilityService.shouldSuppressMediaForRecentTyping(nowMs = 1000L, lastTypingMs = 0L))
        assertTrue(RemapAccessibilityService.shouldSuppressMediaForRecentTyping(nowMs = 1500L, lastTypingMs = 1000L))
        assertTrue(RemapAccessibilityService.shouldSuppressMediaForRecentTyping(nowMs = 2800L, lastTypingMs = 1000L))
        assertFalse(RemapAccessibilityService.shouldSuppressMediaForRecentTyping(nowMs = 2801L, lastTypingMs = 1000L))

        assertTrue(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_A, hasCtrlOrAltOrMeta = false))
        assertTrue(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_ENTER, hasCtrlOrAltOrMeta = false))
        assertFalse(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_A, hasCtrlOrAltOrMeta = true))
        assertFalse(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_SHIFT_LEFT, hasCtrlOrAltOrMeta = false))
        assertFalse(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_SPACE, hasCtrlOrAltOrMeta = false))
        assertFalse(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_DEL, hasCtrlOrAltOrMeta = false))
        assertFalse(RemapAccessibilityService.isTypingActivityKey(KeyEvent.KEYCODE_VOLUME_UP, hasCtrlOrAltOrMeta = false))
    }

    @Test
    fun interactiveWindowTrackingOnlyRunsWithHardwareKeyboardAndShortcuts() {
        assertFalse(RemapAccessibilityService.shouldEnableInteractiveWindowTracking(hardwareKeyboardAttached = false, needsWindowShortcuts = true))
        assertFalse(RemapAccessibilityService.shouldEnableInteractiveWindowTracking(hardwareKeyboardAttached = true, needsWindowShortcuts = false))
        assertTrue(RemapAccessibilityService.shouldEnableInteractiveWindowTracking(hardwareKeyboardAttached = true, needsWindowShortcuts = true))

        val disabledFlags = RemapAccessibilityService.computeServiceFlags(
            AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS,
            enableInteractiveWindows = false,
        )
        assertEquals(AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS, disabledFlags)

        val enabledFlags = RemapAccessibilityService.computeServiceFlags(
            AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS,
            enableInteractiveWindows = true,
        )
        assertEquals(
            AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS,
            enabledFlags,
        )

        assertEquals(0, RemapAccessibilityService.computeServiceEventTypes(enableInteractiveWindows = false))
        assertEquals(
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
            RemapAccessibilityService.computeServiceEventTypes(enableInteractiveWindows = true),
        )
    }
}
