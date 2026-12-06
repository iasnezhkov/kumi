// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.remap

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.lang.reflect.Method
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.mindone.snapcase.data.SettingsRepository
import org.mindone.snapcase.ime.ImeAutoSwitchMonitor
import org.mindone.snapcase.ime.QuickLauncher
import org.mindone.snapcase.ime.QuickSearchActivity
import org.mindone.snapcase.ime.QuickSearchBridge
import org.mindone.snapcase.ime.QuickSearchOverlayController
import org.mindone.snapcase.ime.SnapStripImeService
import org.mindone.snapcase.ime.SpeedKeyBinding
import org.mindone.snapcase.system.DeviceState

class KeyInjector(private val inputManager: InputManager) {
    private val method: Method? = runCatching {
        InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }.getOrNull()

    val available: Boolean get() = method != null

    fun inject(output: KeyOutput, downTime: Long): InjectResult {
        val target = method ?: return InjectResult.TRANSIENT_FAILURE
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(
            downTime, now,
            if (output.down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            output.keyCode, output.repeatCount, output.metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD,
        )
        return try {
            if (target.invoke(inputManager, event, INJECT_MODE_ASYNC) as? Boolean == true) InjectResult.OK else InjectResult.TRANSIENT_FAILURE
        } catch (error: java.lang.reflect.InvocationTargetException) {
            Log.w(TAG, "Key injection failed", error.targetException)
            if (error.targetException is SecurityException) InjectResult.PERMISSION_DENIED else InjectResult.TRANSIENT_FAILURE
        } catch (error: SecurityException) {
            Log.w(TAG, "Key injection denied", error)
            InjectResult.PERMISSION_DENIED
        } catch (error: Exception) {
            Log.w(TAG, "Key injection failed", error)
            InjectResult.TRANSIENT_FAILURE
        }
    }

    enum class InjectResult { OK, TRANSIENT_FAILURE, PERMISSION_DENIED }

    companion object {
        private const val INJECT_MODE_ASYNC = 0
        private const val TAG = "SnapRemap"
    }
}

class RemapAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val engine = RemapEngine()
    private lateinit var injector: KeyInjector
    private lateinit var inputManager: InputManager
    private var keyguardManager: KeyguardManager? = null
    private var audioManager: AudioManager? = null
    private var overlayController: QuickSearchOverlayController? = null

    @Volatile
    private var onlySnap = true
    @Volatile
    private var speedKeysEnabled = true
    @Volatile
    private var speedKeys: List<SpeedKeyBinding> = emptyList()
    @Volatile
    private var homeTypeToSearch = true
    @Volatile
    private var backspaceAsBack = true
    @Volatile
    private var mediaDoubleTap = true
    @Volatile
    private var mediaScreenOffOnly = false
    @Volatile
    private var interactiveWindowTracking = false
    @Volatile
    private var backspaceExcluded: Set<String> = SettingsRepository.DEFAULT_BACKSPACE_EXCLUDED

    private var cachedDefaultHome: String? = null
    private var cachedInstalledHomes: Set<String> = emptySet()
    private var cachedNativeKeyHomes: Set<String> = emptySet()
    private var homeCacheUpdatedAt = 0L
    private var lastAppWindowPackage: String? = null
    private var lastFocusedViewEditable: Boolean = false
    private var lastFocusedViewPackage: String? = null
    private var lastTypingKeyMs: Long = 0L
    private var lastMediaTapKey: Int = KeyEvent.KEYCODE_UNKNOWN
    private var lastMediaTapMs: Long = 0L
    private var shiftUsedWithOtherKey: Boolean = false
    private var pendingBackJob: Job? = null

    private val downTimes = HashMap<Int, Long>()
    private val speedConsumedKeys = HashSet<Int>()
    private val quickSearchConsumedKeys = HashSet<Int>()
    private val backConsumedKeys = HashSet<Int>()
    private val mediaConsumedKeys = HashSet<Int>()
    private var injectionFailed = false
    private var inputListenerRegistered = false

