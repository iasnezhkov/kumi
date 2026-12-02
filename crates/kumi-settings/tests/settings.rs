// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use embedded_storage::nor_flash::{ErrorType, NorFlash, NorFlashError, NorFlashErrorKind, ReadNorFlash};
use heapless::Vec;
use kumi_icd::{
    COMBO_SLOTS, ClassHMode, CrossfeedMode, DacExtras, DacFilter, DcPhaseMode, DspExtras, DspSettings, EqBand, EqBaseSettings,
    EqProfile, FilterKind, HoldChord, HoldMode, HoldSettings, HwVolumeSettings, JackSettings, KeyAction, KeyCombo, KeyConfig,
    KeymapEntry, MACRO_SLOTS, MacroProgram, MacroStep, MediaGestures, MicSettings, OutputSettings, OversamplingMode,
    SoundEngineSettings, ToneEqSettings, VinylMode,
};
use kumi_layout::{SECTOR, SETTINGS};
use kumi_settings::*;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct Cut;

impl NorFlashError for Cut {
    fn kind(&self) -> NorFlashErrorKind {
        NorFlashErrorKind::Other
    }
}

struct Flash {
    data: Vec<u8, { SETTINGS.size as usize }>,
    budget: Option<usize>,
    failing_reads: bool,
}

impl Flash {
    fn new() -> Self {
        let mut data = Vec::new();
        data.resize(SETTINGS.size as usize, 0xFF).unwrap();
        Self { data, budget: None, failing_reads: false }
    }

    fn spend(&mut self, bytes: usize) -> usize {
        match self.budget {
            None => bytes,
            Some(left) => {
                let spent = left.min(bytes);
                self.budget = Some(left - spent);
                spent
            }
        }
    }

    fn at(&mut self, offset: u32) -> usize {
        (offset - SETTINGS.offset) as usize
    }
}

impl ErrorType for Flash {
    type Error = Cut;
}

impl ReadNorFlash for Flash {
    const READ_SIZE: usize = 1;

    fn read(&mut self, offset: u32, bytes: &mut [u8]) -> Result<(), Cut> {
        if self.failing_reads {
            return Err(Cut);
        }
        let start = self.at(offset);
        bytes.copy_from_slice(&self.data[start..start + bytes.len()]);
        Ok(())
    }

    fn capacity(&self) -> usize {
        self.data.len()
    }
}

impl NorFlash for Flash {
    const WRITE_SIZE: usize = 1;
    const ERASE_SIZE: usize = SECTOR as usize;

    fn erase(&mut self, from: u32, to: u32) -> Result<(), Cut> {
        let start = self.at(from);
        let sectors = ((to - from) / SECTOR) as usize;
        let spent = self.spend(sectors);
        for byte in self.data[start..start + spent * SECTOR as usize].iter_mut() {
            *byte = 0xFF;
        }
        if spent < sectors { Err(Cut) } else { Ok(()) }
    }

    fn write(&mut self, offset: u32, bytes: &[u8]) -> Result<(), Cut> {
        let start = self.at(offset);
        let spent = self.spend(bytes.len());
        for (i, b) in bytes[..spent].iter().enumerate() {
            self.data[start + i] &= *b;
        }
        if spent < bytes.len() { Err(Cut) } else { Ok(()) }
    }
}

fn profile(freq: u32, gain: i16) -> EqProfile {
    let mut bands = Vec::new();
    bands.push(EqBand { kind: FilterKind::Peak, frequency_hz: freq, q_milli: 1_000, gain_centi_db: gain }).unwrap();
    bands.push(EqBand { kind: FilterKind::HighShelf, frequency_hz: 10_000, q_milli: 707, gain_centi_db: -200 }).unwrap();
    EqProfile { preamp_centi_db: -150, bands }
}

