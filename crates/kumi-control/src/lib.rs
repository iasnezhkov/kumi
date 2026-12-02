// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#![cfg_attr(not(test), no_std)]

use heapless::Vec;
use kumi_icd::{
    COMBO_SLOTS, CaseError, ComboSlotUpdate, DacExtras, DspExtras, DspSettings, EQ_SLOTS, EqBaseSettings, EqProfile, EqSelection,
    EqSlotUpdate, HOST_LABEL_LEN, HoldSettings, HwVolumeSettings, IMPEDANCE_TIERS, JackSettings, KEYMAP_CHUNK, KeyAction,
    KeyCombo, KeyConfig, KeymapChunk, KeymapEntry, KeymapPage, MACRO_SLOTS, MacroProgram, MacroSlotUpdate, MediaGestures,
    MicSettings, OutputSettings, SettingsScope, SoundEngineSettings, ToneEqSettings,
};
use kumi_settings::{KEYMAP_MAX, PairedHost, StoredSettings};

pub struct Controls {
    settings: StoredSettings,
    dirty: bool,
    keymap_dirty: bool,
    eq_rev: u32,
    base_eq_rev: u32,
}

fn slot_index(slot: u8) -> Result<usize, CaseError> {
    if slot < EQ_SLOTS { Ok(usize::from(slot)) } else { Err(CaseError::InvalidArgument) }
}

fn macro_index(slot: u8) -> Result<usize, CaseError> {
    if slot < MACRO_SLOTS { Ok(usize::from(slot)) } else { Err(CaseError::InvalidArgument) }
}

fn combo_index(slot: u8) -> Result<usize, CaseError> {
    if slot < COMBO_SLOTS { Ok(usize::from(slot)) } else { Err(CaseError::InvalidArgument) }
}

fn check(valid: bool) -> Result<(), CaseError> {
    if valid { Ok(()) } else { Err(CaseError::InvalidArgument) }
}

impl Controls {
    pub fn new(mut settings: StoredSettings) -> Self {
        let defaults = StoredSettings::default();
        if !settings.output.is_valid() {
            settings.output = defaults.output;
        }
        if settings.output.volume_limit_centi_db < 0 {
            settings.dac_extras.line_out = false;
        }
        if !settings.dsp_extras.is_valid() {
            settings.dsp_extras = defaults.dsp_extras;
        }
        if !settings.eq_base.is_valid() {
            settings.eq_base = defaults.eq_base;
        }
        if !settings.tone_eq.is_valid() {
            settings.tone_eq = defaults.tone_eq;
        }
        if !settings.media_gestures.is_valid() {
            settings.media_gestures = defaults.media_gestures;
        }
        if !settings.key_config.is_valid() {
            settings.key_config = defaults.key_config;
        }
        if !settings.jack_settings.is_valid() {
            settings.jack_settings = defaults.jack_settings;
        }
        if !settings.hw_volume.is_valid() {
            settings.hw_volume = defaults.hw_volume;
        }
        if !settings.sound_engine.is_valid() {
            settings.sound_engine = defaults.sound_engine;
        }
        if !settings.hold_settings.is_valid() {
            settings.hold_settings = defaults.hold_settings;
        }
        for slot in &mut settings.eq_slots {
            if slot.as_ref().is_some_and(|p| !p.is_valid()) {
                *slot = None;
            }
        }
        for slot in &mut settings.macros {
            if slot.as_ref().is_some_and(|m| !m.is_valid()) {
                *slot = None;
            }
        }
        for slot in &mut settings.combos {
            if slot.as_ref().is_some_and(|c| !c.is_valid()) {
                *slot = None;
            }
        }
        settings.paired_hosts.retain(|h| !h.pubkey.iter().all(|&b| b == 0));
        Self { settings, dirty: false, keymap_dirty: false, eq_rev: 0, base_eq_rev: 0 }
    }

    pub fn settings(&self) -> &StoredSettings {
        &self.settings
    }

    pub fn eq_revision(&self) -> u32 {
        self.eq_rev
    }

