// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.mindone.snapcase.R
import org.mindone.snapcase.kumi.AudioSpectrum
import org.mindone.snapcase.kumi.ClassHMode
import org.mindone.snapcase.kumi.CrossfeedMode
import org.mindone.snapcase.kumi.EqProfile
import org.mindone.snapcase.kumi.Jack
import org.mindone.snapcase.kumi.KumiLimits
import org.mindone.snapcase.kumi.KumiSession
import org.mindone.snapcase.kumi.StreamKind
import org.mindone.snapcase.media.NowPlayingController
import org.mindone.snapcase.media.NowPlayingMath
import org.mindone.snapcase.ui.theme.CaseAccent
import org.mindone.snapcase.ui.theme.SnapTheme

private val WalkmanSurface = Color(0xFF07090D)
private val WalkmanBorder = Color(0xFF181C24)

@Composable
fun KumiDapScreen(
    kumi: KumiSession,
    nowPlaying: NowPlayingController,
    rtaEnabled: Boolean,
    onToggleRta: () -> Unit,
    onOpenEq: (Int) -> Unit,
    onLineOutToggled: (Boolean) -> Unit,
    onBack: () -> Unit,
    caseAccent: CaseAccent = CaseAccent.YELLOW,
) {
    SnapTheme(amoledWalkman = true, caseAccent = caseAccent) {
        KumiDapContent(
            kumi = kumi,
            nowPlaying = nowPlaying,
            rtaEnabled = rtaEnabled,
            onToggleRta = onToggleRta,
            onOpenEq = onOpenEq,
            onLineOutToggled = onLineOutToggled,
            onBack = onBack,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KumiDapContent(
    kumi: KumiSession,
    nowPlaying: NowPlayingController,
    rtaEnabled: Boolean,
    onToggleRta: () -> Unit,
    onOpenEq: (Int) -> Unit,
    onLineOutToggled: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val state by kumi.state.collectAsStateWithLifecycle()
    val media by nowPlaying.state.collectAsStateWithLifecycle()
    var confirmLineOut by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(Unit) {
        nowPlaying.refresh()
    }
    DisposableEffect(context, nowPlaying) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                nowPlaying.refreshVolume()
            }
        }
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    LaunchedEffect(media.isPlaying, media.positionUpdatedAtMs) {
        nowMs = SystemClock.elapsedRealtime()
        while (media.isPlaying) {
            delay(500L)
            nowMs = SystemClock.elapsedRealtime()
            nowPlaying.refreshVolume()
        }
    }

    val audio = state.audio
    val stream = audio?.stream
    val activeEq = audio?.eqActive
    val dacExtras = state.dacExtras
    val dsp = state.dsp
    val connected = state.connected
    val isHiRes = stream != null && (stream.rateHz >= 88_200 || stream.bits >= 24 || stream.kind == StreamKind.Dop || stream.kind == StreamKind.NativeDsd)

    val cycleGain: () -> Unit = {
        dacExtras?.let { cur ->
            val next = when (cur.classH) {
                ClassHMode.LowPowerLv -> ClassHMode.AdaptiveHv
                ClassHMode.AdaptiveHv -> ClassHMode.FixedHv
                ClassHMode.FixedHv -> ClassHMode.LowPowerLv
            }
            kumi.setDacExtras(cur.copy(classH = next))
        }
    }
    val cycleCrossfeed: () -> Unit = {
        dsp?.let { cur ->
            val modes = CrossfeedMode.entries
            val next = modes[(modes.indexOf(cur.crossfeed) + 1) % modes.size]
            kumi.setDsp(cur.copy(crossfeed = next))
        }
    }
    val toggleLineOut: () -> Unit = {
        dacExtras?.let { cur ->
            if (cur.lineOut) {
                kumi.setDacExtras(cur.copy(lineOut = false)) {
                    if (!kumi.simulated) onLineOutToggled(false)
                }
            } else {
                confirmLineOut = true
            }
        }
    }
    val selectEqOrCycle: (Int?) -> Unit = { slot ->
        if (slot == null) {
            kumi.selectEq(null)
        } else if (state.eqSlots.getOrNull(slot) != null) {
            kumi.selectEq(slot)
        } else {
            onOpenEq(slot)
        }
    }

    val shPlay = stringResource(R.string.kumi_dap_key_play)
    val shTrack = stringResource(R.string.kumi_dap_key_track)
    val shVol = stringResource(R.string.kumi_dap_key_vol)
    val shEq = stringResource(R.string.eq_title)
    val shGain = stringResource(R.string.kumi_dap_gain)
    val shXfeed = stringResource(R.string.kumi_tile_crossfeed)
    val shLineOut = stringResource(R.string.kumi_dap_line_out)
    val shRta = stringResource(R.string.kumi_dap_rta)
    val shBack = stringResource(R.string.action_back)

    RegisterScreenKeys(
        key = listOf(connected, activeEq, state.eqSlots, dacExtras, dsp, rtaEnabled),
        shortcuts = listOf(
            "␣" to shPlay,
            "H/L" to shTrack,
            "J/K" to shVol,
            "V" to shRta,
            "E" to shEq,
            "0–4" to shEq,
            "G" to shGain,
            "X" to shXfeed,
            "O" to shLineOut,
            "⌫" to shBack,
        ),
    ) { code, repeat ->
        when (code) {
            KeyEvent.KEYCODE_SPACE -> if (!repeat) { nowPlaying.playPause(); true } else false
            KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_DPAD_LEFT -> if (!repeat) { nowPlaying.previous(); true } else false
            KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_DPAD_RIGHT -> if (!repeat) { nowPlaying.next(); true } else false
            KeyEvent.KEYCODE_J -> { nowPlaying.stepVolume(-1); true }
            KeyEvent.KEYCODE_K -> { nowPlaying.stepVolume(1); true }
            KeyEvent.KEYCODE_E -> if (!repeat && connected) { onOpenEq(activeEq ?: 0); true } else false
            KeyEvent.KEYCODE_0 -> if (!repeat && connected) { selectEqOrCycle(null); true } else false
            KeyEvent.KEYCODE_1 -> if (!repeat && connected) { selectEqOrCycle(0); true } else false
            KeyEvent.KEYCODE_2 -> if (!repeat && connected) { selectEqOrCycle(1); true } else false
            KeyEvent.KEYCODE_3 -> if (!repeat && connected) { selectEqOrCycle(2); true } else false
            KeyEvent.KEYCODE_4 -> if (!repeat && connected) { selectEqOrCycle(3); true } else false
            KeyEvent.KEYCODE_G -> if (!repeat && connected && dacExtras != null) { cycleGain(); true } else false
            KeyEvent.KEYCODE_X -> if (!repeat && connected && dsp != null) { cycleCrossfeed(); true } else false
            KeyEvent.KEYCODE_O -> if (!repeat && connected && dacExtras != null) { toggleLineOut(); true } else false
            KeyEvent.KEYCODE_V -> if (!repeat) { onToggleRta(); true } else false
            else -> false
        }
    }

    val elapsedMs = NowPlayingMath.interpolatedPositionMs(
        positionMs = media.positionMs,
        durationMs = media.durationMs,
        isPlaying = media.isPlaying,
        playbackSpeed = media.playbackSpeed,
        updatedAtMs = media.positionUpdatedAtMs,
        nowMs = nowMs,
    )
    val artBitmap = remember(media.art) { media.art?.asImageBitmap() }
    val scrollState = rememberScrollState()
    val accent = MaterialTheme.colorScheme.primary
    val accentDim = accent.copy(alpha = 0.88f)
    val onAccent = MaterialTheme.colorScheme.onPrimary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    painterResource(R.drawable.ic_back),
                    contentDescription = shBack,
                    tint = Color(0xFFE2E5EC),
                    modifier = Modifier.size(20.dp),
                )
            }
            if (isHiRes) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = accentDim.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, accentDim.copy(alpha = 0.75f)),
                ) {
                    Text(
                        text = "HR",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = if (stream != null) streamTitle(stream.kind, stream.rateHz, stream.bits) else stringResource(R.string.kumi_dap_idle_dac),
                style = MaterialTheme.typography.labelLarge,
                color = if (stream != null) Color(0xFFF0F2F6) else Color(0xFF7D8798),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (audio != null) {
                val jackConnected = audio.jack != Jack.Empty
                Surface(
                    shape = CircleShape,
                    color = if (jackConnected) accentDim.copy(alpha = 0.10f) else WalkmanSurface,
                    border = BorderStroke(1.dp, if (jackConnected) accentDim.copy(alpha = 0.42f) else WalkmanBorder),
                ) {
                    Text(
                        text = stringResource(jackShortName(audio.jack)),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (jackConnected) accent else Color(0xFF8A93A3),
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            IconButton(onClick = onToggleRta, modifier = Modifier.size(34.dp)) {
                Icon(
                    painterResource(R.drawable.ic_graphic_eq),
                    contentDescription = shRta,
                    tint = if (rtaEnabled) accent else Color(0xFF5D6574),
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(MaterialTheme.colorScheme.primaryContainer, Color(0xFF0C131B)),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artBitmap != null) {
                        Image(
                            bitmap = artBitmap,
                            contentDescription = media.title ?: stringResource(R.string.kumi_dap_title),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .border(1.5.dp, accentDim.copy(alpha = 0.45f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_headphones),
                                contentDescription = null,
                                tint = accent.copy(alpha = 0.85f),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!media.appLabel.isNullOrBlank()) {
                        Text(
                            text = media.appLabel!!.uppercase(Locale.ROOT),
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 0.6.sp,
                            color = Color(0xFF7D8798),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = media.title ?: stringResource(
                            if (media.isPlaying) R.string.kumi_dap_playing else R.string.kumi_dap_nothing_playing,
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = listOfNotNull(media.artist, media.album).joinToString(" · ")
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFAAB3C2),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!media.hasSessionAccess) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, accentDim.copy(alpha = 0.42f)),
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .clickable {
                                    runCatching { context.startActivity(nowPlaying.listenerSettingsIntent()) }
                                },
                        ) {
                            Text(
                                text = stringResource(R.string.kumi_dap_enable_metadata),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.padding(top = 3.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.kumi_dap_vol_pct, media.volumePercent),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = accent,
                            )
                        }
                    }
                }
            }

            if (rtaEnabled) {
                DapRtaCard(liveSpectrum = kumi.liveSpectrum)
            }

            Column(Modifier.fillMaxWidth()) {
                val hasDuration = media.durationMs > 0L
                val displayFraction = dragFraction ?: if (hasDuration) {
                    (elapsedMs.toFloat() / media.durationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val displayElapsedMs = dragFraction?.let { (it * media.durationMs).toLong() } ?: elapsedMs
                val scrubEnabled = hasDuration && media.hasSessionAccess
                Slider(
                    value = displayFraction,
                    onValueChange = { frac ->
                        if (hasDuration) dragFraction = frac.coerceIn(0f, 1f)
                    },
                    onValueChangeFinished = {
                        val target = dragFraction
                        dragFraction = null
                        if (hasDuration && target != null) {
                            nowPlaying.seekTo((target * media.durationMs).toLong())
                        }
                    },
                    enabled = scrubEnabled,
                    thumb = {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(if (scrubEnabled) accent else Color(0xFF474E5D)),
                        )
                    },
                    track = { sliderState ->
                        val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start)
                            .coerceAtLeast(0.0001f)
                        val frac = ((sliderState.value - sliderState.valueRange.start) / span).coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1D212A)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(accent),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (hasDuration) NowPlayingMath.formatDurationMs(displayElapsedMs) else "--:--",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF838C9B),
                    )
                    Text(
                        text = if (hasDuration) NowPlayingMath.formatDurationMs(media.durationMs) else "--:--",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF838C9B),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DapStepButton(label = "−", contentDesc = shVol, onClick = { nowPlaying.stepVolume(-1) })
                IconButton(onClick = { nowPlaying.previous() }, modifier = Modifier.size(46.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_skip_previous),
                        contentDescription = shTrack,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                FilledIconButton(
                    onClick = { nowPlaying.playPause() },
                    modifier = Modifier.size(54.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = accent,
                        contentColor = onAccent,
                    ),
                ) {
                    Icon(
                        painterResource(if (media.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = shPlay,
                        modifier = Modifier.size(28.dp),
                    )
                }
                IconButton(onClick = { nowPlaying.next() }, modifier = Modifier.size(46.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_skip_next),
                        contentDescription = shTrack,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                DapStepButton(label = "+", contentDesc = shVol, onClick = { nowPlaying.stepVolume(1) })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val eqText = if (activeEq != null) {
                    stringResource(R.string.kumi_dap_eq_slot, activeEq + 1)
                } else {
                    stringResource(R.string.kumi_dap_eq_off)
                }
                DapControlChip(
                    keyLabel = "E",
                    text = eqText,
                    active = activeEq != null,
                    enabled = connected,
                    bg = if (activeEq != null) MaterialTheme.colorScheme.primaryContainer else WalkmanSurface,
                    fg = if (activeEq != null) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFC8D0DE),
                    borderColor = if (activeEq != null) accentDim.copy(alpha = 0.50f) else WalkmanBorder,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (activeEq != null) {
                            val nextSlot = ((activeEq + 1)..EqProfile.SLOTS).firstOrNull {
                                it == EqProfile.SLOTS || state.eqSlots.getOrNull(it) != null
                            }
                            if (nextSlot == null || nextSlot >= EqProfile.SLOTS) {
                                kumi.selectEq(null)
                            } else {
                                kumi.selectEq(nextSlot)
                            }
                        } else {
                            val first = state.eqSlots.indexOfFirst { it != null }
                            if (first >= 0) kumi.selectEq(first) else onOpenEq(0)
                        }
                    },
                )
                val gainText = when (dacExtras?.classH) {
                    ClassHMode.LowPowerLv -> stringResource(R.string.kumi_dap_gain_lv)
                    ClassHMode.FixedHv -> stringResource(R.string.kumi_dap_gain_hv)
                    else -> stringResource(R.string.kumi_dap_gain_auto)
                }
                val gainHv = dacExtras?.classH == ClassHMode.FixedHv
                DapControlChip(
                    keyLabel = "G",
                    text = gainText,
                    active = gainHv,
                    enabled = connected && dacExtras != null,
                    bg = if (gainHv) MaterialTheme.colorScheme.primaryContainer else WalkmanSurface,
                    fg = if (gainHv) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFC8D0DE),
                    borderColor = if (gainHv) accentDim.copy(alpha = 0.50f) else WalkmanBorder,
                    modifier = Modifier.weight(1f),
                    onClick = cycleGain,
                )
                val xfeedText = dsp?.let { stringResource(crossfeedShortName(it.crossfeed)) } ?: stringResource(R.string.value_off)
                val xfeedOn = dsp != null && dsp.crossfeed != CrossfeedMode.Off
                DapControlChip(
                    keyLabel = "X",
                    text = xfeedText,
                    active = xfeedOn,
                    enabled = connected && dsp != null,
                    bg = if (xfeedOn) MaterialTheme.colorScheme.primaryContainer else WalkmanSurface,
                    fg = if (xfeedOn) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFC8D0DE),
                    borderColor = if (xfeedOn) accentDim.copy(alpha = 0.50f) else WalkmanBorder,
                    modifier = Modifier.weight(1f),
                    onClick = cycleCrossfeed,
                )
                val lineOutOn = dacExtras?.lineOut == true
                DapControlChip(
                    keyLabel = "O",
                    text = shLineOut,
                    active = lineOutOn,
                    enabled = connected && dacExtras != null,
                    bg = if (lineOutOn) MaterialTheme.colorScheme.errorContainer else WalkmanSurface,
                    fg = if (lineOutOn) MaterialTheme.colorScheme.onErrorContainer else Color(0xFFC8D0DE),
                    borderColor = if (lineOutOn) MaterialTheme.colorScheme.error.copy(alpha = 0.55f) else WalkmanBorder,
                    modifier = Modifier.weight(1f),
                    onClick = toggleLineOut,
                )
            }
        }

        Spacer(Modifier.height(2.dp))
        KeyboardHintStrip(
            hints = listOf(
                "␣" to shPlay,
                "H/L" to shTrack,
                "J/K" to shVol,
                "V" to shRta,
            ),
        )
    }

    if (confirmLineOut) {
        SuppressScreenKeys()
        ConfirmDialog(
            title = stringResource(R.string.kumi_line_out_confirm_title),
            text = stringResource(R.string.kumi_line_out_confirm_text),
            onConfirm = {
                confirmLineOut = false
                dacExtras?.let {
                    kumi.setDacExtras(it.copy(lineOut = true)) {
                        if (!kumi.simulated) onLineOutToggled(true)
                    }
                }
            },
            onDismiss = { confirmLineOut = false },
        )
    }
}