fn sample() -> StoredSettings {
    let eq_slots = [Some(profile(60, 300)), None, Some(profile(2_000, -400)), None];
    let mut keymap = Vec::new();
    keymap.push(KeymapEntry { layer: 0, source: 4, action: KeyAction::Consumer(0xE9) }).unwrap();
    keymap.push(KeymapEntry { layer: 1, source: 5, action: KeyAction::LayerHold(2) }).unwrap();
    let mut steps = Vec::new();
    steps.push(MacroStep { usage: 4, modifiers: 2 }).unwrap();
    let mut macros = [const { None }; MACRO_SLOTS as usize];
    macros[0] = Some(MacroProgram { steps });
    let mut combos = [None; COMBO_SLOTS as usize];
    combos[0] = Some(KeyCombo { key_a: 0x0d, key_b: 0x0e, action: KeyAction::Key(0x29) });
    let mut paired_hosts = Vec::new();
    paired_hosts.push(PairedHost { pubkey: [0x22; 32], label: heapless::String::try_from("MindOne").unwrap() }).unwrap();
    StoredSettings {
        output: OutputSettings {
            filter: DacFilter::SlowPhaseCompensated,
            volume_limit_centi_db: -600,
            balance_centi_db: 50,
            dsd_direct: true,
        },
        mic: MicSettings { gain_centi_db: 1_200 },
        active_eq: Some(1),
        eq_slots,
        keymap,
        dsp: DspSettings {
            crossfeed: CrossfeedMode::Natural,
            limiter: true,
            mono: false,
            invert_phase: true,
            loudness: true,
            swap_channels: false,
        },
        dac_extras: DacExtras {
            high_pass_filter: true,
            de_emphasis: false,
            line_out: false,
            class_h: ClassHMode::LowPowerLv,
            auto_uac_on_jack: true,
            stay_awake_while_active: true,
        },
        key_config: KeyConfig { tapping_term_ms: 180, one_shot_timeout_ms: 2_500, combo_term_ms: 45 },
        macros,
        combos,
        dsp_extras: DspExtras::default(),
        eq_base: EqBaseSettings::default(),
        tone_eq: ToneEqSettings::default(),
        media_gestures: MediaGestures::default(),
        paired_hosts,
        serial_salt: 0x0102_0304_0506_0708,
        jack_settings: JackSettings {
            auto_impedance: true,
            auto_gain: true,
            auto_eq: true,
            auto_pause_on_unplug: true,
            low_max_ohms: 36,
            high_min_ohms: 160,
            tier_limit_centi_db: [-600, -200, 0],
            tier_eq_slots: [Some(0), Some(1), None],
        },
        hw_volume: HwVolumeSettings {
            hw_volume_centi_db: -1_250,
            step_centi_db: 50,
            remember_per_tier: true,
            intercept_consumer_volume: true,
            tier_volume_centi_db: [Some(-1_500), Some(-800), None],
        },
        sound_engine: SoundEngineSettings {
            dc_phase: DcPhaseMode::TypeAStd,
            vinyl: VinylMode::Standard,
            vinyl_arm_resonance: true,
            dsee: true,
            oversampling: OversamplingMode::X4Soft,
        },
        hold_settings: HoldSettings { default_mode: HoldMode::FullLock, chord: HoldChord::AltEnter, chord_hold_ms: 1_200 },
    }
}

fn store(flash: Flash) -> Store<Flash> {
    Store::new(flash).unwrap()
}

#[test]
fn blank_flash_reads_as_defaults() {
    let mut s = store(Flash::new());
    assert_eq!(s.load(), StoredSettings::default());
}

#[test]
fn a_saved_profile_round_trips() {
    let mut s = store(Flash::new());
    let wanted = sample();
    s.save(&wanted).unwrap();
    assert_eq!(s.load(), wanted);
}

#[test]
fn the_latest_save_wins_and_the_halves_ping_pong() {
    let mut s = store(Flash::new());
    let mut last = StoredSettings::default();
    for volume in [-100i16, -200, -300, -400, -500] {
        let mut next = sample();
        next.output.volume_limit_centi_db = volume;
        s.save(&next).unwrap();
        assert_eq!(s.load().output.volume_limit_centi_db, volume);
        last = next;
    }
    let flash = s.into_inner();
    let a_used = flash.data[0..4] == *b"KSET";
    let b_used = flash.data[(SETTINGS.size / 2) as usize..][0..4] == *b"KSET";
    assert!(a_used && b_used, "five saves must have used both halves");
    assert_eq!(store(flash).load(), last);
}

