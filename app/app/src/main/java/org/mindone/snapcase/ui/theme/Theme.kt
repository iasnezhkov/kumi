// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsControllerCompat
import org.mindone.snapcase.R

enum class CaseAccent(
    val storageKey: String,
    @StringRes val labelRes: Int,
    val swatchFill: Color,
    val swatchCheck: Color,
) {
    YELLOW("yellow", R.string.settings_accent_yellow, Color(0xFFE3C27D), Color(0xFF1A1305)),
    BLACK("black", R.string.settings_accent_black, Color(0xFF2B3038), Color(0xFFEDF1F7)),
    WHITE("white", R.string.settings_accent_white, Color(0xFFEAE4DA), Color(0xFF1B1813)),
    PINK("pink", R.string.settings_accent_pink, Color(0xFFE6A8BA), Color(0xFF260D15)),
    BLUE("blue", R.string.settings_accent_blue, Color(0xFF93C0E8), Color(0xFF081C2E)),
    DYNAMIC("dynamic", R.string.settings_accent_dynamic, Color(0xFFAEC6FF), Color(0xFF002D6F));

    fun next(): CaseAccent = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromStorage(raw: String?): CaseAccent? {
            val clean = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.storageKey == clean }
        }
    }
}

private val FallbackLight = lightColorScheme(
    primary = Color(0xFF2F55A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF006874),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFF97F0FF),
    onSecondaryContainer = Color(0xFF001F24),
    tertiary = Color(0xFF8C4A60),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD9E2),
    onTertiaryContainer = Color(0xFF3A071D),
    surface = Color(0xFFF9F9FE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF5),
    surfaceContainerHigh = Color(0xFFE7E7EF),
    surfaceContainerHighest = Color(0xFFE1E2EA),
)

private val FallbackDark = darkColorScheme(
    primary = Color(0xFFAEC6FF),
    onPrimary = Color(0xFF002D6F),
    primaryContainer = Color(0xFF1A3D82),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFF6DD5E6),
    onSecondary = Color(0xFF00363D),
    secondaryContainer = Color(0xFF004F58),
    onSecondaryContainer = Color(0xFF97F0FF),
    tertiary = Color(0xFFFFB1C8),
    onTertiary = Color(0xFF541D32),
    tertiaryContainer = Color(0xFF703349),
    onTertiaryContainer = Color(0xFFFFD9E2),
    background = Color(0xFF0D1016),
    surface = Color(0xFF0D1016),
    surfaceContainerLowest = Color(0xFF080A0F),
    surfaceContainerLow = Color(0xFF141821),
    surfaceContainer = Color(0xFF1A1F2B),
    surfaceContainerHigh = Color(0xFF232938),
    surfaceContainerHighest = Color(0xFF2D3446),
)

val AmoledWalkmanDark = darkColorScheme(
    primary = Color(0xFFE3C27D),
    onPrimary = Color(0xFF1A1305),
    primaryContainer = Color(0xFF261F10),
    onPrimaryContainer = Color(0xFFF4DFA9),
    secondary = Color(0xFFC8C8C8),
    onSecondary = Color(0xFF141414),
    secondaryContainer = Color(0xFF222222),
    onSecondaryContainer = Color(0xFFEAEAEA),
    tertiary = Color(0xFFE59872),
    onTertiary = Color(0xFF261108),
    tertiaryContainer = Color(0xFF2D1B12),
    onTertiaryContainer = Color(0xFFFFD8C4),
    error = Color(0xFFF28B82),
    onError = Color(0xFF2D0606),
    errorContainer = Color(0xFF331717),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF161616),
    onSurfaceVariant = Color(0xFF9C9C9C),
    outline = Color(0xFF5E5E5E),
    outlineVariant = Color(0xFF202020),
    inverseSurface = Color(0xFFEAEAEA),
    inverseOnSurface = Color(0xFF141414),
    inversePrimary = Color(0xFF7A5C18),
    surfaceDim = Color(0xFF000000),
    surfaceBright = Color(0xFF242424),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0A0A0A),
    surfaceContainer = Color(0xFF101010),
    surfaceContainerHigh = Color(0xFF171717),
    surfaceContainerHighest = Color(0xFF222222),
)

