// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.PowerManager
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.mindone.snapcase.data.SettingsRepository

enum class ScreenOffHoldAction {
    None,
    EnableTransportHold,
    ReleaseHoldDelayed,
    ReleaseHoldNow,
}

enum class QuietHoldResult {
    Applied,
    SkippedManual,
    NoLiveSession,
    Failed,
}

class ScreenOffMediaPolicy(
    private var enabled: Boolean = false,
    private var screenInteractive: Boolean = true,
    private var keyguardLocked: Boolean = false,
) {
    var autoHoldApplied: Boolean = false
        private set

    private val shouldHold: Boolean
        get() = enabled && (!screenInteractive || keyguardLocked)

    fun onSettingChanged(
        nowEnabled: Boolean,
        isInteractive: Boolean,
        isKeyguardLocked: Boolean = false,
    ): ScreenOffHoldAction {
        enabled = nowEnabled
        screenInteractive = isInteractive
        keyguardLocked = isKeyguardLocked
        if (!shouldHold) {
            return if (autoHoldApplied) ScreenOffHoldAction.ReleaseHoldNow else ScreenOffHoldAction.None
        }
        return if (!autoHoldApplied) {
            ScreenOffHoldAction.EnableTransportHold
        } else {
            ScreenOffHoldAction.None
        }
    }

    fun onScreenOff(): ScreenOffHoldAction {
        screenInteractive = false
        return if (enabled) ScreenOffHoldAction.EnableTransportHold else ScreenOffHoldAction.None
    }

    fun onScreenOn(isKeyguardLocked: Boolean = false): ScreenOffHoldAction {
        screenInteractive = true
        keyguardLocked = isKeyguardLocked
        if (shouldHold) {
            return if (!autoHoldApplied) ScreenOffHoldAction.EnableTransportHold else ScreenOffHoldAction.None
        }
        return if (autoHoldApplied) ScreenOffHoldAction.ReleaseHoldDelayed else ScreenOffHoldAction.None
    }

    fun onUserPresent(): ScreenOffHoldAction {
        screenInteractive = true
        keyguardLocked = false
        return if (autoHoldApplied) ScreenOffHoldAction.ReleaseHoldNow else ScreenOffHoldAction.None
    }

    fun onCaseAttached(
        isInteractive: Boolean,
        isKeyguardLocked: Boolean = false,
    ): ScreenOffHoldAction {
        screenInteractive = isInteractive
        keyguardLocked = isKeyguardLocked
        if (shouldHold) {
            return ScreenOffHoldAction.EnableTransportHold
        }
        if (autoHoldApplied) {
            autoHoldApplied = false
        }
        return ScreenOffHoldAction.None
    }

    fun syncState(isInteractive: Boolean, isKeyguardLocked: Boolean) {
        screenInteractive = isInteractive
        keyguardLocked = isKeyguardLocked
    }

    fun shouldApply(target: HoldMode): Boolean = when (target) {
        HoldMode.TransportOnly -> shouldHold
        HoldMode.Off -> autoHoldApplied && !shouldHold
        HoldMode.FullLock -> false
    }

    fun onHoldApplied(mode: HoldMode): ScreenOffHoldAction {
        autoHoldApplied = mode == HoldMode.TransportOnly
        if (autoHoldApplied && !shouldHold) {
            return ScreenOffHoldAction.ReleaseHoldNow
        }
        if (!autoHoldApplied && shouldHold) {
            return ScreenOffHoldAction.EnableTransportHold
        }
        return ScreenOffHoldAction.None
    }

    fun onManualHoldMode(mode: HoldMode) {
        if (mode != HoldMode.TransportOnly) {
            autoHoldApplied = false
        }
    }
}

