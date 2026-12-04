// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.mindone.snapcase.data.SettingsRepository
import org.mindone.snapcase.kumi.SnapLiveMirror
import org.mindone.snapcase.system.DeviceState
import org.mindone.snapcase.transport.CaseKind
import org.mindone.snapcase.transport.CaseUsb

object ImeAutoSwitchMonitor {
    private const val TAG = "KumiImeSwitch"
    private const val DETACH_DEBOUNCE_MS = 1_200L
    private const val RESTORE_SUPPRESS_MS = 1_500L

    private data class PendingRestore(
        val targetImeId: String?,
        val preferPrevious: Boolean,
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        Log.w(TAG, "auto-switch coroutine failed: ${error.javaClass.simpleName}: ${error.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val started = AtomicBoolean(false)
    private val mutex = Mutex()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var imeService: SnapStripImeService? = null

    @Volatile
    private var pendingRestore: PendingRestore? = null

    @Volatile
    private var detachedAtElapsedMs: Long = 0L

    @Volatile
    private var initialReconciled: Boolean = false

    @Volatile
    private var suppressUntilElapsedMs: Long = 0L

    @Volatile
    private var restoringInFlight: Boolean = false

    private var detachJob: Job? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val app = appContext ?: context.applicationContext
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    if (device != null && CaseUsb.kindOf(device.vendorId, device.productId) == CaseKind.NONE) {
                        return
                    }
                    if (!isCaseKeyboardAttached(app)) {
                        scheduleDetachCheck(app)
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    handleWakeReconcile(app)
                }
            }
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (!started.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            app.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        }.onFailure { error ->
            Log.w(TAG, "registerReceiver failed: ${error.message}")
        }
        scope.launch {
            var sawFirst = false
            DeviceState.snapInputDevices(app)
                .map { it.isNotEmpty() }
                .distinctUntilChanged()
                .catch { emit(false) }
                .collect { attached ->
                    val initial = !sawFirst
                    sawFirst = true
                    detachJob?.cancel()
                    detachJob = null
                    if (attached) {
                        detachedAtElapsedMs = 0L
                        pendingRestore = null
                        clearSuppression()
                        scope.launch {
                            evaluate(app, attached = true, forceSync = false, liveDetach = false)
                            initialReconciled = true
                        }
                    } else if (initial) {
                        detachedAtElapsedMs = 0L
                        if (!DeviceState.usbPresence(app).service) {
                            scope.launch {
                                evaluate(app, attached = false, forceSync = false, liveDetach = false)
                                initialReconciled = true
                            }
                        } else {
                            initialReconciled = true
                        }
                    } else {
                        detachedAtElapsedMs = SystemClock.elapsedRealtime()
                        detachJob = scope.launch {
                            delay(DETACH_DEBOUNCE_MS)
                            finalizeDetach(app)
                        }
                    }
                }
        }
    }

    fun attachImeService(service: SnapStripImeService) {
        start(service.applicationContext)
        imeService = service
    }

    fun detachImeService(service: SnapStripImeService) {
        if (imeService === service) {
            imeService = null
        }
    }

    fun onImeTokenReady(service: SnapStripImeService) {
        start(service.applicationContext)
        imeService = service
        if (pendingRestore != null) {
            scope.launch { attemptPendingRestore(service) }
        }
    }

    fun onHardwareKeyboardRemoved(context: Context) {
        val app = context.applicationContext
        start(app)
        if (!isCaseKeyboardAttached(app)) {
            scheduleDetachCheck(app)
        }
    }

    fun shouldSuppressInputView(context: Context): Boolean {
        val app = appContext ?: context.applicationContext
        if (isCaseKeyboardAttached(app) || DeviceState.hasOtherHardwareKeyboard(app) || DeviceState.usbPresence(app).service) {
            suppressUntilElapsedMs = 0L
            return false
        }
        val now = SystemClock.elapsedRealtime()
        if (restoringInFlight) return now < suppressUntilElapsedMs
        return now < suppressUntilElapsedMs
    }