private val BlackDarkOled = AmoledWalkmanDark.copy(
    primary = Color(0xFFD4DBE6),
    onPrimary = Color(0xFF11151C),
    primaryContainer = Color(0xFF1E232C),
    onPrimaryContainer = Color(0xFFEAF0F8),
    secondary = Color(0xFFB4BCC8),
    onSecondary = Color(0xFF12161C),
    secondaryContainer = Color(0xFF20242B),
    onSecondaryContainer = Color(0xFFE6EAF0),
    tertiary = Color(0xFFDBA772),
    onTertiary = Color(0xFF251404),
    tertiaryContainer = Color(0xFF2C1F13),
    onTertiaryContainer = Color(0xFFFFE0C2),
    inversePrimary = Color(0xFF4A5568),
)

private val WhiteDarkOled = AmoledWalkmanDark.copy(
    primary = Color(0xFFEAE4DA),
    onPrimary = Color(0xFF1B1813),
    primaryContainer = Color(0xFF26231E),
    onPrimaryContainer = Color(0xFFF7F3EC),
    secondary = Color(0xFFC8C4BC),
    onSecondary = Color(0xFF161411),
    secondaryContainer = Color(0xFF23211E),
    onSecondaryContainer = Color(0xFFEDEAE4),
    tertiary = Color(0xFFDFAA8B),
    onTertiary = Color(0xFF261308),
    tertiaryContainer = Color(0xFF2E1D15),
    onTertiaryContainer = Color(0xFFFFE0CE),
    inversePrimary = Color(0xFF675D50),
)

private val PinkDarkOled = AmoledWalkmanDark.copy(
    primary = Color(0xFFE6A8BA),
    onPrimary = Color(0xFF260D15),
    primaryContainer = Color(0xFF2A181E),
    onPrimaryContainer = Color(0xFFFCDCE5),
    secondary = Color(0xFFC8C4C6),
    onSecondary = Color(0xFF141414),
    secondaryContainer = Color(0xFF222022),
    onSecondaryContainer = Color(0xFFECE8EA),
    tertiary = Color(0xFFE6AA82),
    onTertiary = Color(0xFF261206),
    tertiaryContainer = Color(0xFF2E1C12),
    onTertiaryContainer = Color(0xFFFFDFC8),
    inversePrimary = Color(0xFF8A425A),
)

private val BlueDarkOled = AmoledWalkmanDark.copy(
    primary = Color(0xFF93C0E8),
    onPrimary = Color(0xFF081C2E),
    primaryContainer = Color(0xFF14212E),
    onPrimaryContainer = Color(0xFFD5E9FA),
    secondary = Color(0xFFC2C8CE),
    onSecondary = Color(0xFF131618),
    secondaryContainer = Color(0xFF1E2226),
    onSecondaryContainer = Color(0xFFE6EAEF),
    tertiary = Color(0xFFE3AC7D),
    onTertiary = Color(0xFF261405),
    tertiaryContainer = Color(0xFF2D1E12),
    onTertiaryContainer = Color(0xFFFFE0C4),
    inversePrimary = Color(0xFF2C5E8A),
)

private val YellowLight = lightColorScheme(
    primary = Color(0xFF7A590C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF7E3AE),
    onPrimaryContainer = Color(0xFF261A00),
    secondary = Color(0xFF59554C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7E2D6),
    onSecondaryContainer = Color(0xFF1B1914),
    tertiary = Color(0xFF8F4A24),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBC9),
    onTertiaryContainer = Color(0xFF331200),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFCFBF7),
    onBackground = Color(0xFF1C1B17),
    surface = Color(0xFFFCFBF7),
    onSurface = Color(0xFF1C1B17),
    surfaceVariant = Color(0xFFEAE6DC),
    onSurfaceVariant = Color(0xFF4F4C43),
    outline = Color(0xFF787368),
    outlineVariant = Color(0xFFD6D1C4),
    inverseSurface = Color(0xFF31302B),
    inverseOnSurface = Color(0xFFF4F1EA),
    inversePrimary = Color(0xFFE3C27D),
    surfaceDim = Color(0xFFDCD9CF),
    surfaceBright = Color(0xFFFCFBF7),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F4EC),
    surfaceContainer = Color(0xFFEFECE2),
    surfaceContainerHigh = Color(0xFFE8E5DA),
    surfaceContainerHighest = Color(0xFFE1DDD1),
)

