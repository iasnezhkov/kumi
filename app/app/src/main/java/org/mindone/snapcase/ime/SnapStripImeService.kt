// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethod
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.mindone.snapcase.data.AppSettings
import org.mindone.snapcase.data.SettingsRepository
import org.mindone.snapcase.ime.dict.DictionaryPackManager
import org.mindone.snapcase.ime.dict.PersonalDictionary
import org.mindone.snapcase.ime.dict.SuggestionEngine
import org.mindone.snapcase.ime.ui.SnapStripRoot
import org.mindone.snapcase.kumi.KumiLiveSnapshot
import org.mindone.snapcase.kumi.SnapLiveMirror
import org.mindone.snapcase.system.DeviceState
import org.mindone.snapcase.ui.theme.CaseAccent
import org.mindone.snapcase.ui.theme.SnapTheme

class SnapStripImeService : InputMethodService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lifecycleOwner = ImeLifecycleOwner()

    private lateinit var dictManager: DictionaryPackManager
    private lateinit var personalDict: PersonalDictionary
    private lateinit var emojiCatalog: EmojiCatalog
    private lateinit var clipboardStore: ClipboardStore
    private lateinit var processor: ImeKeyProcessor
    private var detachClipboard: (() -> Unit)? = null

    private val uiState = MutableStateFlow(ImeUiState())
    private val showQuickExtras = MutableStateFlow(true)
    private val amoledWalkman = MutableStateFlow(true)
    private val caseAccent = MutableStateFlow(CaseAccent.YELLOW)
    @Volatile private var stripEnabled = true
    @Volatile private var alwaysShowStrip = true
    @Volatile private var showOnTypingOnly = true
    @Volatile private var shiftSpaceSwitch = true
    @Volatile private var hapticMode = HapticMode.EVENTS
    @Volatile private var hapticDurationMs = 20
    private var editableInput = false
    private var typingActive = false
    private var userDismissed = false
    private var windowVisible = false
    private var wantStripVisible = false
    private var selfHideUntilMs = 0L
    private var lastInputStartedAtMs = 0L
    private var windowShownAtMs = 0L
    private var lastShowRequestAtMs = 0L
    private var reshowAttempts = 0
    private var physicalShiftHeld = false
    private var physicalCapsLock = false
    private var actualPasswordField = false
    private var numericField = false
    private var literalPunctuationField = false
    private var shiftUsedInChord = false
    private var shiftPressedWithAlt = false
    private var lastDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
    private var longPressConsumedKeyCode = KeyEvent.KEYCODE_UNKNOWN
    private val consumedDownKeys = HashSet<Int>()
    private var kumiSnapshot = KumiLiveSnapshot()
    private var inputRoot: FrameLayout? = null
    private var lastBarHeight = -1

    @Volatile
    private var inputTokenReady = false
    private var lastConfigKeyboard = Configuration.KEYBOARD_UNDEFINED
    private var manualSwitchJob: Job? = null
    private var vibrator: Vibrator? = null
    private var powerManager: PowerManager? = null
    private var keyguardManager: KeyguardManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var screenReceiverRegistered = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF || intent.action == Intent.ACTION_USER_PRESENT) {
                userDismissed = false
                wantStripVisible = false
                reshowAttempts = 0
            }
        }
    }

    private val inputTarget = object : InputTarget {
        override fun setComposing(text: String) {
            currentInputConnection?.setComposingText(text, 1)
        }

        override fun commit(text: String) {
            currentInputConnection?.commitText(text, 1)
        }

        override fun finishComposing() {
            currentInputConnection?.finishComposingText()
        }

        override fun deleteSurrounding(before: Int, after: Int) {
            currentInputConnection?.deleteSurroundingText(before, after)
        }

        override fun textBeforeCursor(length: Int): String =
            currentInputConnection?.getTextBeforeCursor(length, 0)?.toString().orEmpty()
    }

    override fun onCreate() {
        super.onCreate()
        lastConfigKeyboard = resources.configuration.keyboard
        ImeAutoSwitchMonitor.attachImeService(this)
        lifecycleOwner.onCreate()
        powerManager = getSystemService(PowerManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        vibrator = getSystemService(VibratorManager::class.java)?.defaultVibrator
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
            screenReceiverRegistered = true
        }
        dictManager = DictionaryPackManager.shared(applicationContext)
        personalDict = PersonalDictionary(File(applicationContext.filesDir, "ime"))
        emojiCatalog = EmojiCatalog(applicationContext)
        clipboardStore = ClipboardStore(ClipboardStore.defaultFile(applicationContext))
        detachClipboard = clipboardStore.attachSystemClipboard(applicationContext)
        processor = ImeKeyProcessor(
            engine = SuggestionEngine(personalDict),
            dictProvider = { lang -> dictManager.get(lang.code) },
            personal = personalDict,
            jaDictProvider = { dictManager.getJapanese() },
            pinyinDictProvider = { lang -> dictManager.getPinyin(lang.code) },
        )

        serviceScope.launch(Dispatchers.IO) {
            dictManager.get("en")
            dictManager.get("ru")
            dictManager.getJapanese()
        }

        serviceScope.launch {
            SettingsRepository.from(applicationContext).settings.collectLatest { applySettings(it) }
        }
        serviceScope.launch {
            SnapLiveMirror.snapshot.collectLatest { snap ->
                kumiSnapshot = snap
                publishState()
            }
        }
        serviceScope.launch {
            clipboardStore.items.collectLatest { publishState() }
        }
    }

    override fun onBindInput() {
        super.onBindInput()
        inputTokenReady = true
        ImeAutoSwitchMonitor.onImeTokenReady(this)
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return shouldShowInputView(
            stripEnabled = stripEnabled,
            editableInput = editableInput,
            actualPasswordField = actualPasswordField,
            hasHardwareKeyboard = hasHardwareKeyboard(),
            alwaysShowStrip = alwaysShowStrip,
            userDismissed = userDismissed,
            showOnTypingOnly = showOnTypingOnly,
            typingActive = typingActive,
            suppressForRestore = ImeAutoSwitchMonitor.shouldSuppressInputView(applicationContext),
        )
    }

    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        if (!editableInput) return false
        val suppressForRestore = ImeAutoSwitchMonitor.shouldSuppressInputView(applicationContext)
        if (suppressForRestore) return false
        val hw = hasHardwareKeyboard()
        @Suppress("DEPRECATION")
        val explicit = (flags and InputMethod.SHOW_EXPLICIT) != 0
        if (explicit && (!hw || (stripEnabled && !actualPasswordField && (!showOnTypingOnly || userDismissed)))) {
            userDismissed = false
            typingActive = true
            wantStripVisible = true
            return true
        }
        return shouldShowOnRequest(
            flags = flags,
            stripEnabled = stripEnabled,
            editableInput = editableInput,
            actualPasswordField = actualPasswordField,
            hasHardwareKeyboard = hw,
            alwaysShowStrip = alwaysShowStrip,
            userDismissed = userDismissed,
            showOnTypingOnly = showOnTypingOnly,
            typingActive = typingActive,
            suppressForRestore = false,
        )
    }

    private fun styleImeWindow() {
        val w = window?.window ?: return
        WindowCompat.setDecorFitsSystemWindows(w, false)
        w.setBackgroundDrawableResource(android.R.color.transparent)
        w.decorView.setBackgroundColor(Color.TRANSPARENT)
        w.findViewById<View>(android.R.id.inputArea)?.setBackgroundColor(Color.TRANSPARENT)
        @Suppress("DEPRECATION")
        w.navigationBarColor = Color.TRANSPARENT
        w.isNavigationBarContrastEnforced = false
        val isDark = amoledWalkman.value || (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(w, w.decorView).isAppearanceLightNavigationBars = !isDark
    }

    private fun triggerHaptic(isKeyPress: Boolean) {
        val mode = hapticMode
        if (mode == HapticMode.OFF) return
        if (isKeyPress && mode != HapticMode.ALL_KEYS) return
        if (powerManager?.isPowerSaveMode == true) return
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        val clamped = hapticDurationMs.coerceIn(8, 100)
        val ms = (if (vib.hasAmplitudeControl()) clamped else clamped.coerceAtLeast(14)).toLong()
        val effect = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
        val attrs = VibrationAttributes.Builder()
            .setUsage(VibrationAttributes.USAGE_TOUCH)
            .build()
        vib.vibrate(effect, attrs)
    }

    private fun hasVisibleImeWindow(): Boolean =
        windowVisible || isInputViewShown || window?.window?.decorView?.visibility == View.VISIBLE

    private fun isImeWindowVisible(): Boolean {
        val decorVisible = window?.window?.decorView?.visibility == View.VISIBLE
        val rootVisible = inputRoot?.let { it.isShown && it.visibility == View.VISIBLE } ?: true
        return (windowVisible || isInputViewShown) && decorVisible && rootVisible
    }

    private fun requestSelfHide() {
        wantStripVisible = false
        selfHideUntilMs = SystemClock.uptimeMillis() + SELF_HIDE_GRACE_MS
        requestHideSelf(0)
    }

    private fun revealStripForTyping(force: Boolean = false) {
        if (!stripEnabled || !editableInput || (!force && actualPasswordField)) return
        if (force) userDismissed = false
        if (userDismissed) return
        wantStripVisible = true
        reshowAttempts = 0
        val visible = isImeWindowVisible()
        val needsShow = !typingActive || !visible
        typingActive = true
        if (needsShow) {
            val now = SystemClock.uptimeMillis()
            updateInputViewShown()
            if (force || !visible || now - lastShowRequestAtMs >= SHOW_REQUEST_DEDUP_MS) {
                lastShowRequestAtMs = now
                requestShowSelf(0)
            }
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val decorHeight = window?.window?.decorView?.height ?: 0
        val root = inputRoot
        val visible = root != null && isInputViewShown && root.visibility == View.VISIBLE && root.height > 0
        val top = computeImeContentTopInsets(
            decorHeight = decorHeight,
            rootHeight = root?.height ?: 0,
            displayHeight = resources.displayMetrics.heightPixels,
            shown = visible,
        )
        if (visible || decorHeight > 0) {
            outInsets.contentTopInsets = top
            outInsets.visibleTopInsets = top
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val previousKeyboard = lastConfigKeyboard
        lastConfigKeyboard = newConfig.keyboard
        if (previousKeyboard != Configuration.KEYBOARD_NOKEYS &&
            previousKeyboard != Configuration.KEYBOARD_UNDEFINED &&
            newConfig.keyboard == Configuration.KEYBOARD_NOKEYS
        ) {
            ImeAutoSwitchMonitor.onHardwareKeyboardRemoved(applicationContext)
        }
        styleImeWindow()
        updateInputViewShown()
        publishState()
    }

    override fun onCreateInputView(): View {
        lifecycleOwner.onStart()
        styleImeWindow()
        val decor = window?.window?.decorView
        decor?.setViewTreeLifecycleOwner(lifecycleOwner)
        decor?.setViewTreeViewModelStoreOwner(lifecycleOwner)
        decor?.setViewTreeSavedStateRegistryOwner(lifecycleOwner)

        val compose = ComposeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            )
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeViewModelStoreOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val state by uiState.collectAsState()
                val extras by showQuickExtras.collectAsState()
                val walkman by amoledWalkman.collectAsState()
                val accent by caseAccent.collectAsState()
                SnapTheme(amoledWalkman = walkman, caseAccent = accent) {
                    SnapStripRoot(
                        state = state,
                        emojiCatalog = emojiCatalog,
                        showQuickExtras = extras,
                        onPickSuggestion = { word ->
                            triggerHaptic(isKeyPress = false)
                            processor.pickSuggestion(word, inputTarget)
                            publishState()
                        },
                        onForgetSuggestion = { word ->
                            processor.forgetSuggestion(word)
                            publishState()
                        },
                        onPickVariation = { variant ->
                            triggerHaptic(isKeyPress = false)
                            processor.pickVariation(variant, inputTarget)
                            publishState()
                        },
                        onInsertDirect = { text ->
                            triggerHaptic(isKeyPress = false)
                            processor.insertDirectText(text, inputTarget)
                            publishState()
                        },
                        onPickEmoji = { glyph ->
                            triggerHaptic(isKeyPress = false)
                            if (!isSensitiveField(currentInputEditorInfo)) emojiCatalog.recordRecent(glyph)
                            processor.commitEmoji(glyph, inputTarget)
                            publishState()
                        },
                        onToggleDrawer = { drawer ->
                            triggerHaptic(isKeyPress = false)
                            processor.setDrawer(drawer)
                            publishState()
                        },
                        onCycleLang = {
                            triggerHaptic(isKeyPress = false)
                            processor.cycleLanguage(inputTarget)
                            publishState()
                        },
                        onLongPressLang = {
                            getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                        },
                        onSwitchVirtualKeyboard = {
                            if (manualSwitchJob?.isActive != true) {
                                manualSwitchJob = serviceScope.launch {
                                    val target = ImeAutoSwitchMonitor.preferredVirtualKeyboardId(applicationContext)
                                    val switched = restorePreviousInputMethod(targetImeId = target, preferPrevious = true)
                                    if (!switched) {
                                        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                                    }
                                }
                            }
                        },
                        onPinClip = { clipboardStore.togglePin(it) },
                        onDeleteClip = { clipboardStore.remove(it) },
                        onClearClips = { clipboardStore.clearUnpinned() },
                    )
                }
            }
        }

        val container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(compose)
            addOnLayoutChangeListener { view, _, top, _, bottom, _, _, _, _ ->
                val h = bottom - top
                if (h != lastBarHeight && h > 0) {
                    lastBarHeight = h
                    view.post { window?.window?.decorView?.requestLayout() }
                }
            }
        }
        inputRoot = container
        lastBarHeight = -1
        return container
    }

    override fun onWindowShown() {
        super.onWindowShown()
        windowVisible = true
        windowShownAtMs = SystemClock.uptimeMillis()
        selfHideUntilMs = 0L
        reshowAttempts = 0
        styleImeWindow()
        lifecycleOwner.onStart()
        inputRoot?.requestLayout()
        window?.window?.decorView?.requestLayout()
    }

    override fun onWindowHidden() {
        val wasWindowVisible = windowVisible
        val shouldReshow = wantStripVisible && editableInput && stripEnabled && !actualPasswordField && !userDismissed
        val now = SystemClock.uptimeMillis()
        windowVisible = false
        lifecycleOwner.onStop()
        val keyguardLocked = keyguardManager?.let { it.isKeyguardLocked || it.isDeviceLocked } == true
        val screenInteractive = powerManager?.isInteractive != false
        if (shouldMarkUserDismissed(
                editableInput = editableInput,
                wasWindowVisible = wasWindowVisible,
                typingActive = typingActive,
                showOnTypingOnly = showOnTypingOnly,
                screenInteractive = screenInteractive,
                keyguardLocked = keyguardLocked,
                nowMs = now,
                selfHideUntilMs = selfHideUntilMs,
                lastInputStartedAtMs = lastInputStartedAtMs,
                windowShownAtMs = windowShownAtMs,
            )
        ) {
            userDismissed = true
            wantStripVisible = false
        }
        selfHideUntilMs = 0L
        typingActive = false
        physicalShiftHeld = false
        processor.closeDrawer()
        publishState()
        super.onWindowHidden()
        if (!userDismissed && shouldReshow && reshowAttempts < 1) {
            reshowAttempts += 1
            mainHandler.post {
                if (wantStripVisible && editableInput && !userDismissed && !isImeWindowVisible()) {
                    revealStripForTyping()
                }
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        inputTokenReady = true
        editableInput = isEditableInput(attribute)
        ImeAutoSwitchMonitor.onImeStartInput(this, editableInput, restarting)
        editableInputActive = editableInput
        actualPasswordField = isActualPassword(attribute)
        numericField = isNumericField(attribute)
        literalPunctuationField = isLiteralPunctuationField(attribute)
        val isPassword = isSensitiveField(attribute)
        physicalShiftHeld = false
        shiftUsedInChord = false
        shiftPressedWithAlt = false
        lastDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
        longPressConsumedKeyCode = KeyEvent.KEYCODE_UNKNOWN
        consumedDownKeys.clear()
        if (!editableInput) {
            wantStripVisible = false
            userDismissed = false
            typingActive = false
            reshowAttempts = 0
            processor.finishInput()
            updateInputViewShown()
            if (hasVisibleImeWindow()) {
                requestSelfHide()
            }
            publishState()
            return
        }
        lastInputStartedAtMs = SystemClock.uptimeMillis()
        userDismissed = false
        processor.startInput(isPassword, if (actualPasswordField) "" else inputTarget.textBeforeCursor(32))
        if (!restarting) {
            wantStripVisible = false
            typingActive = false
            reshowAttempts = 0
            updateInputViewShown()
            if (showOnTypingOnly && hasHardwareKeyboard() && hasVisibleImeWindow()) {
                requestSelfHide()
            }
        }
        publishState()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        inputTokenReady = true
        if (info != null && !editableInput && isEditableInput(info)) {
            editableInput = true
            editableInputActive = true
        }
        ImeAutoSwitchMonitor.onImeStartInput(this, editableInput, restarting)
        if (ImeAutoSwitchMonitor.shouldSuppressInputView(applicationContext)) {
            requestSelfHide()
            return
        }
        styleImeWindow()
        lifecycleOwner.onStart()
        publishState()
    }

    override fun onFinishInput() {
        editableInput = false
        editableInputActive = false
        wantStripVisible = false
        userDismissed = false
        typingActive = false
        reshowAttempts = 0
        physicalShiftHeld = false
        shiftUsedInChord = false
        shiftPressedWithAlt = false
        lastDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
        longPressConsumedKeyCode = KeyEvent.KEYCODE_UNKNOWN
        consumedDownKeys.clear()
        processor.finishInput()
        publishState()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (processor.hasComposing()) {
            if (candidatesStart < 0 || candidatesEnd < 0 || newSelStart != candidatesEnd || newSelEnd != candidatesEnd) {
                processor.onCursorMovedExternally(inputTarget)
                publishState()
            }
        } else if (newSelStart != oldSelStart || newSelEnd != oldSelEnd) {
            processor.onSelectionChanged(if (actualPasswordField) "" else inputTarget.textBeforeCursor(32))
            publishState()
        }
    }

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val locale = newSubtype?.locale.orEmpty().replace('_', '-').lowercase()
        val matched = when {
            locale.startsWith("zh-tw") || locale.startsWith("zh-hk") || locale.startsWith("zh-hant") -> StripLang.ZH_TW
            locale.startsWith("zh") -> StripLang.ZH_CN
            else -> StripLang.entries.firstOrNull { locale.startsWith(it.code, ignoreCase = true) }
        }
        matched?.let { processor.setLanguage(it, inputTarget) }
        publishState()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val info = currentInputEditorInfo
        if (!stripEnabled || currentInputConnection == null || !isEditableInput(info) || isQuickSearchField(info)) {
            return super.onKeyDown(keyCode, event)
        }
        if (!editableInput) {
            editableInput = true
            editableInputActive = true
        }
        if (handleKeyDown(keyCode, event)) {
            consumedDownKeys.add(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) {
            longPressConsumedKeyCode = KeyEvent.KEYCODE_UNKNOWN
        }
        if (keyCode != KeyEvent.KEYCODE_SHIFT_LEFT && keyCode != KeyEvent.KEYCODE_SHIFT_RIGHT && (physicalShiftHeld || event.isShiftPressed)) {
            shiftUsedInChord = true
        }
        if (physicalCapsLock != event.isCapsLockOn) {
            physicalCapsLock = event.isCapsLockOn
        }

        val isLangSwitchChord = keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH ||
            (keyCode == KeyEvent.KEYCODE_SPACE && (event.isCtrlPressed || event.isMetaPressed || (shiftSpaceSwitch && event.isShiftPressed)))
        if (isLangSwitchChord) {
            if (event.repeatCount == 0) {
                triggerHaptic(isKeyPress = false)
                processor.cycleLanguage(inputTarget)
                publishState()
                revealStripForTyping(force = true)
            }
            return true
        }

        if ((keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) && event.isShiftPressed && event.repeatCount == 0) {
            shiftUsedInChord = true
            triggerHaptic(isKeyPress = false)
            processor.cycleLanguage(inputTarget)
            publishState()
            revealStripForTyping(force = true)
            return true
        }
        if ((keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) && event.isAltPressed && event.repeatCount == 0) {
            shiftPressedWithAlt = true
            shiftUsedInChord = true
            triggerHaptic(isKeyPress = false)
            processor.cycleLanguage(inputTarget)
            publishState()
            revealStripForTyping(force = true)
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_SPACE && event.isAltPressed && !event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed) {
            if (event.repeatCount == 0) {
                if (!isImeWindowVisible()) {
                    revealStripForTyping(force = true)
                } else if (processor.acceptSuggestionAt(0, inputTarget)) {
                    publishState()
                }
            }
            return true
        }

        if ((event.isCtrlPressed || event.isAltPressed) && !event.isMetaPressed && event.repeatCount == 0) {
            val pickIdx = when (keyCode) {
                KeyEvent.KEYCODE_1 -> 0
                KeyEvent.KEYCODE_2 -> 1
                KeyEvent.KEYCODE_3 -> 2
                else -> -1
            }
            if (pickIdx >= 0 && processor.acceptSuggestionAt(pickIdx, inputTarget)) {
                publishState()
                revealStripForTyping()
                return true
            }
        }

        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            if (event.repeatCount == 0 && !shiftPressedWithAlt) {
                physicalShiftHeld = true
                shiftUsedInChord = false
                publishState()
            }
            return false
        }

        if (KeyEvent.isModifierKey(keyCode)) {
            return false
        }

        if (event.repeatCount == 0) {
            lastDownKeyCode = keyCode
        }

        if (event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) {
            processor.onCursorMovedExternally(inputTarget)
            publishState()
            return false
        }

        if (keyCode == KeyEvent.KEYCODE_TAB && uiState.value.activeDrawer == StripDrawer.NONE &&
            (processor.hasComposing() || processor.hasSelectedSuggestion()) && processor.hasSuggestions()
        ) {
            if (processor.moveSuggestionSelection(if (event.isShiftPressed) -1 else 1)) {
                publishState()
                revealStripForTyping()
                return true
            }
        }

        if (!event.isShiftPressed && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && uiState.value.activeDrawer == StripDrawer.NONE &&
            (processor.hasComposing() || processor.hasSelectedSuggestion()) && processor.hasSuggestions()
        ) {
            if (processor.moveSuggestionSelection(1)) {
                publishState()
                return true
            }
        }

        if (!event.isShiftPressed && keyCode == KeyEvent.KEYCODE_DPAD_LEFT && uiState.value.activeDrawer == StripDrawer.NONE &&
            processor.hasSelectedSuggestion()
        ) {
            if (processor.moveSuggestionSelection(-1)) {
                publishState()
                return true
            }
        }

        if (!event.isShiftPressed && keyCode == KeyEvent.KEYCODE_DPAD_UP && uiState.value.activeDrawer == StripDrawer.NONE &&
            processor.hasComposing() && !processor.hasSelectedSuggestion() && processor.hasSuggestions()
        ) {
            if (processor.selectFirstSuggestion()) {
                publishState()
                return true
            }
        }

        if (!event.isShiftPressed && (keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_ESCAPE) &&
            uiState.value.activeDrawer == StripDrawer.NONE && processor.hasSelectedSuggestion()
        ) {
            if (processor.clearSuggestionSelection()) {
                publishState()
                return true
            }
        }

        if (physicalShiftHeld != event.isShiftPressed) {
            physicalShiftHeld = event.isShiftPressed
        }

        val activeLang = processor.currentLanguage()
        val isCaseKeyboard = DeviceState.isCaseKeyboard(event.device)
        val translated = PhysicalLayoutTranslator.translate(
            keyCode = keyCode,
            shifted = event.isShiftPressed,
            rawUnicode = event.unicodeChar,
            lang = activeLang,
            compactCaseKeyboard = isCaseKeyboard,
            capsLock = event.isCapsLockOn,
            literalPunctuation = literalPunctuationField,
        )

        if (uiState.value.activeDrawer == StripDrawer.EMOJI) {
            val firstEmoji = emojiCatalog.search(uiState.value.emojiQuery).firstOrNull()?.glyph
            val consumed = processor.handleEmojiKey(
                ch = translated,
                isBackspace = keyCode == KeyEvent.KEYCODE_DEL,
                isEnter = keyCode == KeyEvent.KEYCODE_ENTER,
                isEscape = keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK,
                firstEmoji = firstEmoji,
                target = inputTarget,
            )
            if (consumed) {
                if (keyCode == KeyEvent.KEYCODE_ENTER && !firstEmoji.isNullOrEmpty() && !isSensitiveField(currentInputEditorInfo)) {
                    emojiCatalog.recordRecent(firstEmoji)
                }
                publishState()
                return true
            }
        }

        if ((keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK) && uiState.value.activeDrawer != StripDrawer.NONE) {
            processor.closeDrawer()
            publishState()
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (event.repeatCount == 0) {
                revealStripForTyping()
                triggerHaptic(isKeyPress = true)
            }
            val handled = processor.onBackspace(inputTarget)
            publishState()
            return handled
        }

        if (keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.repeatCount == 0) {
                revealStripForTyping()
                triggerHaptic(isKeyPress = true)
            }
            val handled = processor.onEnter(inputTarget)
            publishState()
            return handled
        }

        if (translated != null && !translated.isISOControl()) {
            val holdMs = event.eventTime - event.downTime
            if (event.repeatCount == 1 &&
                lastDownKeyCode == keyCode &&
                holdMs >= LONG_PRESS_MIN_HOLD_MS
            ) {
                if (processor.onLongPressRepeat(
                        translated,
                        inputTarget,
                        keyCode = keyCode,
                        compactCaseKeyboard = isCaseKeyboard,
                        numericField = numericField,
                    )
                ) {
                    longPressConsumedKeyCode = keyCode
                    triggerHaptic(isKeyPress = false)
                    publishState()
                    if (uiState.value.variations.isNotEmpty()) {
                        revealStripForTyping(force = true)
                    }
                    return true
                }
            }
            if (event.repeatCount > 1 && longPressConsumedKeyCode == keyCode) {
                return true
            }
            if (event.repeatCount == 0) {
                revealStripForTyping()
                triggerHaptic(isKeyPress = true)
            }
            val handled = processor.onCharTyped(
                translated,
                event.isShiftPressed || event.isCapsLockOn,
                inputTarget,
                autoDetectLang = false,
                isRepeat = event.repeatCount > 0,
            )
            publishState()
            if (handled) {
                revealStripForTyping()
                return true
            }
            if (uiState.value.isPasswordField || (event.unicodeChar != 0 && event.unicodeChar.toChar() != translated)) {
                val out = if (uiState.value.isPasswordField) {
                    processor.consumeEffectiveUpper(translated, event.isShiftPressed || event.isCapsLockOn)
                } else {
                    translated
                }
                inputTarget.commit(out.toString())
                publishState()
                revealStripForTyping()
                return true
            }
            revealStripForTyping()
        }

        return false
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == lastDownKeyCode) {
            lastDownKeyCode = KeyEvent.KEYCODE_UNKNOWN
        }
        if (keyCode == longPressConsumedKeyCode) {
            longPressConsumedKeyCode = KeyEvent.KEYCODE_UNKNOWN
        }
        if (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            val wasCleanTap = !shiftUsedInChord && !shiftPressedWithAlt
            shiftPressedWithAlt = false
            shiftUsedInChord = false
            physicalShiftHeld = event.isShiftPressed
            if (wasCleanTap && !uiState.value.isPasswordField && !processor.currentLanguage().isCjkNoSpace) {
                processor.onShiftTap()
            }
            publishState()
        } else if (keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            shiftPressedWithAlt = false
        }
        if (consumedDownKeys.remove(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    internal suspend fun restorePreviousInputMethod(targetImeId: String?, preferPrevious: Boolean): Boolean {
        if (!inputTokenReady) return false
        val kumiId = ImeAutoSwitchMonitor.kumiImeId(applicationContext)
        fun leftKumi(): Boolean {
            val active = ImeAutoSwitchMonitor.currentDefaultImeId(applicationContext) ?: return false
            return !ImeAutoSwitchController.sameIme(active, kumiId)
        }
        suspend fun awaitChange(): Boolean {
            repeat(8) {
                if (leftKumi()) return true
                delay(40L)
            }
            return leftKumi()
        }
        return ImeAutoSwitchController.executeRestore(
            targetImeId = targetImeId,
            preferPrevious = preferPrevious,
            switchById = { id -> switchInputMethod(id) },
            switchToPrevious = { switchToPreviousInputMethod() },
            switchToNext = { switchToNextInputMethod(false) },
            leftKumi = ::leftKumi,
            awaitChange = ::awaitChange,
        )
    }

    internal fun revealStripAfterSuppressedRestore() {
        selfHideUntilMs = 0L
        userDismissed = false
        updateInputViewShown()
        if (editableInput && onEvaluateInputViewShown()) {
            wantStripVisible = true
            requestShowSelf(0)
        }
    }

    internal suspend fun passThroughToVirtualKeyboard(
        targetImeId: String,
        targetSubtype: InputMethodSubtype?,
    ): Boolean {
        if (!inputTokenReady) return false
        val kumiId = ImeAutoSwitchMonitor.kumiImeId(applicationContext)
        fun leftKumi(): Boolean {
            val active = ImeAutoSwitchMonitor.currentDefaultImeId(applicationContext) ?: return false
            return !ImeAutoSwitchController.sameIme(active, kumiId)
        }
        suspend fun awaitChange(): Boolean {
            repeat(8) {
                if (leftKumi()) return true
                delay(40L)
            }
            return leftKumi()
        }
        return ImeAutoSwitchController.executeDetachedPassThrough(
            targetImeId = targetImeId,
            hasTargetSubtype = targetSubtype != null,
            switchByIdAndSubtype = {
                if (targetSubtype != null) {
                    switchInputMethod(targetImeId, targetSubtype)
                }
            },
            switchById = { id -> switchInputMethod(id) },
            switchToPrevious = { switchToPreviousInputMethod() },
            leftKumi = ::leftKumi,
            awaitChange = ::awaitChange,
        )
    }

    override fun onDestroy() {
        inputTokenReady = false
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        mainHandler.removeCallbacksAndMessages(null)
        ImeAutoSwitchMonitor.detachImeService(this)
        editableInputActive = false
        detachClipboard?.invoke()
        detachClipboard = null
        lifecycleOwner.onDestroy()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun applySettings(s: AppSettings) {
        stripEnabled = s.imeStripEnabled
        alwaysShowStrip = s.imeAlwaysShowStrip
        showOnTypingOnly = s.imeShowOnTypingOnly
        shiftSpaceSwitch = s.imeShiftSpaceSwitch
        hapticMode = s.imeHapticMode
        hapticDurationMs = s.imeHapticDurationMs
        showQuickExtras.value = s.imeShowQuickExtras
        amoledWalkman.value = s.amoledWalkmanTheme
        caseAccent.value = s.caseAccent
        styleImeWindow()
        val enabledLangs = s.imeEnabledLangs.map(StripLang::fromCode).distinct().ifEmpty { listOf(StripLang.EN, StripLang.RU) }
        serviceScope.launch(Dispatchers.IO) {
            enabledLangs.forEach { lang ->
                when {
                    lang == StripLang.JA -> dictManager.getJapanese()
                    lang.isPinyin -> dictManager.getPinyin(lang.code)
                    else -> dictManager.get(lang.code)
                }
            }
        }
        processor.updateConfig(
            ImeConfig(
                stripEnabled = s.imeStripEnabled,
                autoCorrect = s.imeAutoCorrect,
                autoCapitalize = s.imeAutoCapitalize,
                doubleSpacePeriod = s.imeDoubleSpacePeriod,
                stickyShift = s.imeStickyShift,
                longPressBehavior = s.imeLongPressBehavior,
                showQuickExtras = s.imeShowQuickExtras,
                defaultLang = StripLang.fromCode(s.imeDefaultLang),
                enabledLangs = enabledLangs,
                shiftSpaceSwitch = s.imeShiftSpaceSwitch,
                snippets = s.imeSnippets,
            ),
        )
        updateInputViewShown()
        publishState()
    }

    private fun isEditableInput(info: EditorInfo?): Boolean =
        info != null && info.inputType != InputType.TYPE_NULL

    private fun hasHardwareKeyboard(): Boolean =
        resources.configuration.keyboard != Configuration.KEYBOARD_NOKEYS

    private fun publishState() {
        uiState.value = processor.snapshot(
            kumiConnected = kumiSnapshot.connected,
            kumiLayer = kumiSnapshot.activeLayer,
            kumiCapsWord = kumiSnapshot.capsWord,
            hasHardwareKeyboard = hasHardwareKeyboard(),
            clipboard = clipboardStore.currentItems(),
            physicalShiftHeld = physicalShiftHeld,
            physicalCapsLock = physicalCapsLock,
        )
    }

    private fun isNumericField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
    }

    private fun isLiteralPunctuationField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) return true
        return cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
    }

    private fun isActualPassword(info: EditorInfo?): Boolean {
        if (info == null) return false
        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return true
        return cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )
    }

    private fun isQuickSearchField(info: EditorInfo?): Boolean {
        if (info == null) return false
        return info.packageName == packageName &&
            (info.privateImeOptions == QUICK_SEARCH_IME_OPTION || (info.imeOptions and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH)
    }

    private fun isSensitiveField(info: EditorInfo?): Boolean {
        if (info == null) return false
        if (isQuickSearchField(info)) return true
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return true
        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_NUMBER) return true
        if (cls == InputType.TYPE_CLASS_TEXT) {
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_URI ||
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            ) return true
            if (type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) return true
        }
        return false
    }

    companion object {
        const val QUICK_SEARCH_IME_OPTION = "org.mindone.snapcase.QUICK_SEARCH"

        @Volatile
        var editableInputActive: Boolean = false
            private set

        internal fun shouldShowInputView(
            stripEnabled: Boolean,
            editableInput: Boolean,
            actualPasswordField: Boolean,
            hasHardwareKeyboard: Boolean,
            alwaysShowStrip: Boolean,
            userDismissed: Boolean,
            showOnTypingOnly: Boolean,
            typingActive: Boolean,
            suppressForRestore: Boolean = false,
        ): Boolean {
            if (!editableInput || suppressForRestore) return false
            if (!hasHardwareKeyboard) return alwaysShowStrip || actualPasswordField
            if (!stripEnabled || actualPasswordField) return false
            if (userDismissed) return false
            return if (showOnTypingOnly) typingActive else true
        }

        internal fun shouldShowOnRequest(
            flags: Int,
            stripEnabled: Boolean,
            editableInput: Boolean,
            actualPasswordField: Boolean,
            hasHardwareKeyboard: Boolean,
            alwaysShowStrip: Boolean,
            userDismissed: Boolean,
            showOnTypingOnly: Boolean,
            typingActive: Boolean,
            suppressForRestore: Boolean = false,
        ): Boolean {
            if (!editableInput || suppressForRestore) return false
            @Suppress("DEPRECATION")
            val explicit = (flags and InputMethod.SHOW_EXPLICIT) != 0
            if (!hasHardwareKeyboard) return explicit || alwaysShowStrip || actualPasswordField
            if (!stripEnabled || actualPasswordField) return false
            if (explicit && (!showOnTypingOnly || userDismissed)) return true
            return shouldShowInputView(
                stripEnabled = stripEnabled,
                editableInput = editableInput,
                actualPasswordField = actualPasswordField,
                hasHardwareKeyboard = true,
                alwaysShowStrip = alwaysShowStrip,
                userDismissed = userDismissed,
                showOnTypingOnly = showOnTypingOnly,
                typingActive = typingActive,
                suppressForRestore = false,
            )
        }

        internal fun computeImeContentTopInsets(
            decorHeight: Int,
            rootHeight: Int,
            displayHeight: Int,
            shown: Boolean,
        ): Int {
            if (!shown || rootHeight <= 0) return decorHeight.coerceAtLeast(0)
            val maxBar = if (displayHeight > 0) (displayHeight * 3) / 5 else rootHeight
            val barHeight = rootHeight.coerceAtMost(maxBar)
            return if (decorHeight > 0) (decorHeight - barHeight).coerceAtLeast(0) else 0
        }

        internal fun shouldMarkUserDismissed(
            editableInput: Boolean,
            wasWindowVisible: Boolean,
            typingActive: Boolean,
            showOnTypingOnly: Boolean,
            screenInteractive: Boolean,
            keyguardLocked: Boolean,
            nowMs: Long,
            selfHideUntilMs: Long,
            lastInputStartedAtMs: Long,
            windowShownAtMs: Long,
        ): Boolean {
            if (!editableInput || !wasWindowVisible) return false
            if (!typingActive && showOnTypingOnly) return false
            if (!screenInteractive || keyguardLocked) return false
            if (selfHideUntilMs > 0L && nowMs <= selfHideUntilMs) return false
            if (lastInputStartedAtMs > 0L && nowMs - lastInputStartedAtMs in 0..INPUT_START_HIDE_GRACE_MS) return false
            if (windowShownAtMs > 0L && nowMs - windowShownAtMs in 0..WINDOW_SHOWN_DISMISS_GRACE_MS) return false
            return true
        }

        private const val LONG_PRESS_MIN_HOLD_MS = 350L
        private const val SELF_HIDE_GRACE_MS = 1000L
        private const val INPUT_START_HIDE_GRACE_MS = 750L
        private const val WINDOW_SHOWN_DISMISS_GRACE_MS = 400L
        private const val SHOW_REQUEST_DEDUP_MS = 50L
    }
}
