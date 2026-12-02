// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import org.json.JSONArray
import org.json.JSONObject

data class SoundPresetConfig(
    val crossfeed: CrossfeedMode = CrossfeedMode.Off,
    val loudness: Boolean = false,
    val limiter: Boolean = false,
    val autoLevel: Boolean = false,
    val dcPhase: DcPhaseMode = DcPhaseMode.Off,
    val vinyl: VinylMode = VinylMode.Off,
    val vinylArmResonance: Boolean = true,
    val dsee: Boolean = false,
    val oversampling: OversamplingMode = OversamplingMode.Off,
    val filter: OutputFilter? = null,
    val bypassEq: Boolean = false,
) {
    fun matches(state: KumiState): Boolean {
        val dsp = state.dsp ?: return false
        val extras = state.dspExtras ?: DspExtras()
        val engine = state.soundEngine ?: SoundEngineSettings()
        if (dsp.crossfeed != crossfeed) return false
        if (dsp.loudness != loudness) return false
        if (dsp.limiter != limiter) return false
        if (extras.autoLevel != autoLevel) return false
        if (engine.dcPhase != dcPhase) return false
        if (engine.vinyl != vinyl) return false
        if (vinyl != VinylMode.Off && engine.vinylArmResonance != vinylArmResonance) return false
        if (engine.dsee != dsee) return false
        if (engine.oversampling != oversampling) return false
        if (filter != null && state.output != null && state.output.filter != filter) return false
        if (bypassEq) {
            if (state.audio?.eqActive != null) return false
            if (state.toneEq?.enabled == true) return false
            if (state.eqBase?.enabled == true) return false
        }
        return true
    }

    fun toJson(): JSONObject = JSONObject()
        .put("crossfeed", crossfeed.name)
        .put("loudness", loudness)
        .put("limiter", limiter)
        .put("auto_level", autoLevel)
        .put("dc_phase", dcPhase.name)
        .put("vinyl", vinyl.name)
        .put("vinyl_arm_resonance", vinylArmResonance)
        .put("dsee", dsee)
        .put("oversampling", oversampling.name)
        .put("bypass_eq", bypassEq)
        .apply { if (filter != null) put("filter", filter.name) }

    companion object {
        fun fromState(state: KumiState): SoundPresetConfig {
            val dsp = state.dsp ?: DspSettings()
            val extras = state.dspExtras ?: DspExtras()
            val engine = state.soundEngine ?: SoundEngineSettings()
            return SoundPresetConfig(
                crossfeed = dsp.crossfeed,
                loudness = dsp.loudness,
                limiter = dsp.limiter,
                autoLevel = extras.autoLevel,
                dcPhase = engine.dcPhase,
                vinyl = engine.vinyl,
                vinylArmResonance = engine.vinylArmResonance,
                dsee = engine.dsee,
                oversampling = engine.oversampling,
                filter = state.output?.filter,
                bypassEq = false,
            )
        }

        fun from(j: JSONObject): SoundPresetConfig = SoundPresetConfig(
            crossfeed = parseEnum(j.optString("crossfeed"), CrossfeedMode.Off),
            loudness = j.optBoolean("loudness", false),
            limiter = j.optBoolean("limiter", false),
            autoLevel = j.optBoolean("auto_level", false),
            dcPhase = parseEnum(j.optString("dc_phase"), DcPhaseMode.Off),
            vinyl = parseEnum(j.optString("vinyl"), VinylMode.Off),
            vinylArmResonance = j.optBoolean("vinyl_arm_resonance", true),
            dsee = j.optBoolean("dsee", false),
            oversampling = parseEnum(j.optString("oversampling"), OversamplingMode.Off),
            filter = j.optString("filter").takeIf { it.isNotEmpty() }?.let { raw ->
                OutputFilter.entries.firstOrNull { it.name == raw }
            },
            bypassEq = j.optBoolean("bypass_eq", false),
        )

        private inline fun <reified E : Enum<E>> parseEnum(raw: String, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == raw } ?: fallback
    }
}

