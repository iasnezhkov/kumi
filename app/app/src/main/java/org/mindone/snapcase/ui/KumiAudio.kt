// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow
import org.mindone.snapcase.R
import org.mindone.snapcase.data.AppPreferences
import org.mindone.snapcase.kumi.AudioChannel
import org.mindone.snapcase.kumi.AudioMeters
import org.mindone.snapcase.kumi.AudioSpectrum
import org.mindone.snapcase.kumi.AudioStatus
import org.mindone.snapcase.kumi.BuiltinSoundPresetId
import org.mindone.snapcase.kumi.CaseError
import org.mindone.snapcase.kumi.ClassHMode
import org.mindone.snapcase.kumi.CrossfeedMode
import org.mindone.snapcase.kumi.CustomSoundPreset
import org.mindone.snapcase.kumi.DacExtras
import org.mindone.snapcase.kumi.DcPhaseMode
import org.mindone.snapcase.kumi.DspExtras
import org.mindone.snapcase.kumi.DspSettings
import org.mindone.snapcase.kumi.EqMath
import org.mindone.snapcase.kumi.EqProfile
import org.mindone.snapcase.kumi.HwVolumeSettings
import org.mindone.snapcase.kumi.ImpedanceReport
import org.mindone.snapcase.kumi.ImpedanceTier
import org.mindone.snapcase.kumi.Jack
import org.mindone.snapcase.kumi.JackAutoStatus
import org.mindone.snapcase.kumi.JackSettings
import org.mindone.snapcase.kumi.KumiLimits
import org.mindone.snapcase.kumi.KumiSession
import org.mindone.snapcase.kumi.KumiSoundPresets
import org.mindone.snapcase.kumi.KumiState
import org.mindone.snapcase.kumi.MicSettings
import org.mindone.snapcase.kumi.OutputFilter
import org.mindone.snapcase.kumi.OutputSettings
import org.mindone.snapcase.kumi.OversamplingMode
import org.mindone.snapcase.kumi.SoundEngineSettings
import org.mindone.snapcase.kumi.SoundPresetConfig
import org.mindone.snapcase.kumi.StreamKind
import org.mindone.snapcase.kumi.TestToneRequest
import org.mindone.snapcase.kumi.VinylMode

fun KumiState.isUacSleeping(): Boolean =
    (device?.capabilities?.audioOut == false || audio?.usbAudioPresent == false) && dacExtras?.autoUacOnJack == true

@Composable
fun kumiFriendlyError(state: KumiState): String = when (state.errorKind) {
    CaseError.Unsupported -> stringResource(
        if (state.isUacSleeping()) R.string.kumi_err_audio_unplugged else R.string.kumi_err_unsupported,
    )
    CaseError.Busy -> stringResource(R.string.kumi_err_busy)
    CaseError.WrongState -> stringResource(R.string.kumi_err_wrong_state)
    CaseError.NotUnlocked -> stringResource(R.string.kumi_err_not_unlocked)
    CaseError.StorageFull -> stringResource(R.string.kumi_err_storage_full)
    CaseError.HardwareFault -> stringResource(R.string.kumi_err_hardware_fault)
    CaseError.InvalidArgument -> stringResource(R.string.kumi_dev_refused_argument)
    CaseError.VerifyFailed -> stringResource(R.string.kumi_err_verify_failed)
    CaseError.PresenceRequired -> stringResource(R.string.kumi_err_presence_required)
    else -> when (state.errorBridgeKind) {
        "NoReply" -> stringResource(R.string.kumi_err_no_reply)
        "Transport", "Link" -> stringResource(R.string.kumi_err_usb_link)
        "Decode" -> stringResource(R.string.kumi_err_protocol)
        else -> {
            val raw = state.error.orEmpty()
            when {
                raw.contains("not connected", ignoreCase = true) -> stringResource(R.string.kumi_err_not_connected)
                raw.contains("timeout", ignoreCase = true) -> stringResource(R.string.kumi_err_no_reply)
                raw.isBlank() -> stringResource(R.string.kumi_err_generic)
                else -> stringResource(R.string.kumi_err_generic)
            }
        }
    }
}

@Composable
fun friendlyNetworkError(raw: String): String = when {
    raw.contains("UnknownHost", ignoreCase = true) ||
        raw.contains("Unable to resolve host", ignoreCase = true) ||
        raw.contains("ConnectException", ignoreCase = true) ||
        raw.contains("Network is unreachable", ignoreCase = true) -> stringResource(R.string.kumi_err_network_offline)
    raw.contains("Timeout", ignoreCase = true) -> stringResource(R.string.kumi_err_network_timeout)
    raw.contains("HTTP 403", ignoreCase = true) || raw.contains("429") -> stringResource(R.string.kumi_err_network_rate_limit)
    else -> stringResource(R.string.kumi_err_network_generic)
}

@Composable
fun KumiErrorBanner(state: KumiState, onDismiss: () -> Unit) {
    if (state.error == null) return
    DismissibleErrorBanner(kumiFriendlyError(state), onDismiss = onDismiss)
}

