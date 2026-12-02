// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.provider.Settings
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

object ImeAutoSwitchMonitor {
    private const val DETACH_DEBOUNCE_MS = 1_200L

    private data class PendingRestore(
        val targetImeId: String?,
        val preferPrevious: Boolean,
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val started = AtomicBoolean(false)
    private val mutex = Mutex()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var imeService: SnapStripImeService? = null

    @Volatile
    private var pendingRestore: PendingRestore? = null

    private var detachJob: Job? = null

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (!started.compareAndSet(false, true)) return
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
                        pendingRestore = null
                        scope.launch { evaluate(app, attached = true, forceSync = false) }
                    } else if (initial) {
                        if (!DeviceState.usbPresence(app).service) {
                            scope.launch { evaluate(app, attached = false, forceSync = false) }
                        }
                    } else {
                        detachJob = scope.launch {
                            delay(DETACH_DEBOUNCE_MS)
                            if (!isCaseKeyboardAttached(app) && !DeviceState.usbPresence(app).service) {
                                SnapLiveMirror.onCaseDetached()
                                evaluate(app, attached = false, forceSync = false)
                            }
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

    fun onImeStartInput(service: SnapStripImeService) {
        val pending = pendingRestore ?: return
        val app = appContext ?: service.applicationContext
        if (isCaseKeyboardAttached(app)) {
            pendingRestore = null
            return
        }
        if (service.restorePreviousInputMethod(pending.targetImeId, pending.preferPrevious)) {
            pendingRestore = null
            scope.launch {
                mutex.withLock {
                    if (!isCaseKeyboardAttached(app)) {
                        runCatching {
                            SettingsRepository.from(app).setImeAutoSwitchTracking(
                                savedPreviousId = null,
                                lastAppliedAttached = false,
                            )
                        }
                    }
                }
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
                pendingRestore = null
            } else if (DeviceState.usbPresence(app).service) {
                return@launch
            }
            evaluate(app, attached = attached, forceSync = forceSync)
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
                    pendingRestore = null
                } else if (DeviceState.usbPresence(app).service) {
                    return@launch
                }
                evaluate(app, attached = attached, forceSync = true)
            } else {
                detachJob?.cancel()
                detachJob = null
                pendingRestore = null
            }
        }
    }

    fun scheduleDetachCheck(context: Context) {
        val app = context.applicationContext
        start(app)
        detachJob?.cancel()
        detachJob = scope.launch {
            delay(DETACH_DEBOUNCE_MS)
            if (!isCaseKeyboardAttached(app) && !DeviceState.usbPresence(app).service) {
                evaluate(app, attached = false, forceSync = false)
            }
        }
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

    private suspend fun evaluate(context: Context, attached: Boolean, forceSync: Boolean) = mutex.withLock {
        val repo = SettingsRepository.from(context)
        val settings = runCatching { repo.settings.first() }.getOrNull() ?: return@withLock
        val state = ImeAutoSwitchState(
            enabled = settings.imeAutoSwitchOnCase,
            savedPreviousImeId = settings.imeSavedPreviousId,
            lastAppliedAttached = settings.imeLastAppliedAttached,
        )
        val snapshot = readSystemSnapshot(context)
        when (val decision = ImeAutoSwitchController.decide(attached, state, snapshot, forceSync)) {
            ImeSwitchDecision.NoOp -> Unit

            is ImeSwitchDecision.UpdateTracking -> {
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
                runCatching {
                    repo.setImeAutoSwitchTracking(
                        savedPreviousId = decision.savedPreviousImeId,
                        lastAppliedAttached = if (switched) true else state.lastAppliedAttached,
                    )
                }
            }

            is ImeSwitchDecision.RestorePrevious -> {
                val switched = executeRestore(context, decision)
                if (switched) {
                    pendingRestore = null
                    runCatching {
                        repo.setImeAutoSwitchTracking(
                            savedPreviousId = null,
                            lastAppliedAttached = false,
                        )
                    }
                } else {
                    pendingRestore = PendingRestore(decision.targetImeId, decision.preferPrevious)
                }
            }
        }
    }

    private fun executeRestore(context: Context, decision: ImeSwitchDecision.RestorePrevious): Boolean {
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
        val kumiId = enabledList.firstOrNull { it.packageName == context.packageName }?.id
            ?: "${context.packageName}/${SnapStripImeService::class.java.name}"
        return ImeSystemSnapshot(
            kumiImeId = kumiId,
            enabledImeIds = enabledIds,
            currentImeId = currentDefaultImeId(context),
            canWriteSecureSettings = hasWriteSecureSettings(context),
        )
    }

    private fun putDefaultInputMethod(context: Context, imeId: String): Boolean =
        runCatching {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, imeId)
        }.getOrDefault(false)
}