    pub fn base_eq_revision(&self) -> u32 {
        self.base_eq_rev
    }

    pub fn dirty(&self) -> bool {
        self.dirty
    }

    pub fn clear_dirty(&mut self) {
        self.dirty = false;
    }

    pub fn take_keymap_dirty(&mut self) -> bool {
        core::mem::replace(&mut self.keymap_dirty, false)
    }

    pub fn output(&self) -> OutputSettings {
        self.settings.output
    }

    pub fn set_output(&mut self, output: OutputSettings) -> Result<(), CaseError> {
        check(output.is_valid())?;
        let line_out_off = output.volume_limit_centi_db < 0 && self.settings.dac_extras.line_out;
        if self.settings.output == output && !line_out_off {
            return Ok(());
        }
        self.settings.output = output;
        if line_out_off {
            self.settings.dac_extras.line_out = false;
        }
        self.dirty = true;
        Ok(())
    }

    pub fn dsp(&self) -> DspSettings {
        self.settings.dsp
    }

    pub fn set_dsp(&mut self, dsp: DspSettings) -> Result<(), CaseError> {
        if self.settings.dsp == dsp {
            return Ok(());
        }
        self.settings.dsp = dsp;
        self.dirty = true;
        Ok(())
    }

    pub fn dsp_extras(&self) -> DspExtras {
        self.settings.dsp_extras
    }

    pub fn set_dsp_extras(&mut self, extras: DspExtras) -> Result<(), CaseError> {
        check(extras.is_valid())?;
        if self.settings.dsp_extras == extras {
            return Ok(());
        }
        self.settings.dsp_extras = extras;
        self.dirty = true;
        Ok(())
    }

    pub fn eq_base(&self) -> EqBaseSettings {
        self.settings.eq_base.clone()
    }

    pub fn set_eq_base(&mut self, base: EqBaseSettings) -> Result<(), CaseError> {
        check(base.is_valid())?;
        if self.settings.eq_base == base {
            return Ok(());
        }
        self.settings.eq_base = base;
        self.base_eq_rev = self.base_eq_rev.wrapping_add(1);
        self.dirty = true;
        Ok(())
    }

    pub fn tone_eq(&self) -> ToneEqSettings {
        self.settings.tone_eq
    }

    pub fn set_tone_eq(&mut self, tone: ToneEqSettings) -> Result<(), CaseError> {
        check(tone.is_valid())?;
        if self.settings.tone_eq == tone {
            return Ok(());
        }
        self.settings.tone_eq = tone;
        self.dirty = true;
        Ok(())
    }

    pub fn media_gestures(&self) -> MediaGestures {
        self.settings.media_gestures
    }