@Composable
fun KumiAudioScreen(
    kumi: KumiSession,
    math: EqMath,
    prefs: AppPreferences,
    onBack: () -> Unit = {},
    onOpenEq: (Int) -> Unit,
    onLineOutToggled: (Boolean) -> Unit = {},
) {
    val state by kumi.state.collectAsStateWithLifecycle()
    val appSettings by prefs.settings.collectAsStateWithLifecycle()
    val customPresets = appSettings.customSoundPresets
    val caps = state.device?.capabilities
    var page by rememberSaveable { mutableIntStateOf(0) }
    var lastEqSlot by rememberSaveable { mutableIntStateOf(0) }
    var confirmLineOut by remember { mutableStateOf(false) }
    var showSavePreset by remember { mutableStateOf(false) }
    var managePreset by remember { mutableStateOf<CustomSoundPreset?>(null) }
    var dismissedDacFaults by rememberSaveable { mutableLongStateOf(0L) }
    val hasAudioControls = caps?.audioOut == true || state.output != null || state.dsp != null || state.dacExtras != null
    val hasEq = caps?.parametricEq == true || state.eqSlots.any { it != null } || state.output != null
    val uacSleeping = state.isUacSleeping()
    val activeEq = state.audio?.eqActive
    if (activeEq != null) lastEqSlot = activeEq

    val listState = rememberLazyListState()
    LaunchedEffect(page) { listState.scrollToItem(0) }

    val shTab = stringResource(R.string.kumi_key_hint_tab)
    val shEq = stringResource(R.string.eq_title)
    val shAb = stringResource(R.string.kumi_key_hint_eq_ab)
    val shXfeed = stringResource(R.string.kumi_tile_crossfeed)
    val shLoud = stringResource(R.string.kumi_loudness)
    val shLimit = stringResource(R.string.kumi_limiter)
    val shAutoLevel = stringResource(R.string.kumi_auto_level)
    val shClassH = stringResource(R.string.kumi_class_h_label)
    val shLineOut = stringResource(R.string.kumi_line_out)
    val shLineOutBadge = stringResource(R.string.kumi_line_out_badge)
    val shFilter = stringResource(R.string.sound_filter)
    val shMeasure = stringResource(R.string.kumi_impedance_measure)
    val shLeft = stringResource(R.string.kumi_dev_bench_left)
    val shRight = stringResource(R.string.kumi_dev_bench_right)
    val shBoth = stringResource(R.string.kumi_dev_bench_both)
    val shPhase = stringResource(R.string.kumi_test_phase)

    val effectsKeys = rememberMnemonicKeys(
        specs = listOf(
            ShortcutSpec("eq", shEq, KeyEvent.KEYCODE_E),
            ShortcutSpec("xfeed", shXfeed, KeyEvent.KEYCODE_S),
            ShortcutSpec("loud", shLoud, KeyEvent.KEYCODE_D),
            ShortcutSpec("limit", shLimit, KeyEvent.KEYCODE_P),
            ShortcutSpec("auto_level", shAutoLevel, KeyEvent.KEYCODE_A),
        ),
    )
    val dacKeys = rememberMnemonicKeys(
        specs = listOf(
            ShortcutSpec("power", shClassH, KeyEvent.KEYCODE_H),
            ShortcutSpec("line_out", shLineOut, KeyEvent.KEYCODE_L, hintLabel = shLineOutBadge),
            ShortcutSpec("filter", shFilter, KeyEvent.KEYCODE_S),
        ),
    )
    val toolsKeys = rememberMnemonicKeys(
        specs = listOf(
            ShortcutSpec("measure", shMeasure, KeyEvent.KEYCODE_C),
            ShortcutSpec("left", shLeft, KeyEvent.KEYCODE_L),
            ShortcutSpec("right", shRight, KeyEvent.KEYCODE_R),
            ShortcutSpec("both", shBoth, KeyEvent.KEYCODE_O),
            ShortcutSpec("phase", shPhase, KeyEvent.KEYCODE_P),
        ),
    )

    val audioShortcuts = when (page) {
        0 -> listOfNotNull(
            effectsKeys.pair("eq"),
            "␣" to shAb,
            effectsKeys.pair("xfeed"),
            effectsKeys.pair("loud"),
            effectsKeys.pair("limit"),
            effectsKeys.pair("auto_level"),
            "↵" to shTab,
        )
        1 -> dacKeys.pairs() + ("↵" to shTab)
        else -> toolsKeys.pairs() + ("↵" to shTab)
    }

    if (state.connected) {
        RegisterScreenTabs(count = 3, current = page, onSelect = { page = it })
        RegisterScreenScroll(listState)
    }

    RegisterScreenKeys(
        key = listOf(
            page,
            state.connected,
            activeEq,
            lastEqSlot,
            state.eqSlots,
            state.dsp,
            state.dspExtras,
            state.output,
            state.dacExtras,
            state.audio?.stream,
            state.measuringImpedance,
            state.testTonePlaying,
            effectsKeys,
            dacKeys,
            toolsKeys,
        ),
        shortcuts = if (state.connected) audioShortcuts else emptyList(),
    ) { code, repeat ->
        if (repeat || !state.connected) return@RegisterScreenKeys false
        when (page) {
            0 -> {
                if (code == KeyEvent.KEYCODE_SPACE) {
                    return@RegisterScreenKeys if (hasEq) {
                        if (activeEq != null) kumi.selectEq(null)
                        else {
                            val t = lastEqSlot.takeIf { state.eqSlots.getOrNull(it) != null } ?: state.eqSlots.indexOfFirst { it != null }
                            if (t >= 0) kumi.selectEq(t) else onOpenEq(0)
                        }
                        true
                    } else {
                        false
                    }
                }
                when (effectsKeys.idFor(code)) {
                    "eq" -> if (hasEq) { onOpenEq(activeEq ?: lastEqSlot); true } else false
                    "xfeed" -> state.dsp?.let { dsp ->
                        val modes = CrossfeedMode.entries
                        kumi.setDsp(dsp.copy(crossfeed = modes[(modes.indexOf(dsp.crossfeed) + 1) % modes.size]))
                        true
                    } ?: false
                    "loud" -> state.dsp?.let { dsp ->
                        kumi.setDsp(dsp.copy(loudness = !dsp.loudness))
                        true
                    } ?: false
                    "limit" -> state.dsp?.let { dsp ->
                        kumi.setDsp(dsp.copy(limiter = !dsp.limiter))
                        true
                    } ?: false
                    "auto_level" -> state.dspExtras?.let { ex ->
                        kumi.setDspExtras(ex.copy(autoLevel = !ex.autoLevel))
                        true
                    } ?: false
                    else -> false
                }
            }
            1 -> when (dacKeys.idFor(code)) {
                "power" -> state.dacExtras?.let { ex ->
                    if (ex.lineOut) return@let false
                    val modes = ClassHMode.entries
                    kumi.setDacExtras(ex.copy(classH = modes[(modes.indexOf(ex.classH) + 1) % modes.size]))
                    true
                } ?: false
                "line_out" -> state.dacExtras?.let { ex ->
                    if (ex.lineOut) {
                        kumi.setDacExtras(ex.copy(lineOut = false)) {
                            if (!kumi.simulated) onLineOutToggled(false)
                        }
                    } else {
                        confirmLineOut = true
                    }
                    true
                } ?: false
                "filter" -> state.output?.let { out ->
                    val filters = OutputFilter.entries
                    kumi.setOutput(out.copy(filter = filters[(filters.indexOf(out.filter) + 1) % filters.size]))
                    true
                } ?: false
                else -> false
            }
            else -> {
                val streamingNow = state.audio?.stream != null && !kumi.simulated
                when (toolsKeys.idFor(code)) {
                    "measure" -> if (!state.measuringImpedance && !streamingNow && !state.testTonePlaying) {
                        kumi.measureImpedance(); true
                    } else false
                    "left" -> if (!streamingNow && !state.measuringImpedance) {
                        kumi.playTestTone(TestToneRequest(AudioChannel.Left, 1_000, 1_500, false)); true
                    } else false
                    "right" -> if (!streamingNow && !state.measuringImpedance) {
                        kumi.playTestTone(TestToneRequest(AudioChannel.Right, 1_000, 1_500, false)); true
                    } else false
                    "both" -> if (!streamingNow && !state.measuringImpedance) {
                        kumi.playTestTone(TestToneRequest(AudioChannel.Both, 1_000, 1_500, false)); true
                    } else false
                    "phase" -> if (!streamingNow && !state.measuringImpedance) {
                        kumi.playTestTone(TestToneRequest(AudioChannel.Both, 1_000, 1_500, true)); true
                    } else false
                    else -> false
                }
            }
        }
    }

    if (!state.connected) {
        Column(Modifier.fillMaxSize()) {
            InlineTitleHeader(stringResource(R.string.kumi_audio_title), onBack = onBack)
            Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
                SectionCard(stringResource(R.string.kumi_case_absent)) {
                    Note(stringResource(R.string.kumi_case_absent_text))
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        InlineTabHeader(
            tabs = listOf(
                stringResource(R.string.kumi_audio_tab_effects),
                stringResource(R.string.kumi_audio_tab_dac),
                stringResource(R.string.kumi_audio_tab_tools),
            ),
            selectedIndex = page,
            onSelect = { page = it },
            onBack = onBack,
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            state = listState,
            contentPadding = PaddingValues(top = 0.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (state.error != null) {
                item { KumiErrorBanner(state, kumi::clearError) }
            }
            when (page) {
                0 -> {
                    item {
                        NowPlayingAudioCard(
                            audio = state.audio,
                            jackAuto = state.jackAutoStatus,
                            liveMeters = kumi.liveMeters,
                            liveSpectrum = kumi.liveSpectrum,
                            autoLevelOn = state.dspExtras?.autoLevel == true,
                            uacSleeping = uacSleeping,
                            lineOutActive = state.dacExtras?.lineOut == true,
                            dismissedDacFaults = dismissedDacFaults,
                            onDismissDacFault = { dismissedDacFaults = state.audio?.counters?.dacFaults ?: dismissedDacFaults },
                        )
                    }
                    if (hasAudioControls && state.dsp != null) {
                        item {
                            SoundPresetsCard(
                                state = state,
                                customPresets = customPresets,
                                onToggleDirect = { kumi.toggleDirectSource() },
                                onApplyPreset = { kumi.applySoundPreset(it) },
                                onSaveClick = { showSavePreset = true },
                                onManageCustom = { managePreset = it },
                            )
                        }
                    }
                    if (hasAudioControls && state.hwVolume != null) {
                        item {
                            HardwareVolumeCard(
                                volume = state.hwVolume!!,
                                autoStatus = state.jackAutoStatus,
                                output = state.output,
                                lineOut = state.dacExtras?.lineOut == true,
                                dsdStream = state.audio?.stream?.kind?.let { it == StreamKind.Dop || it == StreamKind.NativeDsd } == true,
                                onChange = { kumi.setHwVolume(it) },
                            )
                        }
                    }
                    if (hasEq) {
                        item {
                            EqQuickCard(
                                state = state,
                                math = math,
                                curveHeight = 62,
                                liveSpectrum = kumi.liveSpectrum,
                                compact = true,
                                editKeyHint = effectsKeys.label("eq"),
                                onSelect = { kumi.selectEq(it) },
                                onEdit = onOpenEq,
                            )
                        }
                    }
                    if (hasAudioControls) {
                        item {
                            SoundEffectsCard(
                                dsp = state.dsp,
                                dspExtras = state.dspExtras,
                                xfeedKeyHint = effectsKeys.label("xfeed"),
                                loudKeyHint = effectsKeys.label("loud"),
                                limitKeyHint = effectsKeys.label("limit"),
                                autoLevelKeyHint = effectsKeys.label("auto_level"),
                                onChange = { kumi.setDsp(it) },
                                onExtras = { kumi.setDspExtras(it) },
                            )
                        }
                        if (state.soundEngine != null) {
                            item {
                                SoundEngineCard(
                                    engine = state.soundEngine!!,
                                    onChange = { kumi.setSoundEngine(it) },
                                )
                            }
                        }
                    }
                }
                1 -> {
                    if (hasAudioControls) {
                        item {
                            HeadphoneOutputCard(
                                output = state.output,
                                extras = state.dacExtras,
                                mic = state.mic.takeIf { caps?.audioIn == true },
                                oversamplingActive = state.soundEngine?.oversampling?.let { it != OversamplingMode.Off } == true,
                                powerKeyHint = dacKeys.label("power"),
                                lineOutKeyHint = dacKeys.label("line_out"),
                                filterKeyHint = dacKeys.label("filter"),
                                onOutput = { kumi.setOutput(it) },
                                onExtras = { next ->
                                    val wasLineOut = state.dacExtras?.lineOut == true
                                    if (next.lineOut && !wasLineOut) {
                                        confirmLineOut = true
                                    } else {
                                        kumi.setDacExtras(next) {
                                            if (wasLineOut && !next.lineOut && !kumi.simulated) onLineOutToggled(false)
                                        }
                                    }
                                },
                                onMic = { kumi.setMic(it) },
                            )
                        }
                        if (state.jackSettings != null) {
                            item {
                                JackAutoCard(
                                    settings = state.jackSettings!!,
                                    autoStatus = state.jackAutoStatus,
                                    onChange = { kumi.setJackSettings(it) },
                                )
                            }
                        }
                        item {
                            AdvancedSoundCard(
                                dsp = state.dsp,
                                dspExtras = state.dspExtras,
                                output = state.output,
                                extras = state.dacExtras,
                                dsd = caps?.dsd == true || uacSleeping,
                                onDsp = { kumi.setDsp(it) },
                                onDspExtras = { kumi.setDspExtras(it) },
                                onOutput = { kumi.setOutput(it) },
                                onExtras = { kumi.setDacExtras(it) },
                            )
                        }
                    }
                }
                else -> {
                    if (hasAudioControls) {
                        item {
                            HeadphoneCheckCard(
                                impedance = state.impedance,
                                measuring = state.measuringImpedance,
                                streaming = state.audio?.stream != null && !kumi.simulated,
                                tonePlaying = state.testTonePlaying,
                                jackEmpty = state.audio?.jack == Jack.Empty,
                                measureKeyHint = toolsKeys.label("measure"),
                                leftKeyHint = toolsKeys.label("left"),
                                rightKeyHint = toolsKeys.label("right"),
                                bothKeyHint = toolsKeys.label("both"),
                                phaseKeyHint = toolsKeys.label("phase"),
                                onMeasure = { kumi.measureImpedance() },
                                onTone = { kumi.playTestTone(it) },
                            )
                        }
                    }
                }
            }
        }
        KeyboardHintStrip(
            hints = when (page) {
                0 -> listOf(
                    effectsKeys.label("eq") to shEq,
                    effectsKeys.label("xfeed") to shXfeed,
                    effectsKeys.label("loud") to shLoud,
                    "↵" to shTab,
                )
                1 -> listOf(
                    dacKeys.label("power") to shClassH,
                    dacKeys.label("line_out") to shLineOutBadge,
                    dacKeys.label("filter") to shFilter,
                    "↵" to shTab,
                )
                else -> listOf(
                    toolsKeys.label("measure") to shMeasure,
                    toolsKeys.label("left") to shLeft,
                    toolsKeys.label("right") to shRight,
                    "↵" to shTab,
                )
            },
        )
    }

    if (confirmLineOut) {
        ConfirmDialog(
            title = stringResource(R.string.kumi_line_out_confirm_title),
            text = stringResource(R.string.kumi_line_out_confirm_text),
            onConfirm = {
                state.dacExtras?.let {
                    kumi.setDacExtras(it.copy(lineOut = true)) {
                        if (!kumi.simulated) onLineOutToggled(true)
                    }
                }
            },
            onDismiss = { confirmLineOut = false },
        )
    }

    if (showSavePreset) {
        val snapshot = SoundPresetConfig.fromState(state)
        SaveSoundPresetDialog(
            customPresets = customPresets,
            snapshot = snapshot,
            onSave = { name, replaceId ->
                prefs.saveCustomSoundPreset(name, snapshot, replaceId)
                showSavePreset = false
            },
            onDismiss = { showSavePreset = false },
        )
    }

    managePreset?.let { target ->
        ManageSoundPresetDialog(
            preset = target,
            onRename = { newName ->
                prefs.renameCustomSoundPreset(target.id, newName)
                managePreset = null
            },
            onDelete = {
                prefs.deleteCustomSoundPreset(target.id)
                managePreset = null
            },
            onDismiss = { managePreset = null },
        )
    }
}

@Composable
private fun NowPlayingAudioCard(
    audio: AudioStatus?,
    jackAuto: JackAutoStatus?,
    liveMeters: StateFlow<AudioMeters?>,
    liveSpectrum: StateFlow<AudioSpectrum?>,
    autoLevelOn: Boolean,
    uacSleeping: Boolean,
    lineOutActive: Boolean,
    dismissedDacFaults: Long,
    onDismissDacFault: () -> Unit,
) {
    val stream = audio?.stream
    val spectrum by liveSpectrum.collectAsStateWithLifecycle()
    val s = spectrum?.takeIf { it.active }
    val lufsPill = if (s != null) {
        val lufs = if (s.lufsShortTermCenti > KumiLimits.LUFS_FLOOR_CENTI + 50) {
            "%.1f LUFS".format(s.lufsShortTermCenti / 100.0)
        } else if (s.lufsMomentaryCenti > KumiLimits.LUFS_FLOOR_CENTI + 50) {
            "%.1f LUFS".format(s.lufsMomentaryCenti / 100.0)
        } else {
            null
        }
        val tpCenti = maxOf(s.truePeakLeftCentiDb, s.truePeakRightCentiDb)
        val tp = if (tpCenti > KumiLimits.METER_FLOOR_CENTI_DB + 100) "%.1f TP".format(tpCenti / 100.0) else null
        val agc = if (autoLevelOn && s.autoLevelGainCentiDb != 0) centiDb(s.autoLevelGainCentiDb) else null
        listOfNotNull(lufs, tp, agc).joinToString(" · ").takeIf { it.isNotEmpty() }
    } else {
        null
    }
    SectionCard(
        title = if (stream == null) stringResource(R.string.kumi_nothing_playing) else streamTitle(stream.kind, stream.rateHz, stream.bits),
        compact = true,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (lineOutActive) {
                    StatusPill(
                        text = stringResource(R.string.kumi_line_out_badge),
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                val measuredOhms = jackAuto?.lastImpedance?.let { listOfNotNull(it.leftOhms, it.rightOhms).minOrNull() }
                if (measuredOhms != null && jackAuto.tier != ImpedanceTier.Unknown) {
                    StatusPill(
                        text = stringResource(R.string.kumi_impedance_ohm, measuredOhms),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (audio != null) {
                    StatusPill(
                        text = stringResource(jackName(audio.jack)),
                        containerColor = if (audio.jack == Jack.Empty) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = if (audio.jack == Jack.Empty) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        },
    ) {
        if (uacSleeping && stream == null) {
            Note(stringResource(R.string.kumi_audio_unplugged_hint))
        }
        LiveVuMeter(liveMeters = liveMeters, streaming = stream != null, showCounters = false)
        if (lufsPill != null) {
            Text(
                lufsPill,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (audio != null && audio.hostMuted) {
            StatusPill(
                stringResource(R.string.kumi_muted),
                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
        val faults = audio?.counters?.dacFaults ?: 0L
        if (faults > dismissedDacFaults) {
            DismissibleErrorBanner(
                message = stringResource(R.string.kumi_audio_dac_glitch),
                onDismiss = onDismissDacFault,
            )
        }
    }
}

@Composable
fun EqQuickCard(
    state: KumiState,
    math: EqMath,
    curveHeight: Int,
    liveSpectrum: StateFlow<AudioSpectrum?>? = null,
    compact: Boolean = false,
    editKeyHint: String = "E",
    onSelect: (Int?) -> Unit,
    onEdit: (Int) -> Unit,
) {
    val active = state.audio?.eqActive
    SectionCard(
        title = stringResource(R.string.eq_title),
        compact = compact,
        trailing = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.clip(CircleShape).clickable { onEdit(active ?: 0) },
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(stringResource(R.string.action_edit), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    KeycapBadge(editKeyHint)
                }
            }
        },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val pills = listOf(null to stringResource(R.string.kumi_eq_off)) + (0 until EqProfile.SLOTS).map { slot ->
                val filled = state.eqSlots.getOrNull(slot) != null
                val shortName = stringResource(R.string.kumi_eq_slot_short, slot + 1)
                slot to if (filled) shortName else "+ $shortName"
            }
            pills.forEach { (slot, label) ->
                val selected = active == slot
                val filled = slot == null || state.eqSlots.getOrNull(slot) != null
                Surface(
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(if (compact) 26.dp else 30.dp)
                        .clip(CircleShape)
                        .clickable { if (slot == null || filled) onSelect(slot) else onEdit(slot) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        val shown = active?.let { state.eqSlots.getOrNull(it) }
        ResponseCurve(
            profile = shown ?: EqProfile.FLAT,
            math = math,
            modifier = Modifier.fillMaxWidth().height(curveHeight.dp),
            liveSpectrum = liveSpectrum,
            eqBase = state.eqBase,
            toneEq = state.toneEq,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundEffectsCard(
    dsp: DspSettings?,
    dspExtras: DspExtras?,
    xfeedKeyHint: String,
    loudKeyHint: String,
    limitKeyHint: String,
    autoLevelKeyHint: String,
    onChange: (DspSettings) -> Unit,
    onExtras: (DspExtras) -> Unit,
) {
    SectionCard(
        title = stringResource(R.string.kumi_dsp_title),
        compact = true,
        trailing = if (dsp != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    KeycapBadge(xfeedKeyHint)
                    Text(
                        stringResource(R.string.kumi_tile_crossfeed),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else null,
    ) {
        if (dsp == null) {
            Note(stringResource(R.string.value_unavailable))
            return@SectionCard
        }
        val segColors = SegmentedButtonDefaults.colors(
            activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
            activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            activeBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.48f),
            inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            CrossfeedMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = dsp.crossfeed == mode,
                    onClick = { if (dsp.crossfeed != mode) onChange(dsp.copy(crossfeed = mode)) },
                    shape = SegmentedButtonDefaults.itemShape(index, CrossfeedMode.entries.size),
                    colors = segColors,
                    icon = {},
                ) {
                    Text(stringResource(crossfeedShortName(mode)), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactEffectToggleChip(
                label = stringResource(R.string.kumi_loudness),
                keyHint = loudKeyHint,
                active = dsp.loudness,
                onClick = { onChange(dsp.copy(loudness = !dsp.loudness)) },
                modifier = Modifier.weight(1f),
            )
            CompactEffectToggleChip(
                label = stringResource(R.string.kumi_limiter),
                keyHint = limitKeyHint,
                active = dsp.limiter,
                onClick = { onChange(dsp.copy(limiter = !dsp.limiter)) },
                modifier = Modifier.weight(1f),
            )
            if (dspExtras != null) {
                CompactEffectToggleChip(
                    label = stringResource(R.string.kumi_auto_level),
                    keyHint = autoLevelKeyHint,
                    active = dspExtras.autoLevel,
                    onClick = { onExtras(dspExtras.copy(autoLevel = !dspExtras.autoLevel)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (dspExtras != null && dspExtras.autoLevel) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(-18, -16, -14).forEach { target ->
                    val selected = dspExtras.autoLevelTargetLufs == target
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(26.dp)
                            .clip(CircleShape)
                            .clickable { onExtras(dspExtras.copy(autoLevelTargetLufs = target)) },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(R.string.kumi_auto_level_target, target),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactEffectToggleChip(
    label: String,
    keyHint: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (active) stringResource(R.string.value_on).replaceFirstChar { it.uppercase() } else stringResource(R.string.kumi_crossfeed_off),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
                KeycapBadge(keyHint, emphasized = active)
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeadphoneOutputCard(
    output: OutputSettings?,
    extras: DacExtras?,
    mic: MicSettings?,
    oversamplingActive: Boolean,
    powerKeyHint: String,
    lineOutKeyHint: String,
    filterKeyHint: String,
    onOutput: (OutputSettings) -> Unit,
    onExtras: (DacExtras) -> Unit,
    onMic: (MicSettings) -> Unit,
) {
    SectionCard(stringResource(R.string.kumi_dac_title)) {
        if (extras != null) {
            val effectiveClassH = if (extras.lineOut) ClassHMode.FixedHv else extras.classH
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KeycapBadge(powerKeyHint)
                Text(stringResource(R.string.kumi_class_h_label), style = MaterialTheme.typography.labelLarge)
            }
            val classHColors = SegmentedButtonDefaults.colors(
                activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                activeBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.48f),
                inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ClassHMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = effectiveClassH == mode,
                        enabled = !extras.lineOut,
                        onClick = { if (extras.classH != mode) onExtras(extras.copy(classH = mode)) },
                        shape = SegmentedButtonDefaults.itemShape(index, ClassHMode.entries.size),
                        colors = classHColors,
                        icon = {},
                    ) {
                        Text(stringResource(classHName(mode)), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            ToggleRow(
                title = stringResource(R.string.kumi_line_out),
                subtitle = stringResource(R.string.kumi_line_out_text),
                checked = extras.lineOut,
                onCheckedChange = { onExtras(extras.copy(lineOut = it)) },
                keyHint = lineOutKeyHint,
            )
        }
        if (output != null) {
            var open by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                OutlinedTextField(
                    value = stringResource(filterTitle(output.filter.stock())),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.sound_filter)) },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            KeycapBadge(filterKeyHint)
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = open)
                        }
                    },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true).fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    OutputFilter.entries.forEach { filter ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(stringResource(filterTitle(filter.stock())))
                                    Text(
                                        stringResource(filterText(filter.stock())),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                open = false
                                if (filter != output.filter) onOutput(output.copy(filter = filter))
                            },
                        )
                    }
                }
            }
            if (oversamplingActive) {
                Note(stringResource(R.string.kumi_os_filter_note))
            }
            CentiDbSlider(
                stringResource(R.string.kumi_volume_limit),
                output.volumeLimitCentiDb,
                KumiLimits.OUTPUT_MIN_VOLUME_LIMIT_CENTI_DB,
                0,
                50,
            ) { onOutput(output.copy(volumeLimitCentiDb = it)) }
        }
        if (mic != null) {
            HorizontalDivider()
            CentiDbSlider(stringResource(R.string.sound_mic), mic.gainCentiDb, 0, KumiLimits.MIC_MAX_GAIN_CENTI_DB, 50) { onMic(MicSettings(it)) }
        }
    }
}

@Composable
private fun AdvancedSoundCard(
    dsp: DspSettings?,
    dspExtras: DspExtras?,
    output: OutputSettings?,
    extras: DacExtras?,
    dsd: Boolean,
    onDsp: (DspSettings) -> Unit,
    onDspExtras: (DspExtras) -> Unit,
    onOutput: (OutputSettings) -> Unit,
    onExtras: (DacExtras) -> Unit,
) {
    ExpandableSection(
        title = stringResource(R.string.kumi_advanced_sound_title),
        subtitle = stringResource(R.string.kumi_advanced_sound_summary),
    ) {
        if (dspExtras != null) {
            FrequencyChoiceRow(
                label = stringResource(R.string.kumi_subsonic_title),
                selectedHz = dspExtras.subsonicHz,
                options = listOf(0, 15, 20, 30, 40),
                onSelect = { onDspExtras(dspExtras.copy(subsonicHz = it)) },
            )
            FrequencyChoiceRow(
                label = stringResource(R.string.kumi_mono_bass_title),
                selectedHz = dspExtras.monoBassHz,
                options = listOf(0, 80, 120, 150, 200),
                onSelect = { onDspExtras(dspExtras.copy(monoBassHz = it)) },
            )
        }
        if (output != null) {
            CentiDbSlider(
                stringResource(R.string.kumi_balance),
                output.balanceCentiDb,
                -KumiLimits.OUTPUT_MAX_BALANCE_CENTI_DB,
                KumiLimits.OUTPUT_MAX_BALANCE_CENTI_DB,
                50,
            ) { onOutput(output.copy(balanceCentiDb = it)) }
        }
        if (dsp != null) {
            ToggleRow(
                title = stringResource(R.string.kumi_mono),
                subtitle = stringResource(R.string.kumi_mono_text),
                checked = dsp.mono,
                onCheckedChange = { onDsp(dsp.copy(mono = it)) },
            )
            ToggleRow(
                title = stringResource(R.string.kumi_swap_channels),
                subtitle = stringResource(R.string.kumi_swap_channels_text),
                checked = dsp.swapChannels,
                onCheckedChange = { onDsp(dsp.copy(swapChannels = it)) },
            )
            ToggleRow(
                title = stringResource(R.string.kumi_invert_phase),
                subtitle = stringResource(R.string.kumi_invert_phase_text),
                checked = dsp.invertPhase,
                onCheckedChange = { onDsp(dsp.copy(invertPhase = it)) },
            )
        }
        if (output != null && dsd) {
            ToggleRow(
                title = stringResource(R.string.kumi_dsd_direct),
                subtitle = stringResource(R.string.kumi_dsd_direct_text),
                checked = output.dsdDirect,
                onCheckedChange = { onOutput(output.copy(dsdDirect = it)) },
            )
        }
        if (extras != null) {
            ToggleRow(
                title = stringResource(R.string.kumi_hpf),
                subtitle = stringResource(R.string.kumi_hpf_text),
                checked = extras.highPassFilter,
                onCheckedChange = { onExtras(extras.copy(highPassFilter = it)) },
            )
            ToggleRow(
                title = stringResource(R.string.kumi_de_emphasis),
                subtitle = stringResource(R.string.kumi_de_emphasis_text),
                checked = extras.deEmphasis,
                onCheckedChange = { onExtras(extras.copy(deEmphasis = it)) },
            )
        }
    }
}

@Composable
private fun FrequencyChoiceRow(
    label: String,
    selectedHz: Int,
    options: List<Int>,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            options.forEach { hz ->
                val selected = selectedHz == hz
                Surface(
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(CircleShape)
                        .clickable { onSelect(hz) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (hz == 0) stringResource(R.string.kumi_crossfeed_off) else stringResource(R.string.kumi_hz_value, hz),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PowerSleepCard(
    extras: DacExtras?,
    onExtras: (DacExtras) -> Unit,
) {
    if (extras == null) return
    SectionCard(stringResource(R.string.kumi_power_sleep_title)) {
        ToggleRow(
            title = stringResource(R.string.kumi_stay_awake),
            subtitle = stringResource(R.string.kumi_stay_awake_text),
            checked = extras.stayAwakeWhileActive,
            onCheckedChange = { onExtras(extras.copy(stayAwakeWhileActive = it)) },
        )
        ToggleRow(
            title = stringResource(R.string.kumi_auto_uac),
            subtitle = stringResource(R.string.kumi_auto_uac_text),
            checked = extras.autoUacOnJack,
            onCheckedChange = { onExtras(extras.copy(autoUacOnJack = it)) },
        )
    }
}

@Composable
private fun HeadphoneCheckCard(
    impedance: ImpedanceReport?,
    measuring: Boolean,
    streaming: Boolean,
    tonePlaying: Boolean,
    jackEmpty: Boolean,
    measureKeyHint: String,
    leftKeyHint: String,
    rightKeyHint: String,
    bothKeyHint: String,
    phaseKeyHint: String,
    onMeasure: () -> Unit,
    onTone: (TestToneRequest) -> Unit,
) {
    SectionCard(
        title = stringResource(R.string.kumi_hp_diag_title),
    ) {
        if (jackEmpty) {
            Note(stringResource(R.string.kumi_tools_unplugged_hint))
        }
        if (measuring) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (impedance != null) {
            Text(impedanceSummary(impedance), style = MaterialTheme.typography.titleLarge)
            if (impedance.leftAcOhms != null || impedance.rightAcOhms != null) {
                Note(impedanceAcSummary(impedance))
            }
            impedanceAdvice(impedance)?.let { Note(stringResource(it)) }
        } else {
            Note(stringResource(R.string.kumi_impedance_hint))
        }
        FilledTonalButton(
            onClick = onMeasure,
            enabled = !measuring && !streaming && !tonePlaying,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeycapBadge(measureKeyHint)
                Text(stringResource(if (measuring) R.string.kumi_tile_impedance_busy else R.string.kumi_impedance_measure))
            }
        }
        HorizontalDivider()
        Text(stringResource(R.string.kumi_test_tone_title), style = MaterialTheme.typography.titleSmall)
        Note(stringResource(R.string.kumi_test_tone_hint))
        val tones = listOf(
            Triple(leftKeyHint, R.string.kumi_dev_bench_left, TestToneRequest(AudioChannel.Left, 1_000, 1_500, false)),
            Triple(rightKeyHint, R.string.kumi_dev_bench_right, TestToneRequest(AudioChannel.Right, 1_000, 1_500, false)),
            Triple(bothKeyHint, R.string.kumi_dev_bench_both, TestToneRequest(AudioChannel.Both, 1_000, 1_500, false)),
            Triple(phaseKeyHint, R.string.kumi_test_phase, TestToneRequest(AudioChannel.Both, 1_000, 1_500, true)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tones.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { (key, labelRes, req) ->
                        OutlinedButton(
                            onClick = { onTone(req) },
                            enabled = !streaming && !measuring,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                KeycapBadge(key)
                                Text(stringResource(labelRes), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (tonePlaying) {
            FilledTonalButton(
                onClick = { onTone(TestToneRequest(AudioChannel.Both, 0, 0, false)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.kumi_dev_bench_stop))
            }
        }
    }
}

@Composable
fun streamTitle(kind: StreamKind, rate: Int, bits: Int): String {
    val khz = if (rate % 1000 == 0) (rate / 1000).toString() else "%.1f".format(rate / 1000.0)
    return when (kind) {
        StreamKind.Pcm -> stringResource(R.string.kumi_stream_pcm, khz, bits)
        StreamKind.Dop -> stringResource(R.string.kumi_stream_dop, dsdName(if (rate >= 1_000_000) rate else rate * 16))
        StreamKind.NativeDsd -> stringResource(R.string.kumi_stream_dsd, dsdName(if (rate >= 1_000_000) rate else rate * 32))
        StreamKind.Unknown -> stringResource(R.string.kumi_stream_unknown, khz)
    }
}

private fun dsdName(bitRate: Int): String {
    val base = if (bitRate % 48_000 == 0 && bitRate % 44_100 != 0) 48_000 else 44_100
    return "DSD" + (bitRate / base).coerceAtLeast(1).toString()
}

fun jackName(jack: Jack): Int = when (jack) {
    Jack.Empty -> R.string.kumi_jack_empty
    Jack.Headphones -> R.string.kumi_jack_headphones
    Jack.Headset -> R.string.kumi_jack_headset
    Jack.Unknown -> R.string.kumi_jack_unknown
}

fun jackShortName(jack: Jack): Int = when (jack) {
    Jack.Empty -> R.string.kumi_jack_short_empty
    Jack.Headphones -> R.string.kumi_jack_short_headphones
    Jack.Headset -> R.string.kumi_jack_short_headset
    Jack.Unknown -> R.string.kumi_jack_short_unknown
}

fun crossfeedShortName(mode: CrossfeedMode): Int = when (mode) {
    CrossfeedMode.Off -> R.string.kumi_crossfeed_off
    CrossfeedMode.Subtle -> R.string.kumi_crossfeed_subtle
    CrossfeedMode.Natural -> R.string.kumi_crossfeed_natural
    CrossfeedMode.Strong -> R.string.kumi_crossfeed_strong
}

fun classHName(mode: ClassHMode): Int = when (mode) {
    ClassHMode.AdaptiveHv -> R.string.kumi_class_h_adaptive
    ClassHMode.LowPowerLv -> R.string.kumi_class_h_low_power
    ClassHMode.FixedHv -> R.string.kumi_class_h_fixed
}

@Composable
fun impedanceSummary(report: ImpedanceReport): String {
    val left = report.leftOhms?.let { stringResource(R.string.kumi_impedance_ohm, it) } ?: stringResource(R.string.kumi_impedance_open)
    val right = report.rightOhms?.let { stringResource(R.string.kumi_impedance_ohm, it) } ?: stringResource(R.string.kumi_impedance_open)
    return stringResource(R.string.kumi_impedance_result, left, right)
}

@Composable
fun impedanceAcSummary(report: ImpedanceReport): String {
    val left = report.leftAcOhms?.let { stringResource(R.string.kumi_impedance_ohm, it) } ?: stringResource(R.string.kumi_impedance_open)
    val right = report.rightAcOhms?.let { stringResource(R.string.kumi_impedance_ohm, it) } ?: stringResource(R.string.kumi_impedance_open)
    return stringResource(R.string.kumi_impedance_ac_result, left, right)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HardwareVolumeCard(
    volume: HwVolumeSettings,
    autoStatus: JackAutoStatus?,
    output: OutputSettings?,
    lineOut: Boolean,
    dsdStream: Boolean,
    onChange: (HwVolumeSettings) -> Unit,
) {
    val dsdBypass = dsdStream && output?.dsdDirect == true
    val bypassed = lineOut || dsdBypass
    val effectiveLimit = autoStatus?.effectiveLimitCentiDb ?: output?.volumeLimitCentiDb ?: 0
    val liveVol = (autoStatus?.effectiveHwVolumeCentiDb ?: volume.hwVolumeCentiDb)
        .coerceIn(KumiLimits.HW_VOLUME_MIN_CENTI_DB, effectiveLimit)
    var dragging by remember { mutableStateOf(false) }
    var sliderVol by remember { mutableFloatStateOf(liveVol.toFloat()) }
    if (!dragging && sliderVol.roundToInt() != liveVol) sliderVol = liveVol.toFloat()
    val shownVol = sliderVol.roundToInt().coerceIn(KumiLimits.HW_VOLUME_MIN_CENTI_DB, effectiveLimit)
    val stepIndex = ((shownVol - KumiLimits.HW_VOLUME_MIN_CENTI_DB) / KumiLimits.HW_VOLUME_STEP_CENTI_DB).coerceIn(0, 120)

    fun commit(nextVol: Int) {
        val clamped = ((nextVol.toDouble() / KumiLimits.HW_VOLUME_STEP_CENTI_DB).roundToInt() * KumiLimits.HW_VOLUME_STEP_CENTI_DB)
            .coerceIn(KumiLimits.HW_VOLUME_MIN_CENTI_DB, effectiveLimit)
        val tierIdx = when (autoStatus?.tier) {
            ImpedanceTier.Low -> 0
            ImpedanceTier.Mid -> 1
            ImpedanceTier.High -> 2
            else -> -1
        }
        val tiers = if (volume.rememberPerTier && tierIdx in 0..2) {
            volume.tierVolumeCentiDb.mapIndexed { i, v -> if (i == tierIdx) clamped else v }
        } else {
            volume.tierVolumeCentiDb
        }
        onChange(volume.copy(hwVolumeCentiDb = clamped, tierVolumeCentiDb = tiers))
    }

    SectionCard(
        title = stringResource(R.string.kumi_hw_vol_title),
        compact = true,
        trailing = {
            if (bypassed) {
                StatusPill(
                    text = stringResource(if (lineOut) R.string.kumi_hw_vol_bypass_line_out else R.string.kumi_hw_vol_bypass_dsd),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            } else {
                StatusPill(
                    text = stringResource(R.string.kumi_hw_vol_step_readout, shownVol / 100.0, stepIndex),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
    ) {
        val stepText = "%.1f".format(volume.stepCentiDb / 100.0)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (bypassed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .height(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !bypassed) { commit(liveVol - volume.stepCentiDb) },
            ) {
                Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text("−$stepText", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            Slider(
                value = sliderVol.coerceIn(KumiLimits.HW_VOLUME_MIN_CENTI_DB.toFloat(), effectiveLimit.toFloat()),
                onValueChange = {
                    dragging = true
                    val snapped = ((it / KumiLimits.HW_VOLUME_STEP_CENTI_DB).roundToInt() * KumiLimits.HW_VOLUME_STEP_CENTI_DB)
                        .coerceIn(KumiLimits.HW_VOLUME_MIN_CENTI_DB, effectiveLimit)
                    sliderVol = snapped.toFloat()
                },
                onValueChangeFinished = {
                    dragging = false
                    commit(sliderVol.roundToInt())
                },
                enabled = !bypassed,
                valueRange = KumiLimits.HW_VOLUME_MIN_CENTI_DB.toFloat()..effectiveLimit.toFloat().coerceAtLeast(KumiLimits.HW_VOLUME_MIN_CENTI_DB.toFloat() + 50f),
                modifier = Modifier.weight(1f).height(24.dp),
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (bypassed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .height(28.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !bypassed) { commit(liveVol + volume.stepCentiDb) },
            ) {
                Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text("+$stepText", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (effectiveLimit < 0 && !bypassed) {
            Note(stringResource(R.string.kumi_hw_vol_cap_note, effectiveLimit / 100.0))
        }
        ToggleRow(
            title = stringResource(R.string.kumi_hw_vol_per_tier),
            subtitle = stringResource(R.string.kumi_hw_vol_per_tier_text),
            checked = volume.rememberPerTier,
            onCheckedChange = { onChange(volume.copy(rememberPerTier = it)) },
        )
        ToggleRow(
            title = stringResource(R.string.kumi_hw_vol_intercept),
            subtitle = stringResource(R.string.kumi_hw_vol_intercept_text),
            checked = volume.interceptConsumerVolume,
            onCheckedChange = { onChange(volume.copy(interceptConsumerVolume = it)) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundEngineCard(
    engine: SoundEngineSettings,
    onChange: (SoundEngineSettings) -> Unit,
) {
    val segColors = SegmentedButtonDefaults.colors(
        activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
        activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        activeBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.48f),
        inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        inactiveBorderColor = MaterialTheme.colorScheme.outlineVariant,
    )
    SectionCard(title = stringResource(R.string.kumi_engine_title), compact = true) {
        var dcOpen by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = dcOpen, onExpandedChange = { dcOpen = it }) {
            OutlinedTextField(
                value = stringResource(dcPhaseName(engine.dcPhase)),
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.kumi_dc_phase_label)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dcOpen) },
                modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, true).fillMaxWidth(),
            )
            ExposedDropdownMenu(
                expanded = dcOpen,
                onDismissRequest = { dcOpen = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                DcPhaseMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(stringResource(dcPhaseName(mode))) },
                        onClick = {
                            dcOpen = false
                            if (engine.dcPhase != mode) onChange(engine.copy(dcPhase = mode))
                        },
                    )
                }
            }
        }
        Text(stringResource(R.string.kumi_vinyl_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            VinylMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = engine.vinyl == mode,
                    onClick = { if (engine.vinyl != mode) onChange(engine.copy(vinyl = mode)) },
                    shape = SegmentedButtonDefaults.itemShape(index, VinylMode.entries.size),
                    colors = segColors,
                    icon = {},
                ) {
                    Text(stringResource(vinylName(mode)), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (engine.vinyl != VinylMode.Off) {
            ToggleRow(
                title = stringResource(R.string.kumi_vinyl_arm),
                subtitle = stringResource(R.string.kumi_vinyl_arm_text),
                checked = engine.vinylArmResonance,
                onCheckedChange = { onChange(engine.copy(vinylArmResonance = it)) },
            )
        }
        ToggleRow(
            title = stringResource(R.string.kumi_dsee_title),
            subtitle = stringResource(R.string.kumi_dsee_text),
            checked = engine.dsee,
            onCheckedChange = { onChange(engine.copy(dsee = it)) },
        )
        Text(stringResource(R.string.kumi_os_label), style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            OversamplingMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = engine.oversampling == mode,
                    onClick = { if (engine.oversampling != mode) onChange(engine.copy(oversampling = mode)) },
                    shape = SegmentedButtonDefaults.itemShape(index, OversamplingMode.entries.size),
                    colors = segColors,
                    icon = {},
                ) {
                    Text(stringResource(oversamplingName(mode)), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Note(stringResource(R.string.kumi_os_note))
    }
}

@Composable
private fun JackAutoCard(
    settings: JackSettings,
    autoStatus: JackAutoStatus?,
    onChange: (JackSettings) -> Unit,
) {
    SectionCard(title = stringResource(R.string.kumi_jack_auto_title)) {
        val measuredOhms = autoStatus?.lastImpedance?.let { listOfNotNull(it.leftOhms, it.rightOhms).minOrNull() }
        if (measuredOhms != null && autoStatus.tier != ImpedanceTier.Unknown) {
            StatusPill(
                text = stringResource(
                    R.string.kumi_jack_auto_summary,
                    measuredOhms,
                    stringResource(impedanceTierName(autoStatus.tier)),
                    stringResource(classHName(autoStatus.effectiveClassH)),
                ),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        ToggleRow(
            title = stringResource(R.string.kumi_jack_auto_pause),
            subtitle = stringResource(R.string.kumi_jack_auto_pause_text),
            checked = settings.autoPauseOnUnplug,
            onCheckedChange = { onChange(settings.copy(autoPauseOnUnplug = it)) },
        )
        ToggleRow(
            title = stringResource(R.string.kumi_jack_auto_imp),
            subtitle = stringResource(R.string.kumi_jack_auto_imp_text),
            checked = settings.autoImpedance,
            onCheckedChange = { onChange(settings.copy(autoImpedance = it)) },
        )
        if (settings.autoImpedance) {
            ToggleRow(
                title = stringResource(R.string.kumi_jack_auto_gain),
                subtitle = stringResource(R.string.kumi_jack_auto_gain_text),
                checked = settings.autoGain,
                onCheckedChange = { onChange(settings.copy(autoGain = it)) },
            )
            ToggleRow(
                title = stringResource(R.string.kumi_jack_auto_eq),
                subtitle = stringResource(R.string.kumi_jack_auto_eq_text),
                checked = settings.autoEq,
                onCheckedChange = { onChange(settings.copy(autoEq = it)) },
            )
            if (settings.autoEq) {
                val tierLabels = listOf(
                    R.string.kumi_jack_tier_low,
                    R.string.kumi_jack_tier_mid,
                    R.string.kumi_jack_tier_high,
                )
                tierLabels.forEachIndexed { tierIdx, labelRes ->
                    val currentSlot = settings.tierEqSlots.getOrNull(tierIdx)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1.3f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        (listOf<Int?>(null) + (0 until EqProfile.SLOTS).toList()).forEach { slot ->
                            val selected = currentSlot == slot
                            Surface(
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = CircleShape,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        val nextSlots = settings.tierEqSlots.mapIndexed { i, s -> if (i == tierIdx) slot else s }
                                        onChange(settings.copy(tierEqSlots = nextSlots))
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        if (slot == null) stringResource(R.string.kumi_eq_off) else "${slot + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun dcPhaseName(mode: DcPhaseMode): Int = when (mode) {
    DcPhaseMode.Off -> R.string.kumi_dc_phase_off
    DcPhaseMode.TypeALow -> R.string.kumi_dc_phase_a_low
    DcPhaseMode.TypeAStd -> R.string.kumi_dc_phase_a_std
    DcPhaseMode.TypeAHigh -> R.string.kumi_dc_phase_a_high
    DcPhaseMode.TypeBLow -> R.string.kumi_dc_phase_b_low
    DcPhaseMode.TypeBStd -> R.string.kumi_dc_phase_b_std
    DcPhaseMode.TypeBHigh -> R.string.kumi_dc_phase_b_high
}

fun vinylName(mode: VinylMode): Int = when (mode) {
    VinylMode.Off -> R.string.kumi_crossfeed_off
    VinylMode.Standard -> R.string.kumi_vinyl_std
    VinylMode.Warm -> R.string.kumi_vinyl_warm
}

fun oversamplingName(mode: OversamplingMode): Int = when (mode) {
    OversamplingMode.Off -> R.string.kumi_crossfeed_off
    OversamplingMode.X2Soft -> R.string.kumi_os_2x_soft
    OversamplingMode.X4Soft -> R.string.kumi_os_4x_soft
    OversamplingMode.X4Sharp -> R.string.kumi_os_4x_sharp
}

fun impedanceTierName(tier: ImpedanceTier): Int = when (tier) {
    ImpedanceTier.Low -> R.string.kumi_jack_tier_low
    ImpedanceTier.Mid -> R.string.kumi_jack_tier_mid
    ImpedanceTier.High -> R.string.kumi_jack_tier_high
    ImpedanceTier.Unknown -> R.string.kumi_jack_unknown
}

fun impedanceAdvice(report: ImpedanceReport): Int? {
    val ohms = listOfNotNull(report.leftOhms, report.rightOhms).maxOrNull() ?: return null
    return when {
        ohms <= 32 -> R.string.kumi_impedance_rec_iem
        ohms <= 150 -> R.string.kumi_impedance_rec_mid
        else -> R.string.kumi_impedance_rec_high
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SoundPresetsCard(
    state: KumiState,
    customPresets: List<CustomSoundPreset>,
    onToggleDirect: () -> Unit,
    onApplyPreset: (SoundPresetConfig) -> Unit,
    onSaveClick: () -> Unit,
    onManageCustom: (CustomSoundPreset) -> Unit,
) {
    val matchedCustom = customPresets.firstOrNull { it.config.matches(state) }
    val matchedBuiltin = if (matchedCustom == null) {
        KumiSoundPresets.BUILTIN.firstOrNull { it.config.matches(state) }
    } else {
        null
    }
    val isMatched = matchedCustom != null || matchedBuiltin != null
    val subtitle = when {
        matchedBuiltin?.id == BuiltinSoundPresetId.DIRECT && state.directRestore != null ->
            stringResource(R.string.kumi_sound_preset_desc_direct_restore)
        matchedBuiltin != null -> stringResource(builtinSoundPresetDesc(matchedBuiltin.id))
        matchedCustom != null -> {
            val sum = soundPresetSummary(matchedCustom.config)
            val hint = stringResource(R.string.kumi_sound_preset_desc_custom_hint)
            if (sum.isNotEmpty()) "$sum\n$hint" else hint
        }
        customPresets.isNotEmpty() -> stringResource(R.string.kumi_sound_preset_desc_custom_hint)
        else -> stringResource(R.string.kumi_sound_preset_desc_safety)
    }

    SectionCard(
        title = stringResource(R.string.kumi_sound_presets_title),
        compact = true,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!isMatched) {
                    StatusPill(
                        text = stringResource(R.string.kumi_sound_preset_custom_badge),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .height(26.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSaveClick),
                ) {
                    Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.kumi_sound_preset_save_btn),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KumiSoundPresets.BUILTIN.forEach { preset ->
                val selected = matchedBuiltin?.id == preset.id
                SoundPresetChip(
                    label = stringResource(builtinSoundPresetName(preset.id)),
                    selected = selected,
                    onClick = {
                        if (preset.id == BuiltinSoundPresetId.DIRECT) onToggleDirect()
                        else onApplyPreset(preset.config)
                    },
                )
            }
            if (customPresets.isNotEmpty()) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                customPresets.forEach { custom ->
                    val selected = matchedCustom?.id == custom.id
                    SoundPresetChip(
                        label = custom.name,
                        selected = selected,
                        onClick = { onApplyPreset(custom.config) },
                        onLongClick = { onManageCustom(custom) },
                    )
                }
            }
        }
        Note(subtitle)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SoundPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = CircleShape,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SaveSoundPresetDialog(
    customPresets: List<CustomSoundPreset>,
    snapshot: SoundPresetConfig,
    onSave: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val slotCount = minOf(customPresets.size + 1, CustomSoundPreset.MAX_SLOTS)
    val firstEmpty = if (customPresets.size < CustomSoundPreset.MAX_SLOTS) customPresets.size else 0
    var selectedSlot by remember { mutableIntStateOf(firstEmpty) }
    val defaultNames = List(CustomSoundPreset.MAX_SLOTS) { i ->
        stringResource(R.string.kumi_sound_preset_default_name, i + 1)
    }
    var nameText by remember {
        mutableStateOf(customPresets.getOrNull(firstEmpty)?.name ?: defaultNames[firstEmpty])
    }
    val summary = soundPresetSummary(snapshot)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.kumi_sound_preset_save_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (slot in 0 until slotCount) {
                        val existing = customPresets.getOrNull(slot)
                        val isSelected = selectedSlot == slot
                        val slotTitle = stringResource(R.string.kumi_sound_preset_slot_label, slot + 1)
                        val slotValue = existing?.name ?: stringResource(R.string.kumi_sound_preset_slot_empty)
                        Surface(
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    selectedSlot = slot
                                    nameText = existing?.name ?: defaultNames[slot]
                                },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(slotTitle, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    slotValue,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it.take(CustomSoundPreset.MAX_NAME_LEN) },
                    label = { Text(stringResource(R.string.kumi_sound_preset_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (summary.isNotEmpty()) {
                    Note(summary)
                }
                DialogFooterActions(
                    confirmEnabled = nameText.trim().isNotEmpty(),
                    onDismiss = onDismiss,
                    onConfirm = { onSave(nameText.trim(), customPresets.getOrNull(selectedSlot)?.id) },
                )
            }
        }
    }
}

@Composable
private fun ManageSoundPresetDialog(
    preset: CustomSoundPreset,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var nameText by remember(preset.id) { mutableStateOf(preset.name) }
    val savedSummary = soundPresetSummary(preset.config)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.kumi_sound_preset_manage_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it.take(CustomSoundPreset.MAX_NAME_LEN) },
                    label = { Text(stringResource(R.string.kumi_sound_preset_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (savedSummary.isNotEmpty()) {
                    Note(savedSummary)
                }
                DialogFooterActions(
                    confirmEnabled = nameText.trim().isNotEmpty(),
                    onDismiss = onDismiss,
                    onConfirm = { onRename(nameText.trim()) },
                    leadingAction = {
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onDelete)
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.kumi_sound_preset_delete),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DialogFooterActions(
    confirmEnabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    leadingAction: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (leadingAction != null) Arrangement.SpaceBetween else Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingAction?.invoke()
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Box(
                Modifier
                    .clip(CircleShape)
                    .clickable(enabled = confirmEnabled, onClick = onConfirm)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.kumi_sound_preset_save_btn),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (confirmEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun soundPresetSummary(config: SoundPresetConfig): String {
    val parts = buildList {
        if (config.oversampling != OversamplingMode.Off) add(stringResource(oversamplingName(config.oversampling)))
        if (config.dcPhase != DcPhaseMode.Off) add(stringResource(dcPhaseName(config.dcPhase)))
        if (config.vinyl != VinylMode.Off) add(stringResource(R.string.kumi_vinyl_label))
        if (config.dsee) add("DSEE")
        if (config.crossfeed != CrossfeedMode.Off) add(stringResource(R.string.kumi_tile_crossfeed))
        if (config.loudness) add(stringResource(R.string.kumi_loudness))
        if (config.autoLevel) add(stringResource(R.string.kumi_auto_level))
        if (config.limiter) add(stringResource(R.string.kumi_limiter))
        if (config.oversampling == OversamplingMode.Off && config.filter != null) add(stringResource(filterTitle(config.filter.stock())))
    }
    return parts.joinToString(" · ")
}

private fun builtinSoundPresetName(id: BuiltinSoundPresetId): Int = when (id) {
    BuiltinSoundPresetId.DIRECT -> R.string.kumi_sound_preset_direct
    BuiltinSoundPresetId.HIFI_NOS -> R.string.kumi_sound_preset_hifi_nos
    BuiltinSoundPresetId.WALKMAN -> R.string.kumi_sound_preset_walkman
    BuiltinSoundPresetId.COMMUTE -> R.string.kumi_sound_preset_commute
}

private fun builtinSoundPresetDesc(id: BuiltinSoundPresetId): Int = when (id) {
    BuiltinSoundPresetId.DIRECT -> R.string.kumi_sound_preset_desc_direct
    BuiltinSoundPresetId.HIFI_NOS -> R.string.kumi_sound_preset_desc_hifi_nos
    BuiltinSoundPresetId.WALKMAN -> R.string.kumi_sound_preset_desc_walkman
    BuiltinSoundPresetId.COMMUTE -> R.string.kumi_sound_preset_desc_commute
}
