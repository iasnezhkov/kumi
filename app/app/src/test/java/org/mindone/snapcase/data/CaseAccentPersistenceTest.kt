// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mindone.snapcase.ui.theme.CaseAccent

private class MemoryPreferencesStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val next = transform(state.value)
        state.value = next
        return next
    }
}

class CaseAccentPersistenceTest {
    @Test
    fun emptyStoreDefaultsToAmoledYellow() = runTest {
        val repo = SettingsRepository(MemoryPreferencesStore())
        val s = repo.settings.first()
        assertTrue(s.amoledWalkmanTheme)
        assertEquals(CaseAccent.YELLOW, s.caseAccent)
    }

    @Test
    fun legacyAmoledOffMigratesToDynamicWithoutRegression() = runTest {
        val legacy = preferencesOf(booleanPreferencesKey("amoled_walkman_theme") to false)
        val repo = SettingsRepository(MemoryPreferencesStore(legacy))
        val s = repo.settings.first()
        assertFalse(s.amoledWalkmanTheme)
        assertEquals(CaseAccent.DYNAMIC, s.caseAccent)

        repo.setAmoledWalkmanTheme(true)
        val toggled = repo.settings.first()
        assertTrue(toggled.amoledWalkmanTheme)
        assertEquals(CaseAccent.DYNAMIC, toggled.caseAccent)
    }

    @Test
    fun togglingAmoledOffFromDefaultKeepsYellowSelected() = runTest {
        val repo = SettingsRepository(MemoryPreferencesStore())
        repo.setAmoledWalkmanTheme(false)
        val s = repo.settings.first()
        assertFalse(s.amoledWalkmanTheme)
        assertEquals(CaseAccent.YELLOW, s.caseAccent)
    }

    @Test
    fun everyCaseAccentPersistsAndUnknownValueFallsBackSafely() = runTest {
        val store = MemoryPreferencesStore()
        val repo = SettingsRepository(store)
        CaseAccent.entries.forEach { accent ->
            repo.setCaseAccent(accent)
            assertEquals(accent, repo.settings.first().caseAccent)
        }

        val corrupt = MemoryPreferencesStore(
            preferencesOf(
                booleanPreferencesKey("amoled_walkman_theme") to true,
                stringPreferencesKey("case_accent") to "unknown_color",
            ),
        )
        assertEquals(CaseAccent.YELLOW, SettingsRepository(corrupt).settings.first().caseAccent)
    }
}