#[test]
fn a_power_cut_during_save_keeps_the_previous_settings() {
    let mut first = sample();
    first.output.volume_limit_centi_db = -111;
    let mut second = sample();
    second.output.volume_limit_centi_db = -999;
    second.active_eq = Some(0);

    let mut cut_hit = 0;
    let mut finished = false;
    for budget in 0..4096usize {
        let mut flash = Flash::new();
        let mut s = store(flash);
        s.save(&first).unwrap();
        flash = s.into_inner();
        flash.budget = Some(budget);
        let mut s = store(flash);
        let cut = s.save(&second).is_err();
        flash = s.into_inner();
        flash.budget = None;
        let got = store(flash).load();
        if cut {
            cut_hit += 1;
            assert_eq!(got, first, "a cut at budget {budget} must leave the first settings intact");
        } else {
            assert_eq!(got, second);
            finished = true;
            break;
        }
    }
    assert!(finished, "the sweep must reach a completed save");
    assert!(cut_hit > 16 + 20, "the sweep must cut inside the erase and inside the record program");
}

#[test]
fn a_read_failure_aborts_the_save_before_anything_is_erased() {
    let mut first = sample();
    first.output.volume_limit_centi_db = -321;
    let mut s = store(Flash::new());
    s.save(&first).unwrap();
    let mut flash = s.into_inner();
    let before = flash.data.clone();
    flash.failing_reads = true;
    let mut s = store(flash);
    assert!(matches!(s.save(&sample()), Err(Error::Flash(Cut))));
    let mut flash = s.into_inner();
    assert_eq!(flash.data, before);
    flash.failing_reads = false;
    assert_eq!(store(flash).load(), first);
}

#[test]
fn the_magic_is_written_last_so_an_unfinished_record_is_never_read() {
    let mut s = store(Flash::new());
    s.save(&sample()).unwrap();
    let flash = s.into_inner();
    let mut torn = Flash::new();
    torn.data[4..64].copy_from_slice(&flash.data[4..64]);
    assert_eq!(store(torn).load(), StoredSettings::default());
}

#[test]
fn corruption_in_the_active_half_falls_back() {
    let mut flash = Flash::new();
    let mut s = store(flash);
    let mut older = sample();
    older.output.volume_limit_centi_db = -100;
    s.save(&older).unwrap();
    let mut newer = sample();
    newer.output.volume_limit_centi_db = -200;
    s.save(&newer).unwrap();
    flash = s.into_inner();

    let half1 = (SETTINGS.size / 2) as usize;
    let seq = |d: &[u8], o: usize| u32::from_le_bytes([d[o], d[o + 1], d[o + 2], d[o + 3]]);
    let newer_half = if seq(flash.data.as_slice(), half1 + 8) > seq(flash.data.as_slice(), 8) { half1 } else { 0 };
    flash.data[newer_half + 24] ^= 0xFF;
    assert_eq!(store(flash).load().output.volume_limit_centi_db, -100);
}

fn hex(bytes: &[u8]) -> std::string::String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

fn from_hex(text: &str) -> std::vec::Vec<u8> {
    (0..text.len()).step_by(2).map(|i| u8::from_str_radix(&text[i..i + 2], 16).unwrap()).collect()
}

