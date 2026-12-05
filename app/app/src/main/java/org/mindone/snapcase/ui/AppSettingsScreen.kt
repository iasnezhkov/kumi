// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.json.JSONObject
import org.mindone.snapcase.BuildConfig
import org.mindone.snapcase.R
import org.mindone.snapcase.data.AppPreferences
import org.mindone.snapcase.kumi.FirmwareCatalog
import org.mindone.snapcase.kumi.KumiNative
import org.mindone.snapcase.ui.theme.CaseAccent
import org.mindone.snapcase.ui.theme.rememberDynamicPreviewScheme

@Composable
fun AppSettingsScreen(prefs: AppPreferences) {
    val settings by prefs.settings.collectAsStateWithLifecycle()
    var repository by remember(settings.releaseRepository) { mutableStateOf(settings.releaseRepository) }
    var repoFocused by remember { mutableStateOf(false) }
    if (repoFocused) SuppressScreenKeys()
    val repoValid = repository.isBlank() || FirmwareCatalog.isValidRepository(repository)
    val bridge = remember { if (KumiNative.loaded) runCatching { JSONObject(KumiNative.info()) }.getOrNull() else null }

    val shCaseColor = stringResource(R.string.settings_case_color)
    val shChannel = stringResource(R.string.settings_update_channel)
    val shDemo = stringResource(R.string.menu_demo)
    val shBack = stringResource(R.string.action_back)
    val settingsKeys = rememberMnemonicKeys(
        specs = listOf(
            ShortcutSpec("accent", shCaseColor, KeyEvent.KEYCODE_C),
            ShortcutSpec("channel", shChannel, KeyEvent.KEYCODE_U),
            ShortcutSpec("demo", shDemo, KeyEvent.KEYCODE_D),
        ),
    )
    RegisterScreenKeys(
        key = listOf(settings.caseAccent, settings.includePrereleases, settings.demoMode, settingsKeys),
        shortcuts = settingsKeys.pairs() + ("⌫" to shBack),
    ) { code, repeat ->
        if (repeat) return@RegisterScreenKeys false
        when (settingsKeys.idFor(code)) {
            "accent" -> { prefs.setCaseAccent(settings.caseAccent.next()); true }
            "channel" -> { prefs.setIncludePrereleases(!settings.includePrereleases); true }
            "demo" -> { prefs.setDemoMode(!settings.demoMode); true }
            else -> false
        }
    }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    RegisterScreenScroll(listState)

    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        item {
            SectionCard(stringResource(R.string.settings_appearance_title)) {
                ToggleRow(
                    title = stringResource(R.string.settings_theme_amoled),
                    subtitle = stringResource(R.string.settings_theme_amoled_text),
                    checked = settings.amoledWalkmanTheme,
                    onCheckedChange = { prefs.setAmoledWalkmanTheme(it) },
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    KeycapBadge(settingsKeys.label("accent"))
                    Text(
                        stringResource(R.string.settings_case_color),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                CaseAccentPicker(
                    selected = settings.caseAccent,
                    amoledWalkman = settings.amoledWalkmanTheme,
                    onSelect = { prefs.setCaseAccent(it) },
                )
            }
        }
        item {
            SectionCard(stringResource(R.string.kumi_tab_audio)) {
                ToggleRow(
                    title = stringResource(R.string.settings_charger_resume),
                    subtitle = stringResource(R.string.settings_charger_resume_text),
                    checked = settings.chargerResumePlayback,
                    onCheckedChange = { prefs.setChargerResumePlayback(it) },
                )
            }
        }
        item {
            SectionCard(stringResource(R.string.settings_legacy_title)) {
                ToggleRow(
                    title = stringResource(R.string.settings_legacy_show),
                    subtitle = stringResource(R.string.settings_legacy_text),
                    checked = settings.showLegacy,
                    onCheckedChange = { prefs.setShowLegacy(it) },
                )
            }
        }
        item {
            SectionCard(stringResource(R.string.settings_updates_title)) {
                ToggleRow(
                    title = stringResource(R.string.settings_check_releases),
                    subtitle = stringResource(R.string.settings_check_releases_text),
                    checked = settings.checkReleases,
                    onCheckedChange = { prefs.setCheckReleases(it) },
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KeycapBadge(settingsKeys.label("channel"))
                    Text(stringResource(R.string.settings_update_channel), style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                }
                CompactPageTabs(
                    labels = listOf(
                        stringResource(R.string.settings_channel_stable),
                        stringResource(R.string.settings_channel_dev),
                    ),
                    selectedIndex = if (settings.includePrereleases) 1 else 0,
                    onSelect = { prefs.setIncludePrereleases(it == 1) },
                )
                Note(
                    stringResource(
                        if (settings.includePrereleases) R.string.settings_channel_dev_desc else R.string.settings_channel_stable_desc,
                    ),
                )
                OutlinedTextField(
                    value = repository,
                    onValueChange = { repository = it.trim() },
                    label = { Text(stringResource(R.string.settings_repository)) },
                    placeholder = { Text(BuildConfig.KUMI_RELEASES_REPO) },
                    isError = !repoValid,
                    supportingText = if (!repoValid) {
                        { Text(stringResource(R.string.settings_repository_invalid)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().onFocusChanged { repoFocused = it.hasFocus },
                )
                if (repository != settings.releaseRepository && repoValid) {
                    TextButton(onClick = { prefs.setReleaseRepository(repository) }) { Text(stringResource(R.string.action_save)) }
                }
            }
        }
        item {
            SectionCard(stringResource(R.string.settings_demo_title)) {
                ToggleRow(
                    title = stringResource(R.string.menu_demo),
                    subtitle = stringResource(R.string.settings_demo_text),
                    checked = settings.demoMode,
                    onCheckedChange = { prefs.setDemoMode(it) },
                    keyHint = settingsKeys.label("demo"),
                )
            }
        }
        item {
            SectionCard(stringResource(R.string.settings_about)) {
                InfoRow(stringResource(R.string.settings_app_version), BuildConfig.VERSION_NAME)
                InfoRow(stringResource(R.string.settings_bridge), bridge?.let { "${it.optString("crate")} · protocol ${it.optInt("protocol")}" })
                InfoRow(stringResource(R.string.settings_release_key), if (BuildConfig.KUMI_RELEASE_KEY.isBlank()) stringResource(R.string.value_no) else BuildConfig.KUMI_RELEASE_KEY.take(16))
                InfoRow(stringResource(R.string.settings_license), stringResource(R.string.settings_license_value))
                Note(stringResource(R.string.settings_license_note))
            }
        }
        }
        KeyboardHintStrip(
            hints = settingsKeys.pairs() + ("⌫" to shBack),
        )
    }
}

@Composable
private fun CaseAccentPicker(
    selected: CaseAccent,
    amoledWalkman: Boolean,
    onSelect: (CaseAccent) -> Unit,
) {
    val effectiveDark = amoledWalkman || isSystemInDarkTheme()
    val dynamicPreview = rememberDynamicPreviewScheme(dark = effectiveDark)
    val rows = remember { CaseAccent.entries.chunked(3) }
    Column(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { accent ->
                    val isSelected = accent == selected
                    val fill = if (accent == CaseAccent.DYNAMIC) dynamicPreview.primary else accent.swatchFill
                    val check = if (accent == CaseAccent.DYNAMIC) dynamicPreview.onPrimary else accent.swatchCheck
                    val splitSecondary = if (accent == CaseAccent.DYNAMIC && !isSelected) dynamicPreview.tertiary else null
                    CaseAccentSwatch(
                        label = stringResource(accent.labelRes),
                        fillColor = fill,
                        checkColor = check,
                        splitSecondary = splitSecondary,
                        selected = isSelected,
                        onClick = { onSelect(accent) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun CaseAccentSwatch(
    label: String,
    fillColor: Color,
    checkColor: Color,
    splitSecondary: Color?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val ringColor = MaterialTheme.colorScheme.primary
    val hairlineColor = MaterialTheme.colorScheme.outline.copy(alpha = if (selected) 0.35f else 0.45f)
    val borderMod = when {
        focused -> Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
        selected -> Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        else -> Modifier
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .then(borderMod)
            .onFocusChanged { focused = it.isFocused }
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = size.minDimension / 2f
                if (selected) {
                    drawCircle(
                        color = ringColor,
                        radius = r - 1.dp.toPx(),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    val pigmentR = r - 4.5.dp.toPx()
                    drawCircle(color = fillColor, radius = pigmentR)
                    drawCircle(
                        color = hairlineColor,
                        radius = pigmentR,
                        style = Stroke(width = 0.75.dp.toPx()),
                    )
                    val checkPath = Path().apply {
                        moveTo(cx - pigmentR * 0.36f, cy + pigmentR * 0.02f)
                        lineTo(cx - pigmentR * 0.08f, cy + pigmentR * 0.30f)
                        lineTo(cx + pigmentR * 0.38f, cy - pigmentR * 0.24f)
                    }
                    drawPath(
                        path = checkPath,
                        color = checkColor,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                } else {
                    val pigmentR = r - 3.dp.toPx()
                    if (splitSecondary != null) {
                        val topLeft = Offset(cx - pigmentR, cy - pigmentR)
                        val arcSize = Size(pigmentR * 2f, pigmentR * 2f)
                        drawArc(
                            color = fillColor,
                            startAngle = 135f,
                            sweepAngle = 180f,
                            useCenter = true,
                            topLeft = topLeft,
                            size = arcSize,
                        )
                        drawArc(
                            color = splitSecondary,
                            startAngle = -45f,
                            sweepAngle = 180f,
                            useCenter = true,
                            topLeft = topLeft,
                            size = arcSize,
                        )
                    } else {
                        drawCircle(color = fillColor, radius = pigmentR)
                    }
                    drawCircle(
                        color = hairlineColor,
                        radius = pigmentR,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