    private val inputDeviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = syncWindowTracking()
        override fun onInputDeviceRemoved(deviceId: Int) = syncWindowTracking()
        override fun onInputDeviceChanged(deviceId: Int) = syncWindowTracking()
    }

    override fun onServiceConnected() {
        ImeAutoSwitchMonitor.start(applicationContext)
        org.mindone.snapcase.kumi.ScreenOffMediaMonitor.start(applicationContext)
        inputManager = getSystemService(InputManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        injector = KeyInjector(inputManager)
        overlayController = QuickSearchOverlayController(this, scope)
        injectionFailed = false
        setServiceActive(true)
        inputManager.registerInputDeviceListener(inputDeviceListener, Handler(Looper.getMainLooper()))
        inputListenerRegistered = true
        syncWindowTracking()
        refreshHomeLauncherCache(force = true)
        scope.launch(Dispatchers.IO) {
            if (QuickSearchBridge.cachedApps.isEmpty()) {
                QuickSearchBridge.cachedApps = QuickLauncher.listLaunchableApps(this@RemapAccessibilityService)
            }
        }
        scope.launch {
            SettingsRepository.from(this@RemapAccessibilityService).settings.collectLatest {
                engine.table = it.remapTable
                onlySnap = it.remapOnlySnap
                speedKeysEnabled = it.speedKeysEnabled
                speedKeys = it.speedKeys
                homeTypeToSearch = it.homeTypeToSearch
                backspaceAsBack = it.backspaceAsBack
                mediaDoubleTap = it.mediaDoubleTap
                mediaScreenOffOnly = it.mediaScreenOffOnly
                backspaceExcluded = it.backspaceBackExcluded
                QuickSearchBridge.seedRecent(it.quickSearchRecent)
                QuickSearchBridge.cachedAmoledWalkman = it.amoledWalkmanTheme
                QuickSearchBridge.cachedCaseAccent = it.caseAccent
                overlayController?.updateTheme(it.amoledWalkmanTheme, it.caseAccent)
                syncWindowTracking()
            }
        }
    }

    private fun needsWindowShortcuts(): Boolean =
        (mediaDoubleTap && !mediaScreenOffOnly) || homeTypeToSearch || backspaceAsBack || (speedKeysEnabled && speedKeys.isNotEmpty())

    private fun syncWindowTracking() {
        val active = shouldEnableInteractiveWindowTracking(
            hardwareKeyboardAttached = DeviceState.hasHardwareKeyboard(this),
            needsWindowShortcuts = needsWindowShortcuts(),
        )
        interactiveWindowTracking = active
        if (!active) {
            lastAppWindowPackage = null
            lastFocusedViewEditable = false
            lastFocusedViewPackage = null
            overlayController?.dismiss()
        }
        val info = serviceInfo ?: return
        val nextFlags = computeServiceFlags(info.flags, active)
        val nextEventTypes = computeServiceEventTypes(active)
        if (info.flags != nextFlags || info.eventTypes != nextEventTypes) {
            info.flags = nextFlags
            info.eventTypes = nextEventTypes
            runCatching { setServiceInfo(info) }
        }
    }

    private fun refreshHomeLauncherCache(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - homeCacheUpdatedAt < HOME_CACHE_TTL_MS) return
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        cachedDefaultHome = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val homeActivities = packageManager.queryIntentActivities(homeIntent, PackageManager.GET_META_DATA)
        cachedInstalledHomes = homeActivities.mapNotNull { it.activityInfo?.packageName }.toSet()
        cachedNativeKeyHomes = homeActivities.mapNotNull { info ->
            val ai = info.activityInfo ?: return@mapNotNull null
            if (ai.metaData?.getBoolean(META_NATIVE_HOME_KEYS, false) == true) ai.packageName else null
        }.toSet()
        homeCacheUpdatedAt = now
        _detectedHomeFlow.value = cachedDefaultHome?.takeIf { it != "android" } ?: cachedInstalledHomes.firstOrNull { it != "android" }
    }

    private fun resolveForegroundAppPackage(interactiveWindows: List<AccessibilityWindowInfo>?): String? {
        if (!interactiveWindows.isNullOrEmpty()) {
            val activeApp = interactiveWindows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { (if (it.isFocused) 4 else 0) + (if (it.isActive) 2 else 0) }
                .firstOrNull { w ->
                    val pkg = w.root?.packageName?.toString()
                    !pkg.isNullOrBlank() && pkg != "com.android.systemui"
                }
            val pkg = activeApp?.root?.packageName?.toString()
            if (!pkg.isNullOrBlank()) {
                lastAppWindowPackage = pkg
                return pkg
            }
        }
        val rootPkg = rootInActiveWindow?.packageName?.toString()
        if (!rootPkg.isNullOrBlank() && rootPkg != "com.android.systemui") {
            lastAppWindowPackage = rootPkg
            return rootPkg
        }
        return lastAppWindowPackage
    }

    private fun isKeyguardLocked(): Boolean = keyguardManager?.let { it.isKeyguardLocked || it.isDeviceLocked } == true

    private fun isEditableInputFocused(
        interactiveWindows: List<AccessibilityWindowInfo>?,
        fgPkg: String?,
    ): Boolean {
        if (SnapStripImeService.editableInputActive) return true
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && isNodeEditable(focused)) return true
        var sawFocusNode = focused != null
        if (interactiveWindows != null) {
            val appWindows = interactiveWindows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { (if (it.isFocused) 4 else 0) + (if (it.isActive) 2 else 0) }
            for (win in appWindows) {
                val winFocused = runCatching { win.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                if (winFocused != null) {
                    if (isNodeEditable(winFocused)) return true
                    sawFocusNode = true
                }
            }
            val minImeStripPx = (28f * resources.displayMetrics.density).toInt()
            for (win in interactiveWindows) {
                if (win.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    val bounds = android.graphics.Rect()
                    win.getBoundsInScreen(bounds)
                    if (bounds.height() >= minImeStripPx && bounds.width() > 0) return true
                }
            }
            for (win in appWindows) {
                val root = runCatching { win.root }.getOrNull() ?: continue
                if (hasFocusedEditableNode(root)) return true
            }
        } else {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            if (root != null && hasFocusedEditableNode(root)) return true
        }
        return !sawFocusNode && lastFocusedViewEditable && fgPkg != null && fgPkg == lastFocusedViewPackage
    }

    private fun hasFocusedEditableNode(root: AccessibilityNodeInfo, maxNodes: Int = 96): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst()
            visited += 1
            if (node.isFocused && isNodeEditable(node)) return true
            val count = node.childCount
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child)
            }
        }
        return false
    }

    private fun isOnHomeLauncher(fgPkg: String?): Boolean {
        refreshHomeLauncherCache()
        return QuickLauncher.isHomeLauncherPackage(fgPkg, cachedDefaultHome, cachedInstalledHomes)
    }

    private fun tryQuickSearchHandoff(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            return quickSearchConsumedKeys.remove(event.keyCode)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 && event.keyCode in quickSearchConsumedKeys) {
            return true
        }
        if (!QuickSearchBridge.isHandoffWindow()) return false
        val rootPkg = rootInActiveWindow?.packageName?.toString()
        if (rootPkg == packageName) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                QuickSearchBridge.requestLaunchTop()
                quickSearchConsumedKeys.add(event.keyCode)
                return true
            }
            KeyEvent.KEYCODE_DEL -> {
                QuickSearchBridge.backspace()
                quickSearchConsumedKeys.add(event.keyCode)
                return true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                QuickSearchBridge.requestDismiss()
                quickSearchConsumedKeys.add(event.keyCode)
                return true
            }
        }
        val ch = QuickLauncher.extractSearchChar(event.keyCode, event.unicodeChar, event.isShiftPressed) ?: return false
        QuickSearchBridge.appendChar(ch)
        quickSearchConsumedKeys.add(event.keyCode)
        return true
    }

    private fun tryHomeTypeToSearch(event: KeyEvent, onHomeClean: Boolean): Boolean {
        if (!homeTypeToSearch || !onHomeClean) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        val ch = QuickLauncher.extractSearchChar(event.keyCode, event.unicodeChar, event.isShiftPressed) ?: return false
        val controller = overlayController
        if (controller != null && controller.show(ch)) {
            quickSearchConsumedKeys.add(event.keyCode)
            return true
        }
        val launched = QuickSearchActivity.launch(this, ch)
        if (launched) quickSearchConsumedKeys.add(event.keyCode)
        return launched
    }

    private fun trySpeedKey(event: KeyEvent, onHomeClean: Boolean, editable: Boolean): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            return speedConsumedKeys.remove(event.keyCode)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 && event.keyCode in speedConsumedKeys) {
            return true
        }
        if (!speedKeysEnabled || speedKeys.isEmpty()) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        val binding = QuickLauncher.match(event.keyCode, speedKeys) ?: return false
        val metaTrigger = !editable && event.isMetaPressed && !event.isCtrlPressed && !event.isAltPressed
        val homeTrigger = !event.isMetaPressed && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed && onHomeClean
        if (!metaTrigger && !homeTrigger) return false
        val launched = QuickLauncher.launch(this, binding.packageName)
        if (launched) speedConsumedKeys.add(event.keyCode)
        return launched
    }

    private fun dispatchMediaKey(mediaKeyCode: Int): Boolean {
        val am = audioManager ?: return false
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, mediaKeyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, mediaKeyCode, 0))
        return true
    }

    private fun tryMediaDoubleTap(
        event: KeyEvent,
        editable: Boolean,
        fgPkg: String?,
        locked: Boolean,
    ): Boolean {
        if (!mediaDoubleTap || mediaScreenOffOnly) return false
        val device = if (::inputManager.isInitialized) inputManager.getInputDevice(event.deviceId) else null
        val hwMediaActive = if (DeviceState.isCaseKeyboard(device)) {
            org.mindone.snapcase.kumi.SnapLiveMirror.isHardwareMediaGesturesActive(this)
        } else {
            org.mindone.snapcase.kumi.SnapLiveMirror.hardwareMediaGesturesActive
        }
        if (hwMediaActive) return false
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_SHIFT_LEFT && shiftUsedWithOtherKey) {
                lastMediaTapKey = KeyEvent.KEYCODE_UNKNOWN
                lastMediaTapMs = 0L
                shiftUsedWithOtherKey = false
            }
            return mediaConsumedKeys.remove(code)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (code != KeyEvent.KEYCODE_SHIFT_LEFT && event.isShiftPressed) {
            shiftUsedWithOtherKey = true
        }
        val now = SystemClock.uptimeMillis()
        val hasMod = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed
        if (!locked && isTypingActivityKey(code, hasMod)) {
            lastTypingKeyMs = now
        }
        if (editable || (!locked && shouldSuppressMediaForRecentTyping(now, lastTypingKeyMs))) {
            if (!locked && (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_SPACE)) {
                lastTypingKeyMs = now
            }
            lastMediaTapKey = KeyEvent.KEYCODE_UNKNOWN
            lastMediaTapMs = 0L
            return false
        }
        if (event.repeatCount > 0) {
            return code in mediaConsumedKeys
        }
        if (shouldPassMediaKeyToApp(code, locked, fgPkg, packageName)) {
            return false
        }
        val mediaKey = when (code) {
            KeyEvent.KEYCODE_SHIFT_LEFT -> if (!event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) KeyEvent.KEYCODE_MEDIA_PREVIOUS else 0
            KeyEvent.KEYCODE_DEL -> if (!event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && !event.isShiftPressed) KeyEvent.KEYCODE_MEDIA_NEXT else 0
            KeyEvent.KEYCODE_SPACE -> if (!event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed && !event.isShiftPressed) KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE else 0
            else -> 0
        }
        if (mediaKey == 0) {
            lastMediaTapKey = KeyEvent.KEYCODE_UNKNOWN
            lastMediaTapMs = 0L
            return false
        }
        if (device != null && device.isVirtual) return false
        if (code == KeyEvent.KEYCODE_SHIFT_LEFT) shiftUsedWithOtherKey = false
        if (lastMediaTapKey == code && now - lastMediaTapMs in 0..MEDIA_DOUBLE_TAP_MS) {
            pendingBackJob?.cancel()
            pendingBackJob = null
            lastMediaTapKey = KeyEvent.KEYCODE_UNKNOWN
            lastMediaTapMs = 0L
            dispatchMediaKey(mediaKey)
            mediaConsumedKeys.add(code)
            return true
        }
        lastMediaTapKey = code
        lastMediaTapMs = now
        if (code == KeyEvent.KEYCODE_SPACE) {
            mediaConsumedKeys.add(code)
            return true
        }
        return false
    }

    private fun tryBackspaceAsBack(event: KeyEvent, fgPkg: String?, onHome: Boolean, editable: Boolean): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_DEL) return false
        if (event.action == KeyEvent.ACTION_UP) {
            return backConsumedKeys.remove(event.keyCode)
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0 && event.keyCode in backConsumedKeys) {
            return true
        }
        if (!shouldInterceptBackspaceAsBack(
                backspaceAsBack = backspaceAsBack,
                onHome = onHome,
                editable = editable,
                fgPkg = fgPkg,
                selfPkg = packageName,
                keyTesterActive = keyTesterActive,
                excluded = backspaceExcluded,
            )
        ) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || event.isShiftPressed) return false
        val device = if (::inputManager.isInitialized) inputManager.getInputDevice(event.deviceId) else null
        if (device != null && device.isVirtual) return false
        val hwMediaActive = if (DeviceState.isCaseKeyboard(device)) {
            org.mindone.snapcase.kumi.SnapLiveMirror.isHardwareMediaGesturesActive(this)
        } else {
            org.mindone.snapcase.kumi.SnapLiveMirror.hardwareMediaGesturesActive
        }
        if (shouldDelayBackspaceForMedia(mediaDoubleTap && !mediaScreenOffOnly, hwMediaActive)) {
            pendingBackJob?.cancel()
            backConsumedKeys.add(event.keyCode)
            pendingBackJob = scope.launch {
                delay(MEDIA_BACK_DELAY_MS)
                if (lastMediaTapKey == KeyEvent.KEYCODE_DEL) {
                    lastMediaTapKey = KeyEvent.KEYCODE_UNKNOWN
                    lastMediaTapMs = 0L
                }
                performGlobalAction(GLOBAL_ACTION_BACK)
                pendingBackJob = null
            }
            return true
        }
        val performed = performGlobalAction(GLOBAL_ACTION_BACK)
        if (performed) backConsumedKeys.add(event.keyCode)
        return performed
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD) {
            val locked = isKeyguardLocked()
            val controller = overlayController
            if (locked) {
                if (controller?.isShowing == true) controller.dismiss()
            } else {
                if (controller != null && (controller.isShowing || event.action == KeyEvent.ACTION_UP)) {
                    if (controller.handleKeyEvent(event)) return true
                }
                if (tryQuickSearchHandoff(event)) return true
            }
            if (event.action == KeyEvent.ACTION_UP) {
                val handledMedia = tryMediaDoubleTap(event, editable = false, fgPkg = null, locked = locked)
                val handledBack = backConsumedKeys.remove(event.keyCode)
                val handledSpeed = speedConsumedKeys.remove(event.keyCode)
                val handledQuick = quickSearchConsumedKeys.remove(event.keyCode)
                if (handledMedia || handledBack || handledSpeed || handledQuick) return true
            } else if (!locked) {
                val needWindowCheck = needsWindowShortcuts()
                val interactiveWindows = if (interactiveWindowTracking && (needWindowCheck || !SnapStripImeService.editableInputActive)) {
                    runCatching { windows }.getOrNull()
                } else {
                    null
                }
                val fgPkg = if (needWindowCheck) resolveForegroundAppPackage(interactiveWindows) else null
                val editable = isEditableInputFocused(interactiveWindows, fgPkg)
                if (tryMediaDoubleTap(event, editable, fgPkg, locked = false)) return true
                val needHomeOrBack = homeTypeToSearch || backspaceAsBack || (speedKeysEnabled && speedKeys.isNotEmpty())
                if (needHomeOrBack) {
                    val onHome = isOnHomeLauncher(fgPkg)
                    val homeHandlesOwnKeys = fgPkg != null && fgPkg in cachedNativeKeyHomes
                    val onHomeClean = onHome && !editable && !homeHandlesOwnKeys
                    if (tryBackspaceAsBack(event, fgPkg, onHome, editable)) return true
                    if (trySpeedKey(event, onHomeClean, editable)) return true
                    if (tryHomeTypeToSearch(event, onHomeClean)) return true
                }
            }
        }
        if (!::injector.isInitialized || injectionFailed ||
            event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD || !injector.available ||
            checkSelfPermission(INJECT_EVENTS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val device = inputManager.getInputDevice(event.deviceId)
        val fromTarget = if (onlySnap) DeviceState.isCaseKeyboard(device) else device != null && !device.isVirtual
        val decision = engine.process(
            KeyInput(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.metaState, event.repeatCount, fromTarget),
        )
        return when (decision) {
            RemapDecision.PassThrough -> false
            is RemapDecision.Replace -> {
                decision.events.forEach { output ->
                    val downTime = if (output.down && output.repeatCount == 0) {
                        SystemClock.uptimeMillis().also { downTimes[output.keyCode] = it }
                    } else {
                        downTimes[output.keyCode] ?: event.downTime
                    }
                    when (injector.inject(output, downTime)) {
                        KeyInjector.InjectResult.OK -> Unit
                        KeyInjector.InjectResult.PERMISSION_DENIED -> {
                            releaseKeys()
                            injectionFailed = true
                            return false
                        }
                        KeyInjector.InjectResult.TRANSIENT_FAILURE -> {
                            releaseKeys()
                            return false
                        }
                    }
                    if (!output.down) downTimes.remove(output.keyCode)
                }
                true
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            val src = runCatching { event.source }.getOrNull()
            if (src != null) {
                val srcPkg = src.packageName?.toString() ?: pkg
                if (!srcPkg.isNullOrBlank() && srcPkg != "com.android.systemui") {
                    lastFocusedViewPackage = srcPkg
                    lastFocusedViewEditable = isNodeEditable(src)
                }
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            val src = runCatching { event.source }.getOrNull()
            if (src != null && isNodeEditable(src)) {
                val srcPkg = src.packageName?.toString() ?: pkg
                if (!srcPkg.isNullOrBlank() && srcPkg != "com.android.systemui") {
                    lastFocusedViewPackage = srcPkg
                    lastFocusedViewEditable = true
                }
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (!pkg.isNullOrBlank() && pkg != "com.android.systemui" && pkg != lastFocusedViewPackage) {
                lastFocusedViewEditable = false
                lastFocusedViewPackage = pkg
            }
        }
        if (!pkg.isNullOrBlank() && pkg != "com.android.systemui") {
            if (pkg != packageName) {
                lastAppWindowPackage = pkg
                if (overlayController?.isShowing == true && !isOnHomeLauncher(pkg)) {
                    overlayController?.dismiss()
                }
            } else if (overlayController?.isShowing != true) {
                lastAppWindowPackage = pkg
            }
        }
    }

    private fun releaseKeys() {
        if (::injector.isInitialized) {
            downTimes.toMap().forEach { (keyCode, downTime) ->
                injector.inject(KeyOutput(keyCode, false, 0, 0), downTime)
            }
        }
        downTimes.clear()
        engine.reset()
    }

    override fun onInterrupt() {
        overlayController?.dismiss()
        releaseKeys()
    }

    override fun onDestroy() {
        if (inputListenerRegistered && ::inputManager.isInitialized) {
            runCatching { inputManager.unregisterInputDeviceListener(inputDeviceListener) }
            inputListenerRegistered = false
        }
        pendingBackJob?.cancel()
        pendingBackJob = null
        overlayController?.dismiss()
        overlayController = null
        releaseKeys()
        setServiceActive(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"
        const val META_NATIVE_HOME_KEYS = "org.mindone.launcher.NATIVE_HOME_KEYS"
        private const val HOME_CACHE_TTL_MS = 30_000L
        private const val MEDIA_DOUBLE_TAP_MS = 350L
        private const val MEDIA_BACK_DELAY_MS = 260L
        private const val MEDIA_TYPING_GUARD_MS = 1800L

        private val _activeFlow = MutableStateFlow(false)
        val activeFlow: StateFlow<Boolean> = _activeFlow.asStateFlow()

        private val _detectedHomeFlow = MutableStateFlow<String?>(null)
        val detectedHomeFlow: StateFlow<String?> = _detectedHomeFlow.asStateFlow()

        @Volatile
        var active = false
            private set

        @Volatile
        var keyTesterActive = false

        private fun setServiceActive(value: Boolean) {
            active = value
            _activeFlow.value = value
        }

        fun shouldPassMediaKeyToApp(keyCode: Int, locked: Boolean, fgPkg: String?, selfPkg: String): Boolean =
            !locked && fgPkg == selfPkg && (keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DEL)

        fun shouldInterceptBackspaceAsBack(
            backspaceAsBack: Boolean,
            onHome: Boolean,
            editable: Boolean,
            fgPkg: String?,
            selfPkg: String,
            keyTesterActive: Boolean,
            excluded: Set<String>,
        ): Boolean {
            if (!backspaceAsBack || onHome || editable || keyTesterActive) return false
            if (fgPkg == null || fgPkg == selfPkg || fgPkg in excluded) return false
            return true
        }

        fun shouldDelayBackspaceForMedia(mediaDoubleTap: Boolean, hardwareMediaGesturesActive: Boolean): Boolean =
            mediaDoubleTap && !hardwareMediaGesturesActive

        fun shouldEnableInteractiveWindowTracking(
            hardwareKeyboardAttached: Boolean,
            needsWindowShortcuts: Boolean,
        ): Boolean = hardwareKeyboardAttached && needsWindowShortcuts

        fun computeServiceFlags(currentFlags: Int, enableInteractiveWindows: Boolean): Int {
            val base = currentFlags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            return if (enableInteractiveWindows) {
                base or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            } else {
                base and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS.inv()
            }
        }

        fun computeServiceEventTypes(enableInteractiveWindows: Boolean): Int =
            if (enableInteractiveWindows) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_FOCUSED or
                    AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
            } else {
                0
            }

        fun shouldSuppressMediaForRecentTyping(
            nowMs: Long,
            lastTypingMs: Long,
            guardMs: Long = MEDIA_TYPING_GUARD_MS,
        ): Boolean = lastTypingMs > 0L && nowMs - lastTypingMs in 0..guardMs

        fun isTypingActivityKey(keyCode: Int, hasCtrlOrAltOrMeta: Boolean): Boolean {
            if (hasCtrlOrAltOrMeta) return false
            if (KeyEvent.isModifierKey(keyCode)) return false
            return when (keyCode) {
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z,
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9,
                KeyEvent.KEYCODE_COMMA,
                KeyEvent.KEYCODE_PERIOD,
                KeyEvent.KEYCODE_MINUS,
                KeyEvent.KEYCODE_EQUALS,
                KeyEvent.KEYCODE_LEFT_BRACKET,
                KeyEvent.KEYCODE_RIGHT_BRACKET,
                KeyEvent.KEYCODE_BACKSLASH,
                KeyEvent.KEYCODE_SEMICOLON,
                KeyEvent.KEYCODE_APOSTROPHE,
                KeyEvent.KEYCODE_SLASH,
                KeyEvent.KEYCODE_GRAVE,
                KeyEvent.KEYCODE_AT,
                KeyEvent.KEYCODE_POUND,
                KeyEvent.KEYCODE_STAR,
                KeyEvent.KEYCODE_PLUS,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> true
                else -> false
            }
        }

        fun isNodeEditable(node: AccessibilityNodeInfo): Boolean {
            if (node.isPassword) return true
            if (node.isEditable) return true
            if (node.inputType != InputType.TYPE_NULL) return true
            if (node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }) return true
            val cls = node.className?.toString().orEmpty()
            return cls.contains("EditText", ignoreCase = true) ||
                cls.contains("AutoComplete", ignoreCase = true) ||
                cls.contains("TextField", ignoreCase = true) ||
                cls.contains("Terminal", ignoreCase = true)
        }
    }
}