#[test]
fn the_format_one_record_layout_is_pinned() {
    let v1_sample = from_hex(
        "03af096401e012010101ab0202003ce807d80402904ec3058f030001ab020200d00fe8079f0602904ec3058f030002000405e90101050602",
    );
    let v2_sample = from_hex(
        "03af096401e012010101ab0202003ce807d80402904ec3058f030001ab020200d00fe8079f0602904ec3058f030002000405e9010105060202010001",
    );
    let v3_sample = from_hex(
        "03af096401e012010101ab0202003ce807d80402904ec3058f030001ab020200d00fe8079f0602904ec3058f030002000405e90101050602020100010100000101b401c4130101040200000000000000",
    );
    let expected_v1 = StoredSettings {
        dsp: DspSettings::default(),
        dac_extras: DacExtras::default(),
        key_config: KeyConfig::default(),
        macros: [const { None }; MACRO_SLOTS as usize],
        combos: [None; COMBO_SLOTS as usize],
        paired_hosts: Vec::new(),
        serial_salt: 0,
        jack_settings: JackSettings::default(),
        hw_volume: HwVolumeSettings::default(),
        sound_engine: SoundEngineSettings::default(),
        hold_settings: HoldSettings::default(),
        ..sample()
    };
    let expected_v2 = StoredSettings {
        dsp: DspSettings { loudness: false, swap_channels: false, ..sample().dsp },
        dac_extras: DacExtras::default(),
        key_config: KeyConfig::default(),
        macros: [const { None }; MACRO_SLOTS as usize],
        combos: [None; COMBO_SLOTS as usize],
        paired_hosts: Vec::new(),
        serial_salt: 0,
        jack_settings: JackSettings::default(),
        hw_volume: HwVolumeSettings::default(),
        sound_engine: SoundEngineSettings::default(),
        hold_settings: HoldSettings::default(),
        ..sample()
    };
    let expected_v3 = StoredSettings {
        dsp: DspSettings { loudness: false, swap_channels: false, ..sample().dsp },
        dac_extras: DacExtras { stay_awake_while_active: false, ..sample().dac_extras },
        key_config: KeyConfig { combo_term_ms: KeyConfig::default().combo_term_ms, ..sample().key_config },
        combos: [None; COMBO_SLOTS as usize],
        paired_hosts: Vec::new(),
        serial_salt: 0,
        jack_settings: JackSettings::default(),
        hw_volume: HwVolumeSettings::default(),
        sound_engine: SoundEngineSettings::default(),
        hold_settings: HoldSettings::default(),
        ..sample()
    };
    assert_eq!(decode(1, &v1_sample), Some(expected_v1));
    assert_eq!(decode(2, &v2_sample), Some(expected_v2));
    assert_eq!(decode(3, &v3_sample), Some(expected_v3));
    let v4_default = from_hex("00000000000000000000000000000000000100000001c801b8173200000000000000000000000000000000");
    assert_eq!(decode(4, &v4_default), Some(StoredSettings::default()));
    let v5_default = from_hex("0000000000000000000000000000000000010000000100c801b8173200000000000000000000000000000000");
    assert_eq!(decode(5, &v5_default), Some(StoredSettings::default()));
    assert_eq!(decode(1, &from_hex("0000000000000000000000")), Some(StoredSettings::default()));
    assert_eq!(decode(2, &from_hex("000000000000000000000000000000")), Some(StoredSettings::default()));

    let mut out = [0u8; MAX_RECORD];
    let mut full = sample();
    full.dsp_extras = DspExtras { auto_level: true, auto_level_target_lufs: -15, subsonic_hz: 20, mono_bass_hz: 120 };
    full.eq_base = EqBaseSettings { enabled: true, profile: profile(120, 200) };
    full.tone_eq = ToneEqSettings { enabled: true, bass_centi_db: 200, treble_centi_db: -150, ..ToneEqSettings::default() };
    full.media_gestures = MediaGestures { enabled: true, ..MediaGestures::default() };
    let used = encode(&full, &mut out).unwrap();
    assert_eq!(decode(FORMAT, &out[..used]), Some(full));
    assert_eq!(decode(FORMAT + 1, &out[..used]), None);
    let used = encode(&StoredSettings::default(), &mut out).unwrap();
    assert_eq!(decode(FORMAT, &out[..used]), Some(StoredSettings::default()));
    assert!(!hex(&out[..used]).is_empty());
}