data class DirectRestoreState(
    val config: SoundPresetConfig,
    val eqActive: Int?,
    val toneEqEnabled: Boolean,
    val eqBaseEnabled: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("config", config.toJson())
        .put("tone_eq_enabled", toneEqEnabled)
        .put("eq_base_enabled", eqBaseEnabled)
        .apply { if (eqActive != null) put("eq_active", eqActive) }

    fun serialize(): String = toJson().toString()

    companion object {
        fun capture(state: KumiState): DirectRestoreState = DirectRestoreState(
            config = SoundPresetConfig.fromState(state),
            eqActive = state.audio?.eqActive,
            toneEqEnabled = state.toneEq?.enabled == true,
            eqBaseEnabled = state.eqBase?.enabled == true,
        )

        fun from(j: JSONObject): DirectRestoreState? = runCatching {
            val cfg = j.optJSONObject("config") ?: return null
            val eqActive = if (j.has("eq_active") && !j.isNull("eq_active")) j.getInt("eq_active").takeIf { it in 0 until EqProfile.SLOTS } else null
            DirectRestoreState(
                config = SoundPresetConfig.from(cfg),
                eqActive = eqActive,
                toneEqEnabled = j.optBoolean("tone_eq_enabled", false),
                eqBaseEnabled = j.optBoolean("eq_base_enabled", false),
            )
        }.getOrNull()

        fun parse(raw: String?): DirectRestoreState? {
            if (raw.isNullOrBlank()) return null
            return runCatching { from(JSONObject(raw)) }.getOrNull()
        }
    }
}

enum class BuiltinSoundPresetId { DIRECT, HIFI_NOS, WALKMAN, COMMUTE }

data class BuiltinSoundPreset(
    val id: BuiltinSoundPresetId,
    val config: SoundPresetConfig,
)

data class CustomSoundPreset(
    val id: String,
    val name: String,
    val config: SoundPresetConfig,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("config", config.toJson())

    companion object {
        const val MAX_SLOTS = 3
        const val MAX_NAME_LEN = 18

        fun from(j: JSONObject): CustomSoundPreset? = runCatching {
            val id = j.optString("id").trim()
            val name = j.optString("name").trim().take(MAX_NAME_LEN)
            val cfg = j.optJSONObject("config") ?: return null
            if (id.isEmpty() || name.isEmpty()) return null
            CustomSoundPreset(id, name, SoundPresetConfig.from(cfg))
        }.getOrNull()

        fun parseList(raw: String?): List<CustomSoundPreset> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList<CustomSoundPreset> {
                    for (i in 0 until arr.length()) {
                        val item = from(arr.getJSONObject(i)) ?: continue
                        if (none { it.id == item.id }) add(item)
                    }
                }.take(MAX_SLOTS)
            }.getOrDefault(emptyList())
        }

        fun serializeList(list: List<CustomSoundPreset>): String =
            JSONArray(list.take(MAX_SLOTS).map { it.toJson() }).toString()
    }
}

object KumiSoundPresets {
    val DIRECT = BuiltinSoundPreset(
        id = BuiltinSoundPresetId.DIRECT,
        config = SoundPresetConfig(
            crossfeed = CrossfeedMode.Off,
            loudness = false,
            limiter = false,
            autoLevel = false,
            dcPhase = DcPhaseMode.Off,
            vinyl = VinylMode.Off,
            vinylArmResonance = true,
            dsee = false,
            oversampling = OversamplingMode.Off,
            filter = null,
            bypassEq = true,
        ),
    )

    val HIFI_NOS = BuiltinSoundPreset(
        id = BuiltinSoundPresetId.HIFI_NOS,
        config = SoundPresetConfig(
            crossfeed = CrossfeedMode.Off,
            loudness = false,
            limiter = false,
            autoLevel = false,
            dcPhase = DcPhaseMode.Off,
            vinyl = VinylMode.Off,
            vinylArmResonance = true,
            dsee = false,
            oversampling = OversamplingMode.X4Soft,
            filter = null,
            bypassEq = false,
        ),
    )

    val WALKMAN = BuiltinSoundPreset(
        id = BuiltinSoundPresetId.WALKMAN,
        config = SoundPresetConfig(
            crossfeed = CrossfeedMode.Subtle,
            loudness = false,
            limiter = true,
            autoLevel = false,
            dcPhase = DcPhaseMode.TypeAStd,
            vinyl = VinylMode.Standard,
            vinylArmResonance = true,
            dsee = true,
            oversampling = OversamplingMode.X2Soft,
            filter = null,
            bypassEq = false,
        ),
    )

    val COMMUTE = BuiltinSoundPreset(
        id = BuiltinSoundPresetId.COMMUTE,
        config = SoundPresetConfig(
            crossfeed = CrossfeedMode.Subtle,
            loudness = true,
            limiter = true,
            autoLevel = true,
            dcPhase = DcPhaseMode.Off,
            vinyl = VinylMode.Off,
            vinylArmResonance = true,
            dsee = true,
            oversampling = OversamplingMode.Off,
            filter = null,
            bypassEq = false,
        ),
    )

    val BUILTIN: List<BuiltinSoundPreset> = listOf(DIRECT, HIFI_NOS, WALKMAN, COMMUTE)
}