    pub fn set_media_gestures(&mut self, gestures: MediaGestures) -> Result<(), CaseError> {
        check(gestures.is_valid())?;
        if self.settings.media_gestures == gestures {
            return Ok(());
        }
        self.settings.media_gestures = gestures;
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn dac_extras(&self) -> DacExtras {
        self.settings.dac_extras
    }

    pub fn set_dac_extras(&mut self, extras: DacExtras) -> Result<(), CaseError> {
        if extras.line_out && self.settings.output.volume_limit_centi_db < 0 {
            return Err(CaseError::InvalidArgument);
        }
        if self.settings.dac_extras == extras {
            return Ok(());
        }
        self.settings.dac_extras = extras;
        self.dirty = true;
        Ok(())
    }

    pub fn key_config(&self) -> KeyConfig {
        self.settings.key_config
    }

    pub fn set_key_config(&mut self, config: KeyConfig) -> Result<(), CaseError> {
        check(config.is_valid())?;
        if self.settings.key_config == config {
            return Ok(());
        }
        self.settings.key_config = config;
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn macro_slot(&self, slot: u8) -> Result<Option<MacroProgram>, CaseError> {
        Ok(self.settings.macros[macro_index(slot)?].clone())
    }

    pub fn set_macro(&mut self, update: MacroSlotUpdate) -> Result<(), CaseError> {
        check(update.is_valid())?;
        let index = usize::from(update.slot);
        let value = if update.program.steps.is_empty() { None } else { Some(update.program) };
        if self.settings.macros[index] == value {
            return Ok(());
        }
        self.settings.macros[index] = value;
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn combo_slot(&self, slot: u8) -> Result<Option<KeyCombo>, CaseError> {
        Ok(self.settings.combos[combo_index(slot)?])
    }

    pub fn set_combo(&mut self, update: ComboSlotUpdate) -> Result<(), CaseError> {
        check(update.is_valid())?;
        let index = usize::from(update.slot);
        if self.settings.combos[index] == update.combo {
            return Ok(());
        }
        self.settings.combos[index] = update.combo;
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn mic(&self) -> MicSettings {
        self.settings.mic
    }

    pub fn set_mic(&mut self, mic: MicSettings) -> Result<(), CaseError> {
        check(mic.is_valid())?;
        if self.settings.mic == mic {
            return Ok(());
        }
        self.settings.mic = mic;
        self.dirty = true;
        Ok(())
    }

    pub fn jack_settings(&self) -> JackSettings {
        self.settings.jack_settings
    }

    pub fn set_jack_settings(&mut self, jack: JackSettings) -> Result<(), CaseError> {
        check(jack.is_valid())?;
        if self.settings.jack_settings == jack {
            return Ok(());
        }
        self.settings.jack_settings = jack;
        self.dirty = true;
        Ok(())
    }

    pub fn hw_volume(&self) -> HwVolumeSettings {
        self.settings.hw_volume
    }

    pub fn set_hw_volume(&mut self, volume: HwVolumeSettings) -> Result<(), CaseError> {
        check(volume.is_valid())?;
        if self.settings.hw_volume == volume {
            return Ok(());
        }
        if self.settings.hw_volume.intercept_consumer_volume != volume.intercept_consumer_volume {
            self.keymap_dirty = true;
        }
        self.settings.hw_volume = volume;
        self.dirty = true;
        Ok(())
    }

    pub fn sound_engine(&self) -> SoundEngineSettings {
        self.settings.sound_engine
    }

    pub fn set_sound_engine(&mut self, engine: SoundEngineSettings) -> Result<(), CaseError> {
        check(engine.is_valid())?;
        if self.settings.sound_engine == engine {
            return Ok(());
        }
        self.settings.sound_engine = engine;
        self.dirty = true;
        Ok(())
    }

    pub fn hold_settings(&self) -> HoldSettings {
        self.settings.hold_settings
    }

    pub fn set_hold_settings(&mut self, hold: HoldSettings) -> Result<(), CaseError> {
        check(hold.is_valid())?;
        if self.settings.hold_settings == hold {
            return Ok(());
        }
        self.settings.hold_settings = hold;
        self.dirty = true;
        Ok(())
    }

    pub fn eq(&self, slot: u8) -> Result<Option<EqProfile>, CaseError> {
        Ok(self.settings.eq_slots[slot_index(slot)?].clone())
    }

    pub fn set_eq(&mut self, update: EqSlotUpdate) -> Result<(), CaseError> {
        check(update.is_valid())?;
        let index = usize::from(update.slot);
        if self.settings.eq_slots[index].as_ref() == Some(&update.profile) {
            return Ok(());
        }
        self.settings.eq_slots[index] = Some(update.profile);
        self.eq_rev = self.eq_rev.wrapping_add(1);
        self.dirty = true;
        Ok(())
    }

    pub fn active_eq(&self) -> EqSelection {
        self.settings.active_eq
    }

    pub fn select_eq(&mut self, selection: EqSelection) -> Result<(), CaseError> {
        if let Some(slot) = selection
            && self.settings.eq_slots[slot_index(slot)?].is_none()
        {
            return Err(CaseError::WrongState);
        }
        if self.settings.active_eq == selection {
            return Ok(());
        }
        self.settings.active_eq = selection;
        self.eq_rev = self.eq_rev.wrapping_add(1);
        self.dirty = true;
        Ok(())
    }

    pub fn keymap(&self, page: KeymapPage) -> Result<KeymapChunk, CaseError> {
        check(page.is_valid())?;
        let mut matching: Vec<KeymapEntry, KEYMAP_MAX> = Vec::new();
        for entry in &self.settings.keymap {
            if entry.layer == page.layer && entry.source >= page.start {
                let _ = matching.push(*entry);
            }
        }
        for index in 1..matching.len() {
            let entry = matching[index];
            let mut at = index;
            while at > 0 && matching[at - 1].source > entry.source {
                matching[at] = matching[at - 1];
                at -= 1;
            }
            matching[at] = entry;
        }
        let mut entries: Vec<KeymapEntry, KEYMAP_CHUNK> = Vec::new();
        for entry in matching.iter().take(KEYMAP_CHUNK) {
            let _ = entries.push(*entry);
        }
        let more = matching.len() > KEYMAP_CHUNK;
        Ok(KeymapChunk { entries, more })
    }

    pub fn set_key(&mut self, entry: KeymapEntry) -> Result<(), CaseError> {
        check(entry.is_valid())?;
        let current = self.settings.keymap.iter().find(|e| e.layer == entry.layer && e.source == entry.source).map(|e| e.action);
        if current.unwrap_or(KeyAction::Transparent) == entry.action {
            return Ok(());
        }
        self.settings.keymap.retain(|e| !(e.layer == entry.layer && e.source == entry.source));
        if entry.action != KeyAction::Transparent && self.settings.keymap.push(entry).is_err() {
            return Err(CaseError::StorageFull);
        }
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn clear_keymap(&mut self) -> Result<(), CaseError> {
        if self.settings.keymap.is_empty() {
            return Ok(());
        }
        self.settings.keymap.clear();
        self.dirty = true;
        self.keymap_dirty = true;
        Ok(())
    }

    pub fn output_raises_risk(&self, next: &OutputSettings) -> bool {
        next.volume_limit_centi_db > self.settings.output.volume_limit_centi_db
            || (next.dsd_direct && !self.settings.output.dsd_direct)
    }

    pub fn dac_extras_raises_risk(&self, next: &DacExtras) -> bool {
        (next.line_out && !self.settings.dac_extras.line_out)
            || next.auto_uac_on_jack != self.settings.dac_extras.auto_uac_on_jack
            || next.stay_awake_while_active != self.settings.dac_extras.stay_awake_while_active
    }

    pub fn jack_settings_raises_risk(&self, next: &JackSettings) -> bool {
        let cur = &self.settings.jack_settings;
        next.auto_pause_on_unplug != cur.auto_pause_on_unplug
            || next.low_max_ohms != cur.low_max_ohms
            || next.high_min_ohms != cur.high_min_ohms
            || (0..IMPEDANCE_TIERS).any(|i| next.tier_limit_centi_db[i] > cur.tier_limit_centi_db[i])
            || (!next.auto_impedance && cur.auto_impedance && cur.tier_limit_centi_db.iter().any(|&v| v < 0))
    }

    pub fn hw_volume_raises_risk(&self, next: &HwVolumeSettings) -> bool {
        next.intercept_consumer_volume != self.settings.hw_volume.intercept_consumer_volume
    }

    pub fn audio_reset_raises_risk(&self) -> bool {
        let def_jack = JackSettings::default();
        let def_hw = HwVolumeSettings::default();
        self.settings.output.volume_limit_centi_db < 0
            || self.settings.jack_settings.low_max_ohms != def_jack.low_max_ohms
            || self.settings.jack_settings.high_min_ohms != def_jack.high_min_ohms
            || (0..IMPEDANCE_TIERS).any(|i| self.settings.jack_settings.tier_limit_centi_db[i] < def_jack.tier_limit_centi_db[i])
            || self.settings.jack_settings.auto_pause_on_unplug != def_jack.auto_pause_on_unplug
            || self.settings.hw_volume.intercept_consumer_volume != def_hw.intercept_consumer_volume
            || self.settings.hw_volume.hw_volume_centi_db < def_hw.hw_volume_centi_db
    }

    pub fn paired_hosts(&self) -> &[PairedHost] {
        &self.settings.paired_hosts
    }

    pub fn pair_host(&mut self, pubkey: [u8; 32], label: heapless::String<HOST_LABEL_LEN>) -> Result<u8, CaseError> {
        if pubkey.iter().all(|&b| b == 0) {
            return Err(CaseError::InvalidArgument);
        }
        if let Some(index) = self.settings.paired_hosts.iter().position(|h| h.pubkey == pubkey) {
            if self.settings.paired_hosts[index].label != label {
                self.settings.paired_hosts[index].label = label;
                self.dirty = true;
            }
            return Ok(index as u8);
        }
        let slot = self.settings.paired_hosts.len();
        self.settings.paired_hosts.push(PairedHost { pubkey, label }).map_err(|_| CaseError::StorageFull)?;
        self.dirty = true;
        Ok(slot as u8)
    }

    pub fn revoke_host(&mut self, slot: u8) -> Result<(), CaseError> {
        let index = usize::from(slot);
        if index >= self.settings.paired_hosts.len() {
            return Err(CaseError::InvalidArgument);
        }
        self.settings.paired_hosts.remove(index);
        self.dirty = true;
        Ok(())
    }

    pub fn unpair_all(&mut self) -> Result<(), CaseError> {
        if !self.settings.paired_hosts.is_empty() {
            self.settings.paired_hosts.clear();
            self.dirty = true;
        }
        Ok(())
    }

    pub fn serial_salt(&self) -> u64 {
        self.settings.serial_salt
    }

    pub fn set_serial_salt(&mut self, salt: u64) {
        if self.settings.serial_salt != salt {
            self.settings.serial_salt = salt;
            self.dirty = true;
        }
    }

    pub fn reset(&mut self, scope: SettingsScope) -> Result<(), CaseError> {
        let before = self.settings.clone();
        let defaults = StoredSettings::default();
        match scope {
            SettingsScope::All => {
                let paired_hosts = self.settings.paired_hosts.clone();
                let serial_salt = self.settings.serial_salt;
                self.settings = defaults;
                self.settings.paired_hosts = paired_hosts;
                self.settings.serial_salt = serial_salt;
            }
            SettingsScope::Audio => {
                self.settings.output = defaults.output;
                self.settings.dsp = defaults.dsp;
                self.settings.dsp_extras = defaults.dsp_extras;
                self.settings.dac_extras = defaults.dac_extras;
                self.settings.mic = defaults.mic;
                self.settings.eq_slots = defaults.eq_slots;
                self.settings.active_eq = defaults.active_eq;
                self.settings.eq_base = defaults.eq_base;
                self.settings.tone_eq = defaults.tone_eq;
                self.settings.jack_settings = defaults.jack_settings;
                self.settings.hw_volume = defaults.hw_volume;
                self.settings.sound_engine = defaults.sound_engine;
            }
            SettingsScope::Keymap => {
                self.settings.keymap.clear();
                self.settings.key_config = defaults.key_config;
                self.settings.macros = defaults.macros;
                self.settings.combos = defaults.combos;
                self.settings.media_gestures = defaults.media_gestures;
                self.settings.hold_settings = defaults.hold_settings;
            }
        }
        if self.settings != before {
            self.dirty = true;
            if before.eq_slots != self.settings.eq_slots || before.active_eq != self.settings.active_eq {
                self.eq_rev = self.eq_rev.wrapping_add(1);
            }
            if before.eq_base != self.settings.eq_base {
                self.base_eq_rev = self.base_eq_rev.wrapping_add(1);
            }
            if before.keymap != self.settings.keymap
                || before.key_config != self.settings.key_config
                || before.macros != self.settings.macros
                || before.combos != self.settings.combos
                || before.media_gestures != self.settings.media_gestures
                || before.hw_volume.intercept_consumer_volume != self.settings.hw_volume.intercept_consumer_volume
            {
                self.keymap_dirty = true;
            }
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SaveTrigger {
    Tick,
    Sleeping,
    LinkDown,
}

pub struct AutoSave {
    settle_ticks: u32,
    pending_since: Option<u32>,
    first_pending_since: Option<u32>,
}

impl AutoSave {
    pub const fn new(settle_ticks: u32) -> Self {
        Self { settle_ticks, pending_since: None, first_pending_since: None }
    }

    pub fn record(&mut self, now: u32) {
        self.pending_since = Some(now);
        if self.first_pending_since.is_none() {
            self.first_pending_since = Some(now);
        }
    }

    pub fn pending(&self) -> bool {
        self.pending_since.is_some()
    }

    pub fn saved(&mut self) {
        self.pending_since = None;
        self.first_pending_since = None;
    }

    pub fn due(&self, now: u32, trigger: SaveTrigger) -> bool {
        match self.pending_since {
            None => false,
            Some(since) => match trigger {
                SaveTrigger::Sleeping | SaveTrigger::LinkDown => true,
                SaveTrigger::Tick => {
                    now.wrapping_sub(since) >= self.settle_ticks
                        || self
                            .first_pending_since
                            .is_some_and(|first| now.wrapping_sub(first) >= self.settle_ticks.saturating_mul(5))
                }
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn keymap_dirty_tracks_only_keymap_changes_and_survives_clear_dirty() {
        let mut controls = Controls::new(StoredSettings::default());
        assert!(!controls.take_keymap_dirty());

        let mut dsp = controls.dsp();
        dsp.mono = true;
        controls.set_dsp(dsp).unwrap();
        assert!(controls.dirty());
        assert!(!controls.take_keymap_dirty());

        controls.set_key(KeymapEntry { layer: 0, source: 0x39, action: KeyAction::Key(0x29) }).unwrap();
        controls.clear_dirty();
        assert!(controls.take_keymap_dirty());
        assert!(!controls.take_keymap_dirty());

        controls.reset(SettingsScope::Audio).unwrap();
        assert!(!controls.take_keymap_dirty());
        controls.reset(SettingsScope::Keymap).unwrap();
        assert!(controls.take_keymap_dirty());
    }

    #[test]
    fn line_out_respects_volume_limit_and_sanitizes_loaded_settings() {
        let mut loaded = StoredSettings::default();
        loaded.output.volume_limit_centi_db = -600;
        loaded.dac_extras.line_out = true;
        let mut controls = Controls::new(loaded);
        assert!(!controls.dac_extras().line_out);
        assert_eq!(
            controls.set_dac_extras(DacExtras { line_out: true, ..controls.dac_extras() }),
            Err(CaseError::InvalidArgument)
        );

        let full_scale = OutputSettings { volume_limit_centi_db: 0, ..controls.output() };
        controls.set_output(full_scale).unwrap();
        controls.set_dac_extras(DacExtras { line_out: true, ..controls.dac_extras() }).unwrap();
        assert!(controls.dac_extras().line_out);

        let limited = OutputSettings { volume_limit_centi_db: -300, ..controls.output() };
        controls.set_output(limited).unwrap();
        assert!(!controls.dac_extras().line_out);
    }

    #[test]
    fn paired_hosts_cap_at_four_deduplicate_and_survive_reset_all() {
        let mut controls = Controls::new(StoredSettings::default());
        assert_eq!(controls.pair_host([0; 32], heapless::String::new()), Err(CaseError::InvalidArgument));
        for i in 0..4u8 {
            let label = heapless::String::try_from("host").unwrap();
            assert_eq!(controls.pair_host([i + 1; 32], label), Ok(i));
        }
        assert_eq!(controls.pair_host([1; 32], heapless::String::try_from("renamed").unwrap()), Ok(0));
        assert_eq!(controls.paired_hosts()[0].label.as_str(), "renamed");
        assert_eq!(controls.pair_host([9; 32], heapless::String::new()), Err(CaseError::StorageFull));

        controls.set_serial_salt(0x1234_5678);
        controls.reset(SettingsScope::All).unwrap();
        assert_eq!(controls.paired_hosts().len(), 4);
        assert_eq!(controls.serial_salt(), 0x1234_5678);

        assert_eq!(controls.revoke_host(4), Err(CaseError::InvalidArgument));
        controls.revoke_host(1).unwrap();
        assert_eq!(controls.paired_hosts().len(), 3);
        controls.unpair_all().unwrap();
        assert!(controls.paired_hosts().is_empty());
    }

    #[test]
    fn hearing_safety_risk_predicates_flag_only_increases() {
        let mut controls = Controls::new(StoredSettings::default());
        let lower = OutputSettings { volume_limit_centi_db: -600, ..controls.output() };
        assert!(!controls.output_raises_risk(&lower));
        controls.set_output(lower).unwrap();
        let raise = OutputSettings { volume_limit_centi_db: -300, ..controls.output() };
        assert!(controls.output_raises_risk(&raise));
        let dsd = OutputSettings { dsd_direct: true, ..controls.output() };
        assert!(controls.output_raises_risk(&dsd));

        let line_out = DacExtras { line_out: true, ..controls.dac_extras() };
        assert!(controls.dac_extras_raises_risk(&line_out));
        let hpf = DacExtras { high_pass_filter: false, ..controls.dac_extras() };
        assert!(!controls.dac_extras_raises_risk(&hpf));

        let lower_thresh = JackSettings { low_max_ohms: 8, ..controls.jack_settings() };
        assert!(controls.jack_settings_raises_risk(&lower_thresh));
        let raise_high = JackSettings { high_min_ohms: 200, ..controls.jack_settings() };
        assert!(controls.jack_settings_raises_risk(&raise_high));
        let auto_gain = JackSettings { auto_gain: false, ..controls.jack_settings() };
        assert!(!controls.jack_settings_raises_risk(&auto_gain));

        let mut vol_controls = Controls::new(StoredSettings::default());
        assert!(!vol_controls.audio_reset_raises_risk());
        vol_controls.set_hw_volume(HwVolumeSettings { hw_volume_centi_db: -2000, ..vol_controls.hw_volume() }).unwrap();
        assert!(vol_controls.audio_reset_raises_risk());
    }

    #[test]
    fn eq_revisions_advance_only_on_eq_changes() {
        let mut controls = Controls::new(StoredSettings::default());
        let eq0 = controls.eq_revision();
        let base0 = controls.base_eq_revision();

        controls.set_dsp(DspSettings { limiter: true, ..controls.dsp() }).unwrap();
        assert_eq!(controls.eq_revision(), eq0);
        assert_eq!(controls.base_eq_revision(), base0);

        let profile = EqProfile { preamp_centi_db: -200, bands: heapless::Vec::new() };
        controls.set_eq(EqSlotUpdate { slot: 0, profile: profile.clone() }).unwrap();
        let eq1 = controls.eq_revision();
        assert_ne!(eq1, eq0);
        assert_eq!(controls.base_eq_revision(), base0);

        controls.set_eq(EqSlotUpdate { slot: 0, profile }).unwrap();
        assert_eq!(controls.eq_revision(), eq1);

        controls.select_eq(Some(0)).unwrap();
        let eq2 = controls.eq_revision();
        assert_ne!(eq2, eq1);

        controls
            .set_eq_base(EqBaseSettings { enabled: true, profile: EqProfile { preamp_centi_db: 0, bands: heapless::Vec::new() } })
            .unwrap();
        let base1 = controls.base_eq_revision();
        assert_ne!(base1, base0);
        assert_eq!(controls.eq_revision(), eq2);

        controls.reset(SettingsScope::Audio).unwrap();
        assert_ne!(controls.eq_revision(), eq2);
        assert_ne!(controls.base_eq_revision(), base1);
    }
}
