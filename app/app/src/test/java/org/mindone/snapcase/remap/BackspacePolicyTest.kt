// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.remap

import android.view.KeyEvent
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
}