#[test]
fn a_record_in_an_unknown_format_is_skipped_and_never_read_as_this_format() {
    let mut s = store(Flash::new());
    let mut older = sample();
    older.output.volume_limit_centi_db = -100;
    s.save(&older).unwrap();
    let mut newer = sample();
    newer.output.volume_limit_centi_db = -200;
    s.save(&newer).unwrap();
    let mut flash = s.into_inner();
    let half1 = (SETTINGS.size / 2) as usize;
    flash.data[half1 + 4] = FORMAT + 1;
    let mut s = store(flash);
    assert_eq!(s.load().output.volume_limit_centi_db, -100);
    let mut third = sample();
    third.output.volume_limit_centi_db = -300;
    s.save(&third).unwrap();
    assert_eq!(s.load(), third);
}

#[test]
fn saving_identical_settings_does_not_erase_or_write_flash() {
    let mut s = store(Flash::new());
    let profile = sample();
    s.save(&profile).unwrap();
    let flash_before = s.into_inner();
    let snapshot = flash_before.data.clone();
    let mut s = store(flash_before);
    s.save(&profile).unwrap();
    let flash_after = s.into_inner();
    assert_eq!(flash_after.data, snapshot);
}

#[test]
fn flipping_format_byte_is_caught_by_crc() {
    let mut s = store(Flash::new());
    let mut first = sample();
    first.output.volume_limit_centi_db = -100;
    s.save(&first).unwrap();
    let mut second = sample();
    second.output.volume_limit_centi_db = -250;
    s.save(&second).unwrap();
    let mut flash = s.into_inner();
    let half1 = (SETTINGS.size / 2) as usize;
    flash.data[half1 + 4] = 6;
    assert_eq!(store(flash).load().output.volume_limit_centi_db, -100);
}

#[test]
fn v6_v7_and_v8_records_migrate_cleanly_to_v9_with_defaults() {
    let mut out = [0u8; MAX_RECORD];
    let def = StoredSettings::default();
    let v9_len = encode(&def, &mut out).unwrap();
    let mut tail = [0u8; 64];
    let tail_v9 =
        postcard::to_slice(&(def.jack_settings, def.hw_volume, def.sound_engine, def.hold_settings), &mut tail).unwrap().len();
    let v8_default = &out[..v9_len - tail_v9];
    assert_eq!(decode(8, v8_default), Some(def.clone()));
    let v6_default = &v8_default[..v8_default.len() - 2];
    assert_eq!(decode(6, v6_default), Some(def.clone()));
    assert_eq!(decode(7, v6_default), Some(def));
}

#[test]
fn full_capacity_v8_record_survives_round_trip_and_power_loss_mid_write() {
    let mut full = sample();
    full.paired_hosts.clear();
    for i in 0..4u8 {
        full.paired_hosts
            .push(PairedHost { pubkey: [0x10 + i; 32], label: heapless::String::try_from("Host-Device-Max-Label-24").unwrap() })
            .unwrap();
    }
    full.serial_salt = 0xDEAD_BEEF_CAFE_BABE;
    let mut out = [0u8; MAX_RECORD];
    let used = encode(&full, &mut out).unwrap();
    assert!(used <= MAX_RECORD);
    assert_eq!(decode(FORMAT, &out[..used]), Some(full.clone()));

    let base = sample();
    for budget in [0usize, 1, 2, 16, 48, used / 2, used + 12, used + 19] {
        let mut flash = Flash::new();
        let mut s = store(flash);
        s.save(&base).unwrap();
        flash = s.into_inner();
        flash.budget = Some(budget);
        let mut s = store(flash);
        assert!(s.save(&full).is_err(), "expected cut at budget {budget}");
        flash = s.into_inner();
        flash.budget = None;
        assert_eq!(store(flash).load(), base, "cut at budget {budget} corrupted prior record");
    }
    let mut s = store(Flash::new());
    s.save(&base).unwrap();
    s.save(&full).unwrap();
    assert_eq!(s.load(), full);
}