private val BlackLight = lightColorScheme(
    primary = Color(0xFF323A46),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE1EA),
    onPrimaryContainer = Color(0xFF12161D),
    secondary = Color(0xFF545B66),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E6EC),
    onSecondaryContainer = Color(0xFF171B21),
    tertiary = Color(0xFF85561D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCE0BE),
    onTertiaryContainer = Color(0xFF2C1700),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFAFAFC),
    onBackground = Color(0xFF181A1F),
    surface = Color(0xFFFAFAFC),
    onSurface = Color(0xFF181A1F),
    surfaceVariant = Color(0xFFE6E8EE),
    onSurfaceVariant = Color(0xFF4B505A),
    outline = Color(0xFF717784),
    outlineVariant = Color(0xFFCFD3DC),
    inverseSurface = Color(0xFF2D3037),
    inverseOnSurface = Color(0xFFF1F2F6),
    inversePrimary = Color(0xFFD4DBE6),
    surfaceDim = Color(0xFFD9DCE2),
    surfaceBright = Color(0xFFFAFAFC),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F4F7),
    surfaceContainer = Color(0xFFECEEF2),
    surfaceContainerHigh = Color(0xFFE5E8ED),
    surfaceContainerHighest = Color(0xFFDDE0E7),
)

private val WhiteLight = lightColorScheme(
    primary = Color(0xFF5F5549),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEAE2D7),
    onPrimaryContainer = Color(0xFF1E1913),
    secondary = Color(0xFF5D5852),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8E4DE),
    onSecondaryContainer = Color(0xFF1B1916),
    tertiary = Color(0xFF8B5035),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDD0),
    onTertiaryContainer = Color(0xFF321406),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFDFCFA),
    onBackground = Color(0xFF1C1A18),
    surface = Color(0xFFFDFCFA),
    onSurface = Color(0xFF1C1A18),
    surfaceVariant = Color(0xFFEBE7E1),
    onSurfaceVariant = Color(0xFF4F4B46),
    outline = Color(0xFF78736D),
    outlineVariant = Color(0xFFD6D1C9),
    inverseSurface = Color(0xFF312F2C),
    inverseOnSurface = Color(0xFFF4F1EC),
    inversePrimary = Color(0xFFEAE4DA),
    surfaceDim = Color(0xFFDDD9D2),
    surfaceBright = Color(0xFFFDFCFA),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F4F0),
    surfaceContainer = Color(0xFFEFEDE8),
    surfaceContainerHigh = Color(0xFFE8E5DF),
    surfaceContainerHighest = Color(0xFFE0DDD6),
)

private val PinkLight = lightColorScheme(
    primary = Color(0xFF8A3E57),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFADCE5),
    onPrimaryContainer = Color(0xFF330D1B),
    secondary = Color(0xFF605257),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBDFE3),
    onSecondaryContainer = Color(0xFF20171A),
    tertiary = Color(0xFF8E4E2B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDBC7),
    onTertiaryContainer = Color(0xFF341302),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFDF9FA),
    onBackground = Color(0xFF1F191B),
    surface = Color(0xFFFDF9FA),
    onSurface = Color(0xFF1F191B),
    surfaceVariant = Color(0xFFEFE5E8),
    onSurfaceVariant = Color(0xFF52474B),
    outline = Color(0xFF7C6F74),
    outlineVariant = Color(0xFFDACED2),
    inverseSurface = Color(0xFF342D30),
    inverseOnSurface = Color(0xFFF6EEF0),
    inversePrimary = Color(0xFFE6A8BA),
    surfaceDim = Color(0xFFE1D7DA),
    surfaceBright = Color(0xFFFDF9FA),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F1F3),
    surfaceContainer = Color(0xFFF0E8EB),
    surfaceContainerHigh = Color(0xFFE9DFE3),
    surfaceContainerHighest = Color(0xFFE2D7DB),
)