object ScreenOffMediaMonitor {
    private const val TAG = "KumiScreenOffMedia"
    private const val WAKE_RELEASE_DELAY_MS = 250L

    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        Log.w(TAG, "screen-off media sync failed: ${error.javaClass.simpleName}: ${error.message}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val started = AtomicBoolean(false)
    private val policyLock = Any()
    private val policy = ScreenOffMediaPolicy()

    @Volatile
    private var appContext: Context? = null

    private var pendingJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val app = appContext ?: context.applicationContext
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> dispatch(app, synchronized(policyLock) { policy.onScreenOff() })
                Intent.ACTION_SCREEN_ON -> dispatch(app, synchronized(policyLock) { policy.onScreenOn(isKeyguardLocked(app)) })
                Intent.ACTION_USER_PRESENT -> dispatch(app, synchronized(policyLock) { policy.onUserPresent() })
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    if (device != null && !KumiUsb.isKumi(device)) return
                    dispatch(app, synchronized(policyLock) {
                        policy.onCaseAttached(isScreenInteractive(app), isKeyguardLocked(app))
                    })
                }
            }
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (!started.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
        }
        runCatching {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        }.onFailure { error ->
            Log.w(TAG, "registerReceiver failed: ${error.message}")
        }
        scope.launch {
            SettingsRepository.from(app).settings
                .map { it.mediaScreenOffOnly }
                .distinctUntilChanged()
                .catch { emit(false) }
                .collect { enabled ->
                    val action = synchronized(policyLock) {
                        policy.onSettingChanged(enabled, isScreenInteractive(app), isKeyguardLocked(app))
                    }
                    dispatch(app, action)
                }
        }
    }

    fun onManualHoldMode(mode: HoldMode) {
        synchronized(policyLock) {
            policy.onManualHoldMode(mode)
        }
    }

    private fun isScreenInteractive(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isInteractive != false

    private fun isKeyguardLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.let {
            it.isKeyguardLocked || it.isDeviceLocked
        } == true

    private fun dispatch(context: Context, action: ScreenOffHoldAction) {
        when (action) {
            ScreenOffHoldAction.None -> Unit
            ScreenOffHoldAction.EnableTransportHold -> scheduleHold(context, HoldMode.TransportOnly, 0L)
            ScreenOffHoldAction.ReleaseHoldDelayed -> scheduleHold(context, HoldMode.Off, WAKE_RELEASE_DELAY_MS)
            ScreenOffHoldAction.ReleaseHoldNow -> scheduleHold(context, HoldMode.Off, 0L)
        }
    }

    private fun scheduleHold(context: Context, target: HoldMode, delayMs: Long) {
        synchronized(policyLock) {
            pendingJob?.cancel()
            pendingJob = scope.launch {
                if (delayMs > 0L) {
                    delay(delayMs)
                    synchronized(policyLock) {
                        policy.syncState(isScreenInteractive(context), isKeyguardLocked(context))
                    }
                }
                val (shouldRun, expectAutoHold) = synchronized(policyLock) {
                    policy.shouldApply(target) to policy.autoHoldApplied
                }
                if (!shouldRun) return@launch
                val applied = applyHoldMode(context, target, expectAutoHold)
                if (applied) {
                    val followUp = synchronized(policyLock) {
                        policy.onHoldApplied(target)
                    }
                    if (followUp != ScreenOffHoldAction.None) {
                        dispatch(context, followUp)
                    }
                }
            }
        }
    }

    private suspend fun applyHoldMode(
        context: Context,
        target: HoldMode,
        expectAutoHold: Boolean,
    ): Boolean {
        val liveSession = SnapLiveMirror.activeSession()
        if (liveSession != null) {
            when (liveSession.trySetHoldModeQuiet(target, expectAutoHold)) {
                QuietHoldResult.Applied -> return true
                QuietHoldResult.SkippedManual, QuietHoldResult.Failed -> return false
                QuietHoldResult.NoLiveSession -> Unit
            }
        }
        val directResult: Boolean? = KumiSession.USB_SESSION_MUTEX.withLock {
            val session = SnapLiveMirror.activeSession()
            if (session != null && session.isLiveConnected) {
                return@withLock null
            }
            val manager = context.getSystemService(UsbManager::class.java) ?: return@withLock false
            val device = manager.deviceList.values.firstOrNull { KumiUsb.isKumi(it) } ?: return@withLock false
            if (!manager.hasPermission(device) || !KumiNative.loaded) return@withLock false
            val link = runCatching { UsbKumiLink.open(manager, device) }.getOrNull() ?: return@withLock false
            try {
                val client = KumiClient(NativeBridge, link)
                authenticateSilent(context, client)
                val current = runCatching { client.holdStatus().mode }.getOrNull()
                if (target == HoldMode.TransportOnly) {
                    if (current == HoldMode.FullLock) return@withLock false
                    if (current == HoldMode.TransportOnly) return@withLock expectAutoHold
                } else if (target == HoldMode.Off) {
                    if (current == HoldMode.Off) return@withLock true
                    if (current != null && current != HoldMode.TransportOnly) return@withLock false
                }
                client.setHoldMode(target)
                true
            } catch (error: Exception) {
                Log.w(TAG, "setHoldMode($target) skipped: ${error.message}")
                false
            } finally {
                runCatching { link.close() }
                runCatching { NativeBridge.resetSession() }
            }
        }
        if (directResult != null) return directResult
        return SnapLiveMirror.activeSession()?.trySetHoldModeQuiet(target, expectAutoHold) == QuietHoldResult.Applied
    }

    private fun authenticateSilent(context: Context, client: KumiClient) {
        val status = runCatching { client.authStatus() }.getOrNull() ?: return
        if (status.sessionPaired || status.hosts.isEmpty()) return
        val keyStore = AndroidHostKeyStore(File(context.filesDir, "kumi/host_key.enc"), NativeBridge)
        val challenge = runCatching { client.authChallenge() }.getOrNull() ?: return
        val signature = keyStore.signChallenge(challenge.nonceBytes) ?: return
        runCatching { client.authVerify(signature) }
    }
}