fn write_raw_record(flash: &mut Flash, half_index: usize, format: u8, seq: u32, payload: &[u8]) {
    let half_bytes = (SETTINGS.size / 2) as usize;
    let offset = half_index * half_bytes;
    let mut head = [0u8; 20];
    head[0..4].copy_from_slice(b"KSET");
    head[4] = format;
    head[8..12].copy_from_slice(&seq.to_le_bytes());
    head[12..16].copy_from_slice(&(payload.len() as u32).to_le_bytes());
    let covered = if format >= 7 { &head[4..16] } else { &head[8..16] };
    let crc = kumi_layout::crc32_update(kumi_layout::crc32_update(0xFFFF_FFFF, covered), payload) ^ 0xFFFF_FFFF;
    head[16..20].copy_from_slice(&crc.to_le_bytes());
    flash.data[offset..offset + SECTOR as usize].fill(0xFF);
    flash.data[offset..offset + 20].copy_from_slice(&head);
    flash.data[offset + 20..offset + 20 + payload.len()].copy_from_slice(payload);
}

fn encode_v8(settings: &StoredSettings) -> std::vec::Vec<u8> {
    let mut out = [0u8; MAX_RECORD];
    let v9_len = encode(settings, &mut out).unwrap();
    let mut tail = [0u8; 256];
    let tail_v9 = postcard::to_slice(
        &(settings.jack_settings, settings.hw_volume, settings.sound_engine, settings.hold_settings),
        &mut tail,
    )
    .unwrap()
    .len();
    out[..v9_len - tail_v9].to_vec()
}

#[test]
fn save_preserving_older_keeps_last_v8_sector_across_repeated_trial_saves_and_power_cuts() {
    let mut original = sample();
    original.jack_settings = JackSettings::default();
    original.hw_volume = HwVolumeSettings::default();
    original.sound_engine = SoundEngineSettings::default();
    original.hold_settings = HoldSettings::default();
    let v8_bytes = encode_v8(&original);

    let mut flash = Flash::new();
    write_raw_record(&mut flash, 0, 8, 10, &v8_bytes);
    write_raw_record(&mut flash, 1, 8, 11, &v8_bytes);
    let half1 = (SETTINGS.size / 2) as usize;
    let preserved_v8_half = flash.data[half1..half1 + SECTOR as usize].to_vec();

    let mut s = store(flash);
    assert_eq!(s.load(), original);

    let mut latest = original.clone();
    for step in 1..=5i16 {
        latest.hw_volume.hw_volume_centi_db = -step * 100;
        latest.sound_engine.dsee = step % 2 == 1;
        s.save_preserving_older(&latest).unwrap();
        assert_eq!(s.load(), latest);
    }

    let mut flash = s.into_inner();
    assert_eq!(flash.data[0..4], *b"KSET");
    assert_eq!(flash.data[4], FORMAT);
    assert_eq!(flash.data[half1..half1 + SECTOR as usize], preserved_v8_half);

    let mut v8_fallback = Flash::new();
    v8_fallback.data[half1..half1 + SECTOR as usize].copy_from_slice(&flash.data[half1..half1 + SECTOR as usize]);
    assert_eq!(store(v8_fallback).load(), original);

    for budget in [0usize, 1, 16, 64] {
        let mut cut_flash = Flash::new();
        cut_flash.data.copy_from_slice(&flash.data);
        cut_flash.budget = Some(budget);
        let mut s = store(cut_flash);
        let mut next = latest.clone();
        next.hw_volume.hw_volume_centi_db = -2500;
        assert!(s.save_preserving_older(&next).is_err());
        let mut after = s.into_inner();
        after.budget = None;
        assert_eq!(after.data[half1..half1 + SECTOR as usize], preserved_v8_half);
        let expected_after_cut = if budget == 0 { &latest } else { &original };
        assert_eq!(&store(after).load(), expected_after_cut);
    }

    let mut confirmed = store(flash);
    let mut post_confirm = latest.clone();
    post_confirm.hw_volume.hw_volume_centi_db = -3000;
    confirmed.save(&post_confirm).unwrap();
    flash = confirmed.into_inner();
    assert_eq!(flash.data[4], FORMAT);
    assert_eq!(flash.data[half1 + 4], FORMAT);
    assert_eq!(store(flash).load(), post_confirm);
}