@Composable
private fun DapRtaCard(liveSpectrum: StateFlow<AudioSpectrum?>) {
    val spectrum by liveSpectrum.collectAsStateWithLifecycle()
    val spectrumVisual = rememberSmoothedSpectrum(liveSpectrum)
    val lufsText = remember(spectrum) {
        val s = spectrum?.takeIf { it.active } ?: return@remember null
        val lufs = if (s.lufsShortTermCenti > KumiLimits.LUFS_FLOOR_CENTI + 100) {
            String.format(Locale.US, "%.1f LUFS", s.lufsShortTermCenti / 100.0)
        } else {
            null
        }
        val tpCenti = maxOf(s.truePeakLeftCentiDb, s.truePeakRightCentiDb)
        val tp = if (tpCenti > KumiLimits.METER_FLOOR_CENTI_DB + 100) {
            String.format(Locale.US, "%.1f dBTP", tpCenti / 100.0)
        } else {
            null
        }
        listOfNotNull(lufs, tp).joinToString(" · ").takeIf { it.isNotEmpty() }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF050608),
        border = BorderStroke(1.dp, WalkmanBorder),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 5.dp)) {
            Row(
                Modifier.fillMaxWidth().align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "POST-DSP RTA",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF5D6574),
                    letterSpacing = 0.5.sp,
                )
                if (lufsText != null) {
                    Text(
                        text = lufsText,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF97A0AF),
                    )
                }
            }
            val accent = MaterialTheme.colorScheme.primary
            val accentDim = accent.copy(alpha = 0.88f)
            Canvas(Modifier.fillMaxSize().padding(top = 12.dp)) {
                val rev = spectrumVisual.tick.longValue
                if (rev >= 0L) {
                    drawRtaSpectrum(
                        visual = spectrumVisual,
                        barColor = accentDim,
                        capColor = accent,
                    )
                }
            }
        }
    }
}

@Composable
private fun DapStepButton(label: String, contentDesc: String, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = WalkmanSurface,
        border = BorderStroke(1.dp, WalkmanBorder),
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .semantics { contentDescription = contentDesc }
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFE2E5EC),
            )
        }
    }
}

@Composable
private fun DapControlChip(
    keyLabel: String,
    text: String,
    active: Boolean,
    enabled: Boolean,
    bg: Color,
    fg: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .height(36.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        ) {
            KeycapBadge(keyLabel, emphasized = active)
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
