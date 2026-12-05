// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KumiKeymapPresetsTest {
    private val physical36KeySources: Set<Int> = buildSet {
        addAll(0x04..0x1D)
        add(0x28)
        add(0x2A)
        add(0x2C)
        add(0x2F)
        add(0x36)
        add(0x37)
        add(0xE1)
    }

    @Test
    fun allKeymapPresetsAreValidAndUnique() {
        assertTrue(KumiKeymapPresets.ALL.size >= 5)
        val ids = KumiKeymapPresets.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        KumiKeymapPresets.ALL.forEach { preset ->
            assertTrue("preset ${preset.id} invalid", preset.valid)
            assertNotNull(KumiKeymapPresets.byId(preset.id))
            val keysPerLayer = preset.entries.map { it.layer to it.source }
            assertEquals("duplicate layer/source in ${preset.id}", keysPerLayer.size, keysPerLayer.toSet().size)
            preset.entries.forEach { entry ->
                assertTrue(
                    "preset ${preset.id} references non-existent 36-key source 0x${entry.source.toString(16)}",
                    entry.source in physical36KeySources,
                )
            }
            preset.combos.forEach { combo ->
                assertTrue(
                    "preset ${preset.id} combo references non-existent 36-key keyA 0x${combo.keyA.toString(16)}",
                    combo.keyA in physical36KeySources,
                )
                assertTrue(
                    "preset ${preset.id} combo references non-existent 36-key keyB 0x${combo.keyB.toString(16)}",
                    combo.keyB in physical36KeySources,
                )
            }
        }
    }
}
