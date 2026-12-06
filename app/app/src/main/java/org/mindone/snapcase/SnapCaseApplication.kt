// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase

import android.app.Application
import org.mindone.snapcase.ime.ImeAutoSwitchMonitor
import org.mindone.snapcase.kumi.ScreenOffMediaMonitor

class SnapCaseApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ImeAutoSwitchMonitor.start(this)
        ScreenOffMediaMonitor.start(this)
    }
}
