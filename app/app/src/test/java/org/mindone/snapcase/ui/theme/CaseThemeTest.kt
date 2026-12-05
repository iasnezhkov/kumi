// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaseThemeTest {
    private fun relLuminance(c: Color): Double {
        fun lin(v: Float): Double {
            val d = v.toDouble()
            return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = relLuminance(a)
        val lb = relLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun yellowDarkOledMatchesLegacyAmoledWalkmanByteForByte() {
        val s = caseColorScheme(CaseAccent.YELLOW, dark = true)
        assertEquals(AmoledWalkmanDark, s)
        assertEquals(Color(0xFFE3C27D), s.primary)
        assertEquals(Color(0xFF1A1305), s.onPrimary)
        assertEquals(Color(0xFF261F10), s.primaryContainer)
        assertEquals(Color(0xFFF4DFA9), s.onPrimaryContainer)
        assertEquals(Color(0xFFC8C8C8), s.secondary)
        assertEquals(Color(0xFF141414), s.onSecondary)
        assertEquals(Color(0xFF222222), s.secondaryContainer)
        assertEquals(Color(0xFFEAEAEA), s.onSecondaryContainer)
        assertEquals(Color(0xFFE59872), s.tertiary)
        assertEquals(Color(0xFF261108), s.onTertiary)
        assertEquals(Color(0xFF2D1B12), s.tertiaryContainer)
        assertEquals(Color(0xFFFFD8C4), s.onTertiaryContainer)
        assertEquals(Color(0xFFF28B82), s.error)
        assertEquals(Color(0xFF2D0606), s.onError)
        assertEquals(Color(0xFF331717), s.errorContainer)
        assertEquals(Color(0xFFFFDAD6), s.onErrorContainer)
        assertEquals(Color(0xFF000000), s.background)
        assertEquals(Color(0xFFF2F2F2), s.onBackground)
        assertEquals(Color(0xFF000000), s.surface)
        assertEquals(Color(0xFFF2F2F2), s.onSurface)
        assertEquals(Color(0xFF161616), s.surfaceVariant)
        assertEquals(Color(0xFF9C9C9C), s.onSurfaceVariant)
        assertEquals(Color(0xFF5E5E5E), s.outline)
        assertEquals(Color(0xFF202020), s.outlineVariant)
        assertEquals(Color(0xFFEAEAEA), s.inverseSurface)
        assertEquals(Color(0xFF141414), s.inverseOnSurface)
        assertEquals(Color(0xFF7A5C18), s.inversePrimary)
        assertEquals(Color(0xFF000000), s.surfaceDim)
        assertEquals(Color(0xFF242424), s.surfaceBright)
        assertEquals(Color.Transparent, s.surfaceTint)
        assertEquals(Color(0xFF000000), s.scrim)
        assertEquals(Color(0xFF000000), s.surfaceContainerLowest)
        assertEquals(Color(0xFF0A0A0A), s.surfaceContainerLow)
        assertEquals(Color(0xFF101010), s.surfaceContainer)
        assertEquals(Color(0xFF171717), s.surfaceContainerHigh)
        assertEquals(Color(0xFF222222), s.surfaceContainerHighest)
    }

    @Test
    fun storageKeysRoundTripAndCycleCleanly() {
        val keys = CaseAccent.entries.map { it.storageKey }
        assertEquals(keys.size, keys.toSet().size)
        CaseAccent.entries.forEach { accent ->
            assertEquals(accent, CaseAccent.fromStorage(accent.storageKey))
            assertEquals(accent, CaseAccent.fromStorage(" ${accent.storageKey.uppercase()} "))
        }
        assertNull(CaseAccent.fromStorage(null))
        assertNull(CaseAccent.fromStorage(""))
        assertNull(CaseAccent.fromStorage("neon_green"))

        var cur = CaseAccent.YELLOW
        val visited = mutableListOf<CaseAccent>()
        repeat(CaseAccent.entries.size) {
            visited += cur
            cur = cur.next()
        }
        assertEquals(CaseAccent.entries, visited)
        assertEquals(CaseAccent.YELLOW, cur)
    }

    @Test
    fun allCuratedPalettesAndSwatchesMeetWcagAaContrast() {
        val curated = CaseAccent.entries.filterNot { it == CaseAccent.DYNAMIC }
        curated.forEach { accent ->
            val swatchCr = contrast(accent.swatchCheck, accent.swatchFill)
            assertTrue("${accent.name} swatch check contrast $swatchCr < 4.5", swatchCr >= 4.5)

            listOf(true, false).forEach { dark ->
                val s = caseColorScheme(accent, dark)
                val tag = "${accent.name}/${if (dark) "dark" else "light"}"
                val textPairs = listOf(
                    "onPrimary/primary" to (s.onPrimary to s.primary),
                    "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
                    "primary/surface" to (s.primary to s.surface),
                    "primary/surfaceContainerLow" to (s.primary to s.surfaceContainerLow),
                    "primary/surfaceContainerHighest" to (s.primary to s.surfaceContainerHighest),
                    "onSecondary/secondary" to (s.onSecondary to s.secondary),
                    "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
                    "secondary/surfaceContainerHighest" to (s.secondary to s.surfaceContainerHighest),
                    "onTertiary/tertiary" to (s.onTertiary to s.tertiary),
                    "onTertiaryContainer/tertiaryContainer" to (s.onTertiaryContainer to s.tertiaryContainer),
                    "tertiary/surfaceContainerHighest" to (s.tertiary to s.surfaceContainerHighest),
                    "onError/error" to (s.onError to s.error),
                    "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
                    "error/surfaceContainerHighest" to (s.error to s.surfaceContainerHighest),
                    "onSurface/surface" to (s.onSurface to s.surface),
                    "onSurface/surfaceContainerHighest" to (s.onSurface to s.surfaceContainerHighest),
                    "onSurfaceVariant/surfaceContainerHighest" to (s.onSurfaceVariant to s.surfaceContainerHighest),
                    "inverseOnSurface/inverseSurface" to (s.inverseOnSurface to s.inverseSurface),
                    "inversePrimary/inverseSurface" to (s.inversePrimary to s.inverseSurface),
                )
                textPairs.forEach { (name, pair) ->
                    val cr = contrast(pair.first, pair.second)
                    assertTrue("$tag $name contrast $cr < 4.5", cr >= 4.5)
                }
                val outlineCr = contrast(s.outline, s.surfaceContainerLow)
                assertTrue("$tag outline contrast $outlineCr < 3.0", outlineCr >= 3.0)
            }
        }
    }

    @Test
    fun amoledOverlayPreservesPureBlackOledSurfacesWithDynamicAccents() {
        val base = caseColorScheme(CaseAccent.DYNAMIC, dark = true)
        val overlaid = amoledOverlay(base)
        assertEquals(Color(0xFF000000), overlaid.background)
        assertEquals(Color(0xFF000000), overlaid.surface)
        assertEquals(Color(0xFF000000), overlaid.surfaceContainerLowest)
        assertEquals(Color.Transparent, overlaid.surfaceTint)
        assertEquals(base.primary, overlaid.primary)
        assertEquals(base.primaryContainer, overlaid.primaryContainer)
        assertEquals(base.tertiary, overlaid.tertiary)
    }
}