    fun onImeStartInput(service: SnapStripImeService, editableInput: Boolean = true) {
        val app = appContext ?: service.applicationContext
        imeService = service
        if (isCaseKeyboardAttached(app) || DeviceState.hasOtherHardwareKeyboard(app) || DeviceState.usbPresence(app).service) {
            detachedAtElapsedMs = 0L
            pendingRestore = null
            clearSuppression()
            return
        }
        if (pendingRestore != null) {
            suppressUntilElapsedMs = SystemClock.elapsedRealtime() + RESTORE_SUPPRESS_MS
            scope.launch { attemptPendingRestore(service) }
            return
        }
        val detachedAt = detachedAtElapsedMs
        if (detachJob?.isActive == true && detachedAt > 0L) {
            val elapsed = SystemClock.elapsedRealtime() - detachedAt
            val usb = DeviceState.usbPresence(app)
            if (!usb.service && (elapsed >= DETACH_DEBOUNCE_MS || (editableInput && !usb.anyCaseUsb))) {
                detachJob?.cancel()
                detachJob = null
                suppressUntilElapsedMs = SystemClock.elapsedRealtime() + RESTORE_SUPPRESS_MS
                scope.launch { finalizeDetach(app) }
                return
            }
        }
        if (!initialReconciled && !DeviceState.usbPresence(app).service) {
            scope.launch {
                evaluate(app, attached = false, forceSync = false, liveDetach = false)
                initialReconciled = true
            }
        }
    }

