// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundPresetsTest {
    private fun baseState(): KumiState = KumiState(
        connected = true,
        audio = AudioStatus(
            jack = Jack.Headphones,
            usbAudioPresent = true,
            stream = null,
            hostVolumeCentiDb = listOf(0, 0),
            hostMuted = false,
            eqActive = null,
            counters = AudioCounters(0, 0, 0, 0),
        ),
        output = OutputSettings(
            filter = OutputFilter.FastPhaseCompensated,
            volumeLimitCentiDb = -600,
            balanceCentiDb = 0,
            dsdDirect = false,
        ),
        dsp = DspSettings(),
        dspExtras = DspExtras(),
        soundEngine = SoundEngineSettings(),
        toneEq = ToneEqSettings(),
        eqBase = EqBaseSettings(),
    )

    @Test
    fun directMatchesOnlyWhenAllDspAndEqAreBypassed() {
        val clean = baseState()
        assertTrue(KumiSoundPresets.DIRECT.config.matches(clean))

        val withEq = clean.copy(audio = clean.audio!!.copy(eqActive = 0))
        assertFalse(KumiSoundPresets.DIRECT.config.matches(withEq))

        val withTone = clean.copy(toneEq = ToneEqSettings(enabled = true, bassCentiDb = 200))
        assertFalse(KumiSoundPresets.DIRECT.config.matches(withTone))

        val withDsee = clean.copy(soundEngine = SoundEngineSettings(dsee = true))
        assertFalse(KumiSoundPresets.DIRECT.config.matches(withDsee))
    }

    @Test
    fun hifiNosWalkmanAndCommutePreserveEqIndependence() {
        val withEq = baseState().copy(
            audio = baseState().audio!!.copy(eqActive = 1),
            soundEngine = SoundEngineSettings(oversampling = OversamplingMode.X4Soft),
        )
        assertTrue(KumiSoundPresets.HIFI_NOS.config.matches(withEq))
        assertFalse(KumiSoundPresets.WALKMAN.config.matches(withEq))

        val walkman = baseState().copy(
            audio = baseState().audio!!.copy(eqActive = 2),
            dsp = DspSettings(crossfeed = CrossfeedMode.Subtle, limiter = true),
            soundEngine = SoundEngineSettings(
                dcPhase = DcPhaseMode.TypeAStd,
                vinyl = VinylMode.Standard,
                vinylArmResonance = true,
                dsee = true,
                oversampling = OversamplingMode.X2Soft,
            ),
        )
        assertTrue(KumiSoundPresets.WALKMAN.config.matches(walkman))

        val commute = baseState().copy(
            dsp = DspSettings(crossfeed = CrossfeedMode.Subtle, loudness = true, limiter = true),
            dspExtras = DspExtras(autoLevel = true),
            soundEngine = SoundEngineSettings(dsee = true),
        )
        assertTrue(KumiSoundPresets.COMMUTE.config.matches(commute))
    }

    @Test
    fun customPresetRoundTripsJsonAndRespectsSlotCap() {
        val list = listOf(
            CustomSoundPreset("u1", "Late Night", KumiSoundPresets.WALKMAN.config.copy(filter = OutputFilter.SlowPhaseCompensated)),
            CustomSoundPreset("u2", "Studio NOS", KumiSoundPresets.HIFI_NOS.config.copy(filter = OutputFilter.NonOversampling)),
            CustomSoundPreset("u3", "Train", KumiSoundPresets.COMMUTE.config),
            CustomSoundPreset("u4", "Overflow", KumiSoundPresets.DIRECT.config),
        )
        val encoded = CustomSoundPreset.serializeList(list)
        val decoded = CustomSoundPreset.parseList(encoded)
        assertEquals(CustomSoundPreset.MAX_SLOTS, decoded.size)
        assertEquals("Late Night", decoded[0].name)
        assertEquals(OutputFilter.SlowPhaseCompensated, decoded[0].config.filter)
        assertEquals(DcPhaseMode.TypeAStd, decoded[0].config.dcPhase)
        assertEquals(OversamplingMode.X4Soft, decoded[1].config.oversampling)
    }

    @Test
    fun directRestoreCapturesEqAndSoundEngine() {
        val active = baseState().copy(
            audio = baseState().audio!!.copy(eqActive = 2),
            toneEq = ToneEqSettings(enabled = true),
            dsp = DspSettings(crossfeed = CrossfeedMode.Natural, loudness = true),
            soundEngine = SoundEngineSettings(dcPhase = DcPhaseMode.TypeBHigh, dsee = true),
        )
        val captured = DirectRestoreState.capture(active)
        assertEquals(2, captured.eqActive)
        assertTrue(captured.toneEqEnabled)
        assertEquals(CrossfeedMode.Natural, captured.config.crossfeed)
        assertEquals(DcPhaseMode.TypeBHigh, captured.config.dcPhase)
        assertNotNull(captured.config.filter)

        val restored = DirectRestoreState.parse(captured.serialize())
        assertEquals(captured, restored)
    }
}