private val BlueLight = lightColorScheme(
    primary = Color(0xFF2B5C87),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4E7F8),
    onPrimaryContainer = Color(0xFF082036),
    secondary = Color(0xFF4E5B68),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDEE6EE),
    onSecondaryContainer = Color(0xFF141D26),
    tertiary = Color(0xFF895422),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDEC2),
    onTertiaryContainer = Color(0xFF301600),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF9FBFD),
    onBackground = Color(0xFF171C21),
    surface = Color(0xFFF9FBFD),
    onSurface = Color(0xFF171C21),
    surfaceVariant = Color(0xFFE4EBF2),
    onSurfaceVariant = Color(0xFF46505A),
    outline = Color(0xFF6C7782),
    outlineVariant = Color(0xFFCBD5DF),
    inverseSurface = Color(0xFF2C3238),
    inverseOnSurface = Color(0xFFEEF3F8),
    inversePrimary = Color(0xFF93C0E8),
    surfaceDim = Color(0xFFD7DFE7),
    surfaceBright = Color(0xFFF9FBFD),
    surfaceTint = Color.Transparent,
    scrim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F9),
    surfaceContainer = Color(0xFFE9EFF5),
    surfaceContainerHigh = Color(0xFFE1E9F0),
    surfaceContainerHighest = Color(0xFFD9E2EB),
)

internal fun caseColorScheme(accent: CaseAccent, dark: Boolean): ColorScheme = when (accent) {
    CaseAccent.YELLOW -> if (dark) AmoledWalkmanDark else YellowLight
    CaseAccent.BLACK -> if (dark) BlackDarkOled else BlackLight
    CaseAccent.WHITE -> if (dark) WhiteDarkOled else WhiteLight
    CaseAccent.PINK -> if (dark) PinkDarkOled else PinkLight
    CaseAccent.BLUE -> if (dark) BlueDarkOled else BlueLight
    CaseAccent.DYNAMIC -> if (dark) FallbackDark else FallbackLight
}

internal fun amoledOverlay(dynamic: ColorScheme): ColorScheme = AmoledWalkmanDark.copy(
    primary = dynamic.primary,
    onPrimary = dynamic.onPrimary,
    primaryContainer = dynamic.primaryContainer,
    onPrimaryContainer = dynamic.onPrimaryContainer,
    secondary = dynamic.secondary,
    onSecondary = dynamic.onSecondary,
    secondaryContainer = dynamic.secondaryContainer,
    onSecondaryContainer = dynamic.onSecondaryContainer,
    tertiary = dynamic.tertiary,
    onTertiary = dynamic.onTertiary,
    tertiaryContainer = dynamic.tertiaryContainer,
    onTertiaryContainer = dynamic.onTertiaryContainer,
    inversePrimary = dynamic.inversePrimary,
)

@Composable
fun rememberDynamicPreviewScheme(dark: Boolean): ColorScheme {
    val context = LocalContext.current
    return remember(context, dark) {
        runCatching {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }.getOrElse {
            if (dark) FallbackDark else FallbackLight
        }
    }
}

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val ExpressiveTypography = Typography(
    headlineSmall = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
    labelMedium = TextStyle(fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
    labelSmall = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
)

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

@Composable
fun SnapTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    amoledWalkman: Boolean = true,
    caseAccent: CaseAccent = CaseAccent.YELLOW,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val effectiveDark = amoledWalkman || darkTheme
    val scheme = when {
        caseAccent == CaseAccent.DYNAMIC && dynamicColor -> {
            val dynamic = if (effectiveDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (amoledWalkman) amoledOverlay(dynamic) else dynamic
        }
        caseAccent == CaseAccent.DYNAMIC -> {
            if (amoledWalkman) amoledOverlay(FallbackDark) else if (darkTheme) FallbackDark else FallbackLight
        }
        else -> caseColorScheme(caseAccent, dark = effectiveDark)
    }
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            val controller = WindowInsetsControllerCompat(window, view)
            controller.isAppearanceLightStatusBars = !effectiveDark
            controller.isAppearanceLightNavigationBars = !effectiveDark
        }
    }
    MaterialTheme(colorScheme = scheme, shapes = ExpressiveShapes, typography = ExpressiveTypography, content = content)
}