    fun reconcileNow(context: Context, forceSync: Boolean = false) {
        val app = context.applicationContext
        start(app)
        scope.launch {
            val attached = isCaseKeyboardAttached(app)
            if (attached) {
                detachJob?.cancel()
                detachJob = null
                detachedAtElapsedMs = 0L
                pendingRestore = null
                clearSuppression()
            } else if (DeviceState.usbPresence(app).service) {
                return@launch
            }
            evaluate(app, attached = attached, forceSync = forceSync, liveDetach = false)
            initialReconciled = true
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        start(app)
        scope.launch {
            mutex.withLock {
                runCatching { SettingsRepository.from(app).setImeAutoSwitchOnCase(enabled) }
            }
            if (enabled) {
                val attached = isCaseKeyboardAttached(app)
                if (attached) {
                    detachJob?.cancel()
                    detachJob = null
                    detachedAtElapsedMs = 0L
                    pendingRestore = null
                    clearSuppression()
                } else if (DeviceState.usbPresence(app).service) {
                    return@launch
                }
                evaluate(app, attached = attached, forceSync = true, liveDetach = false)
            } else {
                detachJob?.cancel()
                detachJob = null
                detachedAtElapsedMs = 0L
                pendingRestore = null
                clearSuppression()
            }
        }
    }

    fun scheduleDetachCheck(context: Context) {
        val app = context.applicationContext
        start(app)
        if (isCaseKeyboardAttached(app)) return
        if (detachedAtElapsedMs == 0L) {
            detachedAtElapsedMs = SystemClock.elapsedRealtime()
        }
        detachJob?.cancel()
        detachJob = scope.launch {
            val elapsed = SystemClock.elapsedRealtime() - detachedAtElapsedMs
            val remaining = (DETACH_DEBOUNCE_MS - elapsed).coerceAtLeast(0L)
            if (remaining > 0L) {
                delay(remaining)
            }
            finalizeDetach(app)
        }
    }

    suspend fun preferredVirtualKeyboardId(context: Context): String? {
        val app = context.applicationContext
        val snapshot = readSystemSnapshot(app)
        val saved = runCatching { SettingsRepository.from(app).settings.first().imeSavedPreviousId }.getOrNull()
        val sanitizedSaved = saved
            ?.takeUnless {
                ImeAutoSwitchController.sameIme(it, snapshot.kumiImeId) ||
                    ImeAutoSwitchController.isAuxiliaryIme(it, snapshot.auxiliaryImeIds)
            }
        val resolvedSaved = ImeAutoSwitchController.resolveEnabledImeId(sanitizedSaved, snapshot.enabledImeIds)
        if (resolvedSaved != null) return resolvedSaved
        val nonKumiEnabled = snapshot.enabledImeIds.filter { !ImeAutoSwitchController.sameIme(it, snapshot.kumiImeId) }
        return nonKumiEnabled.firstOrNull { !ImeAutoSwitchController.isAuxiliaryIme(it, snapshot.auxiliaryImeIds) }
            ?: nonKumiEnabled.firstOrNull()
    }

    fun hasWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun adbGrantCommand(context: Context): String =
        "adb shell pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}"

    fun isCaseKeyboardAttached(context: Context): Boolean {
        val manager = context.getSystemService(InputManager::class.java) ?: return false
        return manager.inputDeviceIds.any { id -> DeviceState.isCaseKeyboard(manager.getInputDevice(id)) }
    }

    internal fun currentDefaultImeId(context: Context): String? {
        val imm = context.getSystemService(InputMethodManager::class.java)
        return runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: runCatching { imm?.currentInputMethodInfo?.id }.getOrNull()
    }

    internal fun kumiImeId(context: Context): String {
        val imm = context.getSystemService(InputMethodManager::class.java)
        val enabledList = runCatching { imm?.enabledInputMethodList.orEmpty() }.getOrDefault(emptyList())
        return enabledList.firstOrNull { it.packageName == context.packageName }?.id
            ?: "${context.packageName}/${SnapStripImeService::class.java.name}"
    }

    private fun clearSuppression() {
        val wasSuppressed = suppressUntilElapsedMs > 0L
        suppressUntilElapsedMs = 0L
        if (wasSuppressed) {
            imeService?.updateInputViewShown()
        }
    }

    private fun handleWakeReconcile(app: Context) {
        if (isCaseKeyboardAttached(app) || DeviceState.hasOtherHardwareKeyboard(app) || DeviceState.usbPresence(app).service) {
            return
        }
        val service = imeService
        if (pendingRestore != null && service != null) {
            scope.launch { attemptPendingRestore(service) }
            return
        }
        val detachedAt = detachedAtElapsedMs
        if (detachJob?.isActive == true && detachedAt > 0L) {
            val elapsed = SystemClock.elapsedRealtime() - detachedAt
            if (elapsed >= DETACH_DEBOUNCE_MS) {
                detachJob?.cancel()
                detachJob = null
                scope.launch { finalizeDetach(app) }
            }
        }
    }

    private suspend fun finalizeDetach(app: Context) {
        detachedAtElapsedMs = 0L
        if (!isCaseKeyboardAttached(app) && !DeviceState.usbPresence(app).service) {
            SnapLiveMirror.onCaseDetached()
            evaluate(app, attached = false, forceSync = false, liveDetach = true)
            initialReconciled = true
        } else {
            clearSuppression()
        }
    }

    private suspend fun attemptPendingRestore(service: SnapStripImeService) = mutex.withLock {
        val pending = pendingRestore ?: return@withLock
        val app = appContext ?: service.applicationContext
        if (isCaseKeyboardAttached(app) || DeviceState.hasOtherHardwareKeyboard(app) || DeviceState.usbPresence(app).service) {
            pendingRestore = null
            clearSuppression()
            return@withLock
        }
        restoringInFlight = true
        suppressUntilElapsedMs = SystemClock.elapsedRealtime() + RESTORE_SUPPRESS_MS
        val switched = try {
            service.restorePreviousInputMethod(pending.targetImeId, pending.preferPrevious)
        } finally {
            restoringInFlight = false
        }
        Log.i(TAG, "pending restore target=${pending.targetImeId} preferPrev=${pending.preferPrevious} ok=$switched")
        if (switched) {
            pendingRestore = null
            clearSuppression()
            if (!isCaseKeyboardAttached(app)) {
                runCatching {
                    SettingsRepository.from(app).setImeAutoSwitchTracking(
                        savedPreviousId = null,
                        lastAppliedAttached = false,
                    )
                }
            }
        } else {
            clearSuppression()
        }
    }

    private suspend fun evaluate(
        context: Context,
        attached: Boolean,
        forceSync: Boolean,
        liveDetach: Boolean,
    ) = mutex.withLock {
        if (attached) {
            pendingRestore = null
            clearSuppression()
        }
        val repo = SettingsRepository.from(context)
        val settings = runCatching { repo.settings.first() }.getOrNull() ?: run {
            clearSuppression()
            return@withLock
        }
        val state = ImeAutoSwitchState(
            enabled = settings.imeAutoSwitchOnCase,
            savedPreviousImeId = settings.imeSavedPreviousId,
            lastAppliedAttached = settings.imeLastAppliedAttached,
        )
        val snapshot = readSystemSnapshot(context)
        val decision = ImeAutoSwitchController.decide(attached, state, snapshot, forceSync, liveDetach)
        Log.i(
            TAG,
            "evaluate attached=$attached liveDetach=$liveDetach force=$forceSync enabled=${state.enabled} " +
                "cur=${snapshot.currentImeId} decision=${decision.javaClass.simpleName}",
        )
        when (decision) {
            ImeSwitchDecision.NoOp -> {
                if (!attached) clearSuppression()
            }

            is ImeSwitchDecision.UpdateTracking -> {
                if (!attached) clearSuppression()
                runCatching {
                    repo.setImeAutoSwitchTracking(
                        savedPreviousId = decision.savedPreviousImeId,
                        lastAppliedAttached = decision.lastAppliedAttached,
                    )
                }
            }

            is ImeSwitchDecision.SwitchToKumi -> {
                val switched = putDefaultInputMethod(context, decision.kumiImeId)
                pendingRestore = null
                clearSuppression()
                runCatching {
                    repo.setImeAutoSwitchTracking(
                        savedPreviousId = decision.savedPreviousImeId,
                        lastAppliedAttached = if (switched) true else state.lastAppliedAttached,
                    )
                }
            }

            is ImeSwitchDecision.RestorePrevious -> {
                restoringInFlight = true
                suppressUntilElapsedMs = SystemClock.elapsedRealtime() + RESTORE_SUPPRESS_MS
                val switched = try {
                    executeRestore(context, decision)
                } finally {
                    restoringInFlight = false
                }
                Log.i(TAG, "restore target=${decision.targetImeId} preferPrev=${decision.preferPrevious} ok=$switched")
                if (isCaseKeyboardAttached(context)) {
                    pendingRestore = null
                    clearSuppression()
                    return@withLock
                }
                if (switched) {
                    pendingRestore = null
                    clearSuppression()
                    runCatching {
                        repo.setImeAutoSwitchTracking(
                            savedPreviousId = null,
                            lastAppliedAttached = false,
                        )
                    }
                } else {
                    pendingRestore = PendingRestore(decision.targetImeId, decision.preferPrevious)
                    clearSuppression()
                }
            }
        }
    }

    private suspend fun executeRestore(context: Context, decision: ImeSwitchDecision.RestorePrevious): Boolean {
        if (decision.useSecureSettings && !decision.useImeServiceFallback) {
            val target = decision.targetImeId ?: return false
            if (putDefaultInputMethod(context, target)) return true
            return imeService?.restorePreviousInputMethod(target, preferPrevious = false) == true
        }
        if (decision.useImeServiceFallback) {
            if (imeService?.restorePreviousInputMethod(decision.targetImeId, decision.preferPrevious) == true) {
                return true
            }
        }
        if (decision.useSecureSettings) {
            val target = decision.targetImeId ?: return false
            return putDefaultInputMethod(context, target)
        }
        return false
    }

    private fun readSystemSnapshot(context: Context): ImeSystemSnapshot {
        val imm = context.getSystemService(InputMethodManager::class.java)
        val enabledList = runCatching { imm?.enabledInputMethodList.orEmpty() }.getOrDefault(emptyList())
        val enabledIds = enabledList.map { it.id }
        val auxiliaryIds = enabledList
            .filter { info ->
                info.subtypeCount > 0 && (0 until info.subtypeCount).all { info.getSubtypeAt(it).isAuxiliary }
            }
            .map { it.id }
            .toSet()
        val kumiId = enabledList.firstOrNull { it.packageName == context.packageName }?.id
            ?: "${context.packageName}/${SnapStripImeService::class.java.name}"
        return ImeSystemSnapshot(
            kumiImeId = kumiId,
            enabledImeIds = enabledIds,
            currentImeId = currentDefaultImeId(context),
            canWriteSecureSettings = hasWriteSecureSettings(context),
            auxiliaryImeIds = auxiliaryIds,
            otherHardwareKeyboardAttached = DeviceState.hasOtherHardwareKeyboard(context),
        )
    }

    private fun putDefaultInputMethod(context: Context, imeId: String): Boolean =
        runCatching {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, imeId)
        }.getOrDefault(false)
}
