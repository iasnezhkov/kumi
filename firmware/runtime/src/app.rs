// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

use core::cell::{Cell, RefCell};
use core::future::Future;
use core::future::poll_fn;
use core::pin::pin;
use core::task::Poll;
use embassy_usb::class::hid::{self, HidProtocolMode, ReportId, RequestHandler};
#[cfg(not(feature = "webusb"))]
use embassy_usb::control::OutResponse;
#[cfg(feature = "webusb")]
use embassy_usb::control::{InResponse, OutResponse, Request, RequestType};
use embassy_usb_driver::{Endpoint, EndpointIn, EndpointOut};
use heapless::Deque;
use kumi_control::{AutoSave, Controls, SaveTrigger};
use kumi_icd::*;
use kumi_keymap::{Input, KeyboardReport, MouseReport, Output};
use kumi_runtime_core::{SETTINGS_SETTLE_MS, Storage};
use kumi_service::Provider;
use kumi_settings::StoredSettings;
use postcard_rpc::Topic;

use crate::{audio, board, uac, usb};

const MIRROR_QUEUE: usize = 8;
const RAM_BUILD: &str = if board::LAB { "ram-lab" } else { "ram" };
const SLOT_BUILD: &str = if board::LAB { "slot-lab" } else { "slot" };
const RELEASE_BUILD: Option<&str> = option_env!("KUMI_BUILD_NAME");
const PRESENCE_TIER2_HOLD_MS: u32 = 2_000;
const PRESENCE_PASSTHROUGH_HOLD_MS: u32 = 3_000;
const PRESENCE_TIER2_WINDOW_MS: u32 = 60_000;
const MOD_LSHIFT: u8 = 0x02;
const MOD_LALT: u8 = 0x04;
const KEY_ENTER: u8 = 0x28;
const KEY_BACKSPACE: u8 = 0x2A;
const KEY_SPACE: u8 = 0x2C;
const UNPLUG_PAUSE_PULSE_MS: u32 = 24;
const AUDIO_DIAG_COOLDOWN_MS: u32 = 2_000;
const EXPLICIT_SAVE_COOLDOWN_MS: u32 = 2_000;
const AUTH_FAIL_BACKOFF_MS: u32 = 500;

pub struct Shared {
    pub controls: RefCell<Controls>,
    pub status: Cell<KeyboardStatus>,
    keyboard: Cell<KeyboardReport>,
    kbd_consumer: Cell<u16>,
    headset_consumer: Cell<u16>,
    consumer: Cell<u16>,
    mouse: Cell<MouseReport>,
    reports: RefCell<Deque<(KeyboardReport, u16, MouseReport), 32>>,
    hid_resync: Cell<bool>,
    protocol: Cell<HidProtocolMode>,
    pub leds: Cell<u8>,
    idle: [Cell<u32>; 2],
    pub milliseconds: Cell<u32>,
    events: RefCell<Deque<KeyEvent, 32>>,
    subscribed: Cell<bool>,
    startup_log: Cell<bool>,
    dropped_events: Cell<u32>,
    bus_reset: Cell<bool>,
    pub usb_high_speed: Cell<bool>,
    pub storage: RefCell<Storage<board::Flash>>,
    autosave: RefCell<AutoSave>,
    explicit_save: Cell<bool>,
    pub settings_revision: Cell<u32>,
    pub configured: Cell<bool>,
    pub suspended: Cell<bool>,
    pub remote_wakeup_enabled: Cell<bool>,
    pub last_activity_ms: Cell<u32>,
    pub rpc_activity: Cell<u32>,
    flush: Cell<Option<SaveTrigger>>,
    safe_mode: bool,
    unlocked_until: Cell<Option<u32>>,
    tier2_until: Cell<Option<u32>>,
    auth_slot: Cell<Option<u8>>,
    auth_challenge: Cell<Option<[u8; 32]>>,
    entropy_pool: Cell<[u8; 32]>,
    entropy_counter: Cell<u32>,
    pub serial_salt: Cell<u64>,
    passthrough: Cell<bool>,
    chord_kind: Cell<u8>,
    chord_since_ms: Cell<u32>,
    chord_fired: Cell<bool>,
    hold_mode: Cell<HoldMode>,
    hold_blocked: Cell<u32>,
    hold_chord_since: Cell<Option<u32>>,
    hold_chord_swallow: Cell<bool>,
    hold_chord_buffered: Cell<Option<Input>>,
    hold_release_pending: Cell<bool>,
    unplug_pause_release_at: Cell<Option<u32>>,
    fault: Cell<Option<FaultKind>>,
    mirror: Cell<bool>,
    mirror_batch: RefCell<heapless::Vec<u8, BYTE_BLOCK>>,
    mirror_at: Cell<u32>,
    mirrored: RefCell<Deque<ByteBlock, MIRROR_QUEUE>>,
    uart_tx: RefCell<Deque<u8, 128>>,
    last_impedance_ms: Cell<Option<u32>>,
    last_test_tone_ms: Cell<Option<u32>>,
    last_explicit_save_ms: Cell<Option<u32>>,
    last_auth_fail_ms: Cell<Option<u32>>,
    pub audio: RefCell<audio::Bench>,
    pub uac: RefCell<uac::Function>,
}

impl Shared {
    pub fn new(
        settings: StoredSettings,
        storage: Storage<board::Flash>,
        safe_mode: bool,
        audio: kumi_audio::uac2::Config,
    ) -> Self {
        let initial_eq = settings.active_eq;
        let initial_salt = settings.serial_salt;
        let mut uac = uac::Function::new(audio);
        uac.set_eq_active(initial_eq);
        Self {
            controls: RefCell::new(Controls::new(settings)),
            status: Cell::new(KeyboardStatus::default()),
            keyboard: Cell::new(KeyboardReport::default()),
            kbd_consumer: Cell::new(0),
            headset_consumer: Cell::new(0),
            consumer: Cell::new(0),
            mouse: Cell::new(MouseReport::default()),
            reports: RefCell::new(Deque::new()),
            hid_resync: Cell::new(false),
            protocol: Cell::new(HidProtocolMode::Report),
            leds: Cell::new(0),
            idle: [Cell::new(u32::MAX), Cell::new(u32::MAX)],
            milliseconds: Cell::new(0),
            events: RefCell::new(Deque::new()),
            subscribed: Cell::new(false),
            startup_log: Cell::new(false),
            dropped_events: Cell::new(0),
            bus_reset: Cell::new(false),
            usb_high_speed: Cell::new(false),
            storage: RefCell::new(storage),
            autosave: RefCell::new(AutoSave::new(SETTINGS_SETTLE_MS)),
            explicit_save: Cell::new(false),
            settings_revision: Cell::new(1),
            configured: Cell::new(false),
            suspended: Cell::new(false),
            remote_wakeup_enabled: Cell::new(false),
            last_activity_ms: Cell::new((crate::board::monotonic_us() / 1_000) as u32),
            rpc_activity: Cell::new(0),
            flush: Cell::new(None),
            safe_mode,
            unlocked_until: Cell::new(None),
            tier2_until: Cell::new(None),
            auth_slot: Cell::new(None),
            auth_challenge: Cell::new(None),
            entropy_pool: Cell::new([0u8; 32]),
            entropy_counter: Cell::new(0),
            serial_salt: Cell::new(initial_salt),
            passthrough: Cell::new(false),
            chord_kind: Cell::new(0),
            chord_since_ms: Cell::new(0),
            chord_fired: Cell::new(false),
            hold_mode: Cell::new(HoldMode::Off),
            hold_blocked: Cell::new(0),
            hold_chord_since: Cell::new(None),
            hold_chord_swallow: Cell::new(false),
            hold_chord_buffered: Cell::new(None),
            hold_release_pending: Cell::new(false),
            unplug_pause_release_at: Cell::new(None),
            fault: Cell::new(None),
            mirror: Cell::new(false),
            mirror_batch: RefCell::new(heapless::Vec::new()),
            mirror_at: Cell::new(0),
            mirrored: RefCell::new(Deque::new()),
            uart_tx: RefCell::new(Deque::new()),
            last_impedance_ms: Cell::new(None),
            last_test_tone_ms: Cell::new(None),
            last_explicit_save_ms: Cell::new(None),
            last_auth_fail_ms: Cell::new(None),
            audio: RefCell::new(audio::Bench::new()),
            uac: RefCell::new(uac),
        }
    }

    pub fn safe_mode(&self) -> bool {
        self.safe_mode
    }

    pub fn touch_activity(&self) {
        self.last_activity_ms.set((crate::board::monotonic_us() / 1_000) as u32);
    }

    pub fn has_pending_work(&self) -> bool {
        self.startup_log.get()
            || !self.uart_tx.borrow().is_empty()
            || !self.reports.borrow().is_empty()
            || !self.events.borrow().is_empty()
            || !self.mirrored.borrow().is_empty()
    }

    pub fn has_pending_hid_reports(&self) -> bool {
        !self.reports.borrow().is_empty()
    }

    pub fn hold_mode(&self) -> HoldMode {
        self.hold_mode.get()
    }

    pub fn hold_chord_active(&self) -> bool {
        self.hold_chord_since.get().is_some()
    }

    pub fn take_hold_release_pending(&self) -> bool {
        self.hold_release_pending.replace(false)
    }

    pub fn note_hold_blocked(&self) {
        self.hold_blocked.set(self.hold_blocked.get().saturating_add(1));
    }

    pub fn hold_status(&self) -> HoldStatus {
        HoldStatus { mode: self.hold_mode.get(), blocked_events: self.hold_blocked.get() }
    }

    pub fn set_hold_mode_internal(&self, mode: HoldMode) {
        let prev = self.hold_mode.replace(mode);
        if prev != mode && mode != HoldMode::Off {
            self.hold_blocked.set(0);
        }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn toggle_hold_mode(&self) -> HoldMode {
        let next = if self.hold_mode.get() == HoldMode::Off {
            let def = self.controls.borrow().hold_settings().default_mode;
            if def == HoldMode::Off { HoldMode::TransportOnly } else { def }
        } else {
            HoldMode::Off
        };
        self.set_hold_mode_internal(next);
        next
    }

    pub fn clear_hid_outputs(&self) {
        self.headset_consumer.set(0);
        self.report(&Output::default());
    }

    pub fn clear_headset_button(&self) {
        if self.headset_consumer.replace(0) != 0 {
            self.sync_headset_consumer();
        }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn set_headset_button(&self, event: kumi_audio::jack::HeadsetEvent) {
        match event {
            kumi_audio::jack::HeadsetEvent::Released(_) => {
                self.clear_headset_button();
            }
            kumi_audio::jack::HeadsetEvent::Pressed(btn) => {
                if !self.configured.get()
                    || self.suspended.get()
                    || self.protocol.get() != HidProtocolMode::Report
                    || self.unplug_pause_pending()
                {
                    return;
                }
                if self.hold_mode.get() == HoldMode::FullLock {
                    self.note_hold_blocked();
                    return;
                }
                self.touch_activity();
                if matches!(btn, kumi_audio::jack::HeadsetButton::VolumeUp | kumi_audio::jack::HeadsetButton::VolumeDown)
                    && self.controls.borrow().hw_volume().intercept_consumer_volume
                {
                    let sign = if btn == kumi_audio::jack::HeadsetButton::VolumeUp { 1 } else { -1 };
                    self.adjust_hw_volume(sign);
                    return;
                }
                self.headset_consumer.set(btn.consumer_usage());
                self.sync_headset_consumer();
            }
        }
    }

    fn sync_headset_consumer(&self) {
        let effective = if self.kbd_consumer.get() != 0 || self.unplug_pause_pending() {
            self.kbd_consumer.get()
        } else {
            self.headset_consumer.get()
        };
        if effective == self.consumer.get() {
            return;
        }
        self.consumer.set(effective);
        let kbd = self.keyboard.get();
        let mouse = MouseReport { buttons: self.mouse.get().buttons, dx: 0, dy: 0, wheel: 0 };
        let mut reports = self.reports.borrow_mut();
        if reports.push_back((kbd, effective, mouse)).is_err() {
            reports.clear();
            let _ = reports.push_back((KeyboardReport::default(), 0, MouseReport::default()));
            let _ = reports.push_back((kbd, effective, mouse));
            let mut status = self.status.get();
            status.bad_frames = status.bad_frames.wrapping_add(1);
            self.status.set(status);
        }
    }
}

#[derive(Clone, Copy, Eq, PartialEq)]
pub enum HoldChordAction {
    Pass,
    Swallow,
    Replay(Input),
    Toggled,
}

impl Shared {
    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn poll_hold_chord(&self, input: &Input, mono_ms: u32) -> HoldChordAction {
        let kbd = &input.keyboard;
        let settings = self.controls.borrow().hold_settings();
        let empty = kbd.modifiers == 0 && kbd.keys == [0; 6];
        if self.hold_chord_swallow.get() {
            if empty {
                self.hold_chord_swallow.set(false);
            }
            return HoldChordAction::Swallow;
        }
        let (req_mod, req_key) = match settings.chord {
            HoldChord::AltEnter => (MOD_LALT, KEY_ENTER),
            HoldChord::AltBackspace => (MOD_LALT, KEY_BACKSPACE),
            HoldChord::ShiftEnter => (MOD_LSHIFT, KEY_ENTER),
            HoldChord::Disabled => {
                self.hold_chord_since.set(None);
                let buffered = self.hold_chord_buffered.take();
                return match buffered {
                    Some(prev) => HoldChordAction::Replay(prev),
                    None => HoldChordAction::Pass,
                };
            }
        };
        let other_keys = kbd.keys.iter().any(|&k| k != 0 && k != req_key);
        let matched = kbd.modifiers == req_mod && kbd.keys.contains(&req_key) && !other_keys;
        if !matched {
            self.hold_chord_since.set(None);
            return match self.hold_chord_buffered.take() {
                Some(prev) => HoldChordAction::Replay(prev),
                None => HoldChordAction::Pass,
            };
        }
        let Some(since) = self.hold_chord_since.get() else {
            if self.keyboard.get().keys.contains(&req_key) {
                return HoldChordAction::Pass;
            }
            self.hold_chord_since.set(Some(mono_ms));
            self.hold_chord_buffered.set(Some(*input));
            return HoldChordAction::Swallow;
        };
        if mono_ms.wrapping_sub(since) >= u32::from(settings.chord_hold_ms) {
            self.hold_chord_since.set(None);
            self.hold_chord_buffered.set(None);
            self.hold_chord_swallow.set(true);
            self.toggle_hold_mode();
            return HoldChordAction::Toggled;
        }
        HoldChordAction::Swallow
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn trigger_unplug_pause(&self, mono_ms: u32) {
        if !self.configured.get() || self.suspended.get() || self.protocol.get() != HidProtocolMode::Report {
            return;
        }
        let out = Output {
            keyboard: self.keyboard.get(),
            consumer: kumi_keymap::CONSUMER_PAUSE,
            mouse: self.mouse.get(),
            ..Output::default()
        };
        self.report(&out);
        self.unplug_pause_release_at.set(Some(mono_ms.wrapping_add(UNPLUG_PAUSE_PULSE_MS)));
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn tick_unplug_pause(&self, mono_ms: u32) -> bool {
        if let Some(at) = self.unplug_pause_release_at.get()
            && mono_ms.wrapping_sub(at) < 0x8000_0000
        {
            self.unplug_pause_release_at.set(None);
            if self.consumer.get() == kumi_keymap::CONSUMER_PAUSE {
                let out = Output { keyboard: self.keyboard.get(), consumer: 0, mouse: self.mouse.get(), ..Output::default() };
                self.report(&out);
            }
            return true;
        }
        false
    }

    pub fn unplug_pause_pending(&self) -> bool {
        self.unplug_pause_release_at.get().is_some()
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn adjust_hw_volume(&self, delta_sign: i16) {
        let mut controls = self.controls.borrow_mut();
        let mut hw = controls.hw_volume();
        let auto_status = self.uac.borrow().jack_auto_status(&controls);
        let current = auto_status.effective_hw_volume_centi_db;
        let step = i32::from(hw.step_centi_db) * i32::from(delta_sign);
        let max_vol = auto_status.effective_limit_centi_db;
        let next = (i32::from(current) + step).clamp(i32::from(HW_VOLUME_MIN_CENTI_DB), i32::from(max_vol)) as i16;
        if next == current && hw.hw_volume_centi_db == next {
            return;
        }
        hw.hw_volume_centi_db = next;
        let tier = self.uac.borrow().current_tier();
        if hw.remember_per_tier
            && let Some(idx) = tier.index()
        {
            hw.tier_volume_centi_db[idx] = Some(next);
        }
        let _ = controls.set_hw_volume(hw);
        drop(controls);
        self.uac.borrow_mut().set_runtime_hw_volume(next);
    }

    pub fn developer(&self) -> Ack {
        match self.unlocked_until.get() {
            Some(until) if until.wrapping_sub(self.milliseconds.get()) as i32 > 0 => Ok(()),
            _ => Err(CaseError::NotUnlocked),
        }
    }

    fn unlock(&self, seconds: u16) {
        self.unlocked_until.set(Some(self.milliseconds.get().wrapping_add(1000 * u32::from(seconds))));
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn mono_ms(&self) -> u32 {
        (board::monotonic_us() / 1_000) as u32
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn clear_presence(&self) {
        self.tier2_until.set(None);
        self.chord_kind.set(0);
        self.chord_fired.set(false);
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn clear_auth_session(&self) {
        self.auth_slot.set(None);
        self.auth_challenge.set(None);
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn next_random_bytes(&self) -> [u8; 32] {
        let count = self.entropy_counter.get().wrapping_add(1);
        self.entropy_counter.set(count);
        let inputs = board::entropy_inputs(count);
        let mut pool = self.entropy_pool.get();
        let out = kumi_boot_core::mix_entropy(&mut pool, &inputs);
        self.entropy_pool.set(pool);
        out
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn tier1_authorized(&self) -> bool {
        board::raw_access() || self.auth_slot.get().is_some() || self.tier2_remaining_ms(self.mono_ms()) > 0
    }

    pub fn passthrough(&self) -> bool {
        self.passthrough.get()
    }

    pub fn presence_chord_active(&self) -> bool {
        self.chord_kind.get() != 0
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn remaining_ms(until: Option<u32>, now_ms: u32) -> u32 {
        match until {
            Some(deadline) => {
                let delta = deadline.wrapping_sub(now_ms) as i32;
                if delta > 0 { delta as u32 } else { 0 }
            }
            None => 0,
        }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn tier2_remaining_ms(&self, now_ms: u32) -> u32 {
        let rem = Self::remaining_ms(self.tier2_until.get(), now_ms);
        if rem == 0 {
            self.tier2_until.set(None);
        }
        rem
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn presence_status(&self) -> PresenceStatus {
        let now_ms = self.mono_ms();
        let t2 = self.tier2_remaining_ms(now_ms);
        let (tier, remaining_ms) = if t2 > 0 {
            (2, t2)
        } else if board::raw_access() {
            (2, PRESENCE_TIER2_WINDOW_MS)
        } else if self.auth_slot.get().is_some() {
            (1, 0)
        } else {
            (0, 0)
        };
        PresenceStatus { tier, remaining_ms, passthrough: self.passthrough.get() }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn consume_tier2(&self) -> Ack {
        if board::raw_access() {
            return Ok(());
        }
        let now_ms = self.mono_ms();
        if self.tier2_remaining_ms(now_ms) == 0 {
            return Err(CaseError::PresenceRequired);
        }
        self.tier2_until.set(None);
        Ok(())
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn poll_presence(&self, kbd: &KeyboardReport, now_ms: u32) {
        let has_shift = kbd.modifiers & MOD_LSHIFT != 0;
        let has_enter = kbd.keys.contains(&KEY_ENTER);
        let has_bs = kbd.keys.contains(&KEY_BACKSPACE);
        let has_space = kbd.keys.contains(&KEY_SPACE);
        let kind = if has_shift && has_bs && has_space && !has_enter {
            3
        } else if has_shift && has_bs && !has_enter && !has_space {
            2
        } else {
            0
        };
        if kind == 0 {
            self.chord_kind.set(0);
            self.chord_fired.set(false);
            return;
        }
        if kind != self.chord_kind.get() {
            self.chord_kind.set(kind);
            self.chord_since_ms.set(now_ms);
            self.chord_fired.set(false);
            return;
        }
        if self.chord_fired.get() {
            return;
        }
        let hold_ms = if kind == 2 { PRESENCE_TIER2_HOLD_MS } else { PRESENCE_PASSTHROUGH_HOLD_MS };
        if now_ms.wrapping_sub(self.chord_since_ms.get()) < hold_ms {
            return;
        }
        self.chord_fired.set(true);
        if kind == 2 {
            self.tier2_until.set(Some(now_ms.wrapping_add(PRESENCE_TIER2_WINDOW_MS)));
        } else {
            self.passthrough.set(!self.passthrough.get());
        }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    pub fn report_passthrough(&self, input: &kumi_keymap::Input) {
        let mut consumer = 0u16;
        for (bit, &usage) in kumi_keymap::STOCK_CONSUMER_USAGES.iter().enumerate() {
            if usage != 0 && (input.consumer_bits & (1u8 << bit)) != 0 {
                consumer = usage;
                break;
            }
        }
        let out = Output { keyboard: input.keyboard, consumer, ..Output::default() };
        self.report(&out);
    }

    pub fn mirror_byte(&self, byte: u8) {
        if !self.mirror.get() {
            return;
        }
        let full = {
            let mut batch = self.mirror_batch.borrow_mut();
            let _ = batch.push(byte);
            batch.is_full()
        };
        self.mirror_at.set(self.milliseconds.get());
        if full {
            self.flush_mirror();
        }
    }

    pub fn flush_mirror(&self) {
        let bytes = core::mem::take(&mut *self.mirror_batch.borrow_mut());
        if !bytes.is_empty() && self.mirrored.borrow_mut().push_back(ByteBlock { bytes }).is_err() {
            self.dropped_events.set(self.dropped_events.get().saturating_add(1));
        }
    }

    pub fn tick_mirror(&self) {
        if self.milliseconds.get() != self.mirror_at.get() {
            self.flush_mirror();
        }
        if self.mirror.get() && self.developer().is_err() {
            self.flush_mirror();
            self.mirror.set(false);
        }
    }

    fn stop_mirror(&self) {
        self.mirror.set(false);
        self.mirror_batch.borrow_mut().clear();
        self.mirrored.borrow_mut().clear();
    }

    pub fn pop_uart_tx(&self) -> Option<u8> {
        self.uart_tx.borrow_mut().pop_front()
    }

    pub fn note_changes(&self) -> (bool, bool) {
        let explicit = self.explicit_save.replace(false);
        let mut controls = self.controls.borrow_mut();
        let dirty = controls.dirty();
        let keymap_dirty = controls.take_keymap_dirty();
        if !dirty && !explicit && !keymap_dirty {
            return (false, false);
        }
        if dirty {
            controls.clear_dirty();
            self.autosave.borrow_mut().record(self.milliseconds.get());
        }
        let active_eq = controls.active_eq();
        drop(controls);
        self.settings_revision.set(self.settings_revision.get().wrapping_add(1));
        let mut uac = self.uac.borrow_mut();
        if !uac.present() || uac.ota_silenced() {
            uac.set_eq_active(active_eq);
        }
        (true, keymap_dirty)
    }

    pub fn autosave_pending(&self) -> bool {
        self.autosave.borrow().pending()
    }

    pub fn take_flush(&self) -> SaveTrigger {
        self.flush.take().unwrap_or(SaveTrigger::Tick)
    }

    pub fn persist_settings(&self, trigger: SaveTrigger, streaming: bool) -> bool {
        if self.safe_mode
            || (streaming && matches!(trigger, SaveTrigger::Tick))
            || !self.autosave.borrow().due(self.milliseconds.get(), trigger)
        {
            return false;
        }
        let controls = self.controls.borrow();
        if self.storage.borrow_mut().save(controls.settings()) != Err(CaseError::Busy) {
            self.autosave.borrow_mut().saved();
            return true;
        }
        false
    }

    pub fn apply_case_hotkeys(&self, hotkeys: &[CaseHotkey]) -> bool {
        let mut hold_toggled = false;
        for &hotkey in hotkeys {
            match hotkey {
                CaseHotkey::ToggleMute => {
                    self.uac.borrow_mut().toggle_local_mute();
                }
                CaseHotkey::CycleEq => {
                    let mut controls = self.controls.borrow_mut();
                    let current = controls.active_eq();
                    let start = current.map_or(0, |slot| slot + 1);
                    let mut next = None;
                    for slot in start..EQ_SLOTS {
                        if controls.eq(slot).ok().flatten().is_some() {
                            next = Some(slot);
                            break;
                        }
                    }
                    let _ = controls.select_eq(next);
                    drop(controls);
                    self.uac.borrow_mut().set_manual_eq_override();
                }
                CaseHotkey::CycleFilter => {
                    let mut controls = self.controls.borrow_mut();
                    let mut out = controls.output();
                    out.filter = match out.filter {
                        DacFilter::FastLowLatency => DacFilter::FastPhaseCompensated,
                        DacFilter::FastPhaseCompensated => DacFilter::SlowLowLatency,
                        DacFilter::SlowLowLatency => DacFilter::SlowPhaseCompensated,
                        DacFilter::SlowPhaseCompensated => DacFilter::NonOversampling,
                        DacFilter::NonOversampling => DacFilter::FastLowLatency,
                    };
                    let _ = controls.set_output(out);
                }
                CaseHotkey::CycleCrossfeed => {
                    let mut controls = self.controls.borrow_mut();
                    let mut dsp = controls.dsp();
                    dsp.crossfeed = match dsp.crossfeed {
                        CrossfeedMode::Off => CrossfeedMode::Subtle,
                        CrossfeedMode::Subtle => CrossfeedMode::Natural,
                        CrossfeedMode::Natural => CrossfeedMode::Strong,
                        CrossfeedMode::Strong => CrossfeedMode::Off,
                    };
                    let _ = controls.set_dsp(dsp);
                }
                CaseHotkey::ToggleLimiter => {
                    let mut controls = self.controls.borrow_mut();
                    let mut dsp = controls.dsp();
                    dsp.limiter = !dsp.limiter;
                    let _ = controls.set_dsp(dsp);
                }
                CaseHotkey::ToggleMono => {
                    let mut controls = self.controls.borrow_mut();
                    let mut dsp = controls.dsp();
                    dsp.mono = !dsp.mono;
                    let _ = controls.set_dsp(dsp);
                }
                CaseHotkey::ToggleLineOut => {
                    let mut controls = self.controls.borrow_mut();
                    let mut extras = controls.dac_extras();
                    let effective_limit = self.uac.borrow().jack_auto_status(&controls).effective_limit_centi_db;
                    if extras.line_out || effective_limit >= 0 {
                        extras.line_out = !extras.line_out;
                        let _ = controls.set_dac_extras(extras);
                    }
                }
                CaseHotkey::ToggleLoudness => {
                    let mut controls = self.controls.borrow_mut();
                    let mut dsp = controls.dsp();
                    dsp.loudness = !dsp.loudness;
                    let _ = controls.set_dsp(dsp);
                }
                CaseHotkey::HwVolumeUp => {
                    self.adjust_hw_volume(1);
                }
                CaseHotkey::HwVolumeDown => {
                    self.adjust_hw_volume(-1);
                }
                CaseHotkey::CycleHold => {
                    self.toggle_hold_mode();
                    hold_toggled = true;
                }
                CaseHotkey::ToggleCapsWord => {}
            }
        }
        hold_toggled
    }

    pub fn report(&self, output: &Output) {
        if self.subscribed.get() {
            for event in &output.events {
                if self.events.borrow_mut().push_back(*event).is_err() {
                    self.dropped_events.set(self.dropped_events.get().saturating_add(1));
                }
            }
        }
        self.kbd_consumer.set(output.consumer);
        let effective_consumer =
            if output.consumer != 0 || self.unplug_pause_pending() { output.consumer } else { self.headset_consumer.get() };
        let mouse_changed = output.mouse.buttons != self.mouse.get().buttons || output.mouse.has_motion();
        if output.keyboard == self.keyboard.get() && effective_consumer == self.consumer.get() && !mouse_changed {
            return;
        }
        self.keyboard.set(output.keyboard);
        self.consumer.set(effective_consumer);
        self.mouse.set(MouseReport { buttons: output.mouse.buttons, dx: 0, dy: 0, wheel: 0 });
        let mut reports = self.reports.borrow_mut();
        if reports.push_back((output.keyboard, effective_consumer, output.mouse)).is_err() {
            reports.clear();
            let _ = reports.push_back((KeyboardReport::default(), 0, MouseReport::default()));
            let _ = reports.push_back((output.keyboard, effective_consumer, output.mouse));
            let mut status = self.status.get();
            status.bad_frames = status.bad_frames.wrapping_add(1);
            self.status.set(status);
        }
    }
}

pub struct HidControl<'a>(pub &'a Shared, pub &'a usb::State, pub bool);

pub struct Lifecycle<'a>(pub &'a Shared);

impl embassy_usb::Handler for Lifecycle<'_> {
    fn reset(&mut self) {
        self.0.protocol.set(HidProtocolMode::Report);
        self.0.leds.set(0);
        self.0.idle.iter().for_each(|idle| idle.set(u32::MAX));
        self.0.reports.borrow_mut().clear();
        self.0.hid_resync.set(false);
        self.0.subscribed.set(false);
        self.0.events.borrow_mut().clear();
        self.0.startup_log.set(false);
        self.0.bus_reset.set(true);
        self.0.configured.set(false);
        self.0.suspended.set(false);
        self.0.remote_wakeup_enabled.set(false);
        self.0.flush.set(Some(SaveTrigger::LinkDown));
        self.0.unlocked_until.set(None);
        self.0.clear_presence();
        self.0.clear_auth_session();
        self.0.hold_chord_since.set(None);
        self.0.hold_chord_swallow.set(false);
        self.0.hold_chord_buffered.set(None);
        self.0.hold_release_pending.set(false);
        if self.0.headset_consumer.replace(0) != 0 || self.0.kbd_consumer.replace(0) != 0 {
            self.0.consumer.set(0);
            self.0.hid_resync.set(true);
        }
        if self.0.unplug_pause_release_at.take().is_some() && self.0.consumer.get() == kumi_keymap::CONSUMER_PAUSE {
            self.0.consumer.set(0);
            self.0.hid_resync.set(true);
        }
        self.0.stop_mirror();
        self.0.uart_tx.borrow_mut().clear();
        #[cfg(feature = "lab")]
        crate::lab::usb(crate::lab::usb_event::RESET);
    }

    fn configured(&mut self, configured: bool) {
        self.0.configured.set(configured);
        #[cfg(feature = "lab")]
        crate::lab::usb(if configured { crate::lab::usb_event::CONFIGURED } else { crate::lab::usb_event::DECONFIGURED });
    }

    fn suspended(&mut self, suspended: bool) {
        self.0.suspended.set(suspended);
        #[cfg(feature = "lab")]
        crate::lab::usb(if suspended { crate::lab::usb_event::SUSPEND } else { crate::lab::usb_event::RESUME });
        if suspended {
            self.0.clear_presence();
            self.0.hold_chord_since.set(None);
            self.0.hold_chord_swallow.set(false);
            self.0.hold_chord_buffered.set(None);
            if self.0.headset_consumer.replace(0) != 0 && self.0.kbd_consumer.get() == 0 {
                self.0.consumer.set(0);
                self.0.hid_resync.set(true);
            }
            if self.0.unplug_pause_release_at.take().is_some() && self.0.consumer.get() == kumi_keymap::CONSUMER_PAUSE {
                self.0.consumer.set(0);
                self.0.hid_resync.set(true);
            }
            let mut reports = self.0.reports.borrow_mut();
            if !reports.is_empty() {
                reports.clear();
                self.0.hid_resync.set(true);
            }
            drop(reports);
            self.0.flush.set(Some(SaveTrigger::Sleeping));
        }
    }

    fn remote_wakeup_enabled(&mut self, enabled: bool) {
        self.0.remote_wakeup_enabled.set(enabled);
    }

    #[cfg(feature = "webusb")]
    #[unsafe(link_section = ".text.cold")]
    fn control_in<'a>(&mut self, req: Request, buf: &'a mut [u8]) -> Option<InResponse<'a>> {
        const WEBUSB_URL: &[u8] = b"\x1b\x03\x01nonbiri.dev/mindone/case";
        if req.request_type == RequestType::Vendor && req.request == 0x21 && req.index == 2 && req.value == 1 {
            let n = WEBUSB_URL.len().min(usize::from(req.length)).min(buf.len());
            buf[..n].copy_from_slice(&WEBUSB_URL[..n]);
            return Some(InResponse::Accepted(&buf[..n]));
        }
        None
    }
}

impl RequestHandler for HidControl<'_> {
    #[unsafe(link_section = ".text.cold")]
    fn get_report(&mut self, id: ReportId, buf: &mut [u8]) -> Option<usize> {
        let keyboard = self.0.keyboard.get();
        let report = kumi_keymap::hid::keyboard_report(&keyboard);
        let boot = kumi_keymap::hid::boot_keyboard_report(&keyboard);
        let consumer = kumi_keymap::hid::consumer_report(self.0.consumer.get());
        let mouse = kumi_keymap::hid::mouse_report(&self.0.mouse.get());
        let leds = [1, self.0.leds.get()];
        let data: &[u8] = match id {
            ReportId::In(0 | 1) if self.0.protocol.get() == HidProtocolMode::Boot => &boot,
            ReportId::In(1) => &report,
            ReportId::In(2) => &consumer,
            ReportId::In(3) if self.2 => &mouse,
            ReportId::Out(0 | 1) if self.0.protocol.get() == HidProtocolMode::Boot => &leds[1..],
            ReportId::Out(1) => &leds,
            _ => return None,
        };
        buf.get_mut(..data.len())?.copy_from_slice(data);
        Some(data.len())
    }

    #[unsafe(link_section = ".text.cold")]
    fn set_report(&mut self, id: ReportId, data: &[u8]) -> OutResponse {
        let leds = match (self.0.protocol.get(), id, data) {
            (HidProtocolMode::Boot, ReportId::Out(0 | 1), [leds]) => *leds,
            (HidProtocolMode::Report, ReportId::Out(1), [1, leds]) => *leds,
            _ => return OutResponse::Rejected,
        };
        if leds & !0x1f == 0 {
            self.0.leds.set(leds);
            OutResponse::Accepted
        } else {
            OutResponse::Rejected
        }
    }

    fn get_protocol(&self) -> HidProtocolMode {
        self.0.protocol.get()
    }

    fn set_protocol(&mut self, mode: HidProtocolMode) -> OutResponse {
        if mode != self.0.protocol.get() {
            self.1.cancel_endpoint(0x81.into());
        }
        self.0.protocol.set(mode);
        OutResponse::Accepted
    }

    fn get_idle_ms(&mut self, id: Option<ReportId>) -> Option<u32> {
        match id {
            None | Some(ReportId::In(0 | 1)) => Some(self.0.idle[0].get()),
            Some(ReportId::In(2)) => Some(self.0.idle[1].get()),
            _ => None,
        }
    }

    fn set_idle_ms(&mut self, id: Option<ReportId>, duration_ms: u32) {
        match id {
            None => self.0.idle.iter().for_each(|idle| idle.set(duration_ms)),
            Some(ReportId::In(0 | 1)) => self.0.idle[0].set(duration_ms),
            Some(ReportId::In(2)) => self.0.idle[1].set(duration_ms),
            _ => {}
        }
    }
}

struct Services<'a> {
    shared: &'a Shared,
    jedec: [u8; 3],
    volume_limit: i16,
    measured_impedance: Option<ImpedanceReport>,
}

impl Services<'_> {
    fn storage(&self) -> core::cell::RefMut<'_, Storage<board::Flash>> {
        self.shared.storage.borrow_mut()
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn persist_immediate_or_defer(&mut self, controls: &mut Controls) -> Ack {
        if self.shared.safe_mode() || !self.storage().writable() {
            return Ok(());
        }
        if self.shared.uac.borrow().audio_status().stream.is_some() {
            self.shared.autosave.borrow_mut().record(self.shared.milliseconds.get());
            return Ok(());
        }
        self.storage().save(controls.settings())?;
        controls.clear_dirty();
        self.shared.autosave.borrow_mut().saved();
        Ok(())
    }
}

impl Provider for Services<'_> {
    fn diagnostics(&mut self) -> CaseResult<Diagnostics> {
        let streaming = self.shared.uac.borrow().audio_status().stream.is_some();
        Ok(board::diagnostics(self.shared.milliseconds.get(), self.shared.dropped_events.get(), || {
            if streaming { self.storage().cached_logged_crash() } else { self.storage().logged_crash() }
        }))
    }

    fn telemetry(&mut self) -> TelemetryResult {
        Ok(board::telemetry(self.shared.milliseconds.get()))
    }

    fn presence(&mut self) -> PresenceStatus {
        self.shared.presence_status()
    }

    fn require_tier1(&mut self) -> Ack {
        if self.shared.tier1_authorized() { Ok(()) } else { Err(CaseError::PresenceRequired) }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_status(&mut self, controls: &Controls) -> AuthStatus {
        let mut hosts = heapless::Vec::new();
        for (idx, host) in controls.paired_hosts().iter().enumerate() {
            let _ = hosts.push(PairedHostInfo {
                slot: idx as u8,
                fingerprint: kumi_boot_core::pubkey_fingerprint(&host.pubkey),
                label: host.label.clone(),
            });
        }
        let paired_slot = self.shared.auth_slot.get();
        AuthStatus { session_paired: paired_slot.is_some(), paired_slot, hosts }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_pair(&mut self, controls: &mut Controls, request: PairHostRequest) -> SlotIndexResult {
        if !kumi_boot_core::valid_verifying_key(&request.pubkey) {
            return Err(CaseError::InvalidArgument);
        }
        let exists = controls.paired_hosts().iter().any(|h| h.pubkey == request.pubkey);
        if !exists && controls.paired_hosts().len() >= MAX_PAIRED_HOSTS {
            return Err(CaseError::StorageFull);
        }
        self.shared.consume_tier2()?;
        let slot = controls.pair_host(request.pubkey, request.label)?;
        if let Err(err) = self.persist_immediate_or_defer(controls) {
            if !exists {
                let _ = controls.revoke_host(slot);
            }
            return Err(err);
        }
        self.shared.auth_slot.set(Some(slot));
        self.shared.auth_challenge.set(None);
        Ok(slot)
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_challenge(&mut self) -> AuthChallengeResult {
        let nonce = self.shared.next_random_bytes();
        self.shared.auth_challenge.set(Some(nonce));
        Ok(AuthChallenge { nonce })
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_verify(&mut self, controls: &Controls, request: AuthVerifyRequest) -> SlotIndexResult {
        let now_ms = self.shared.mono_ms();
        if self.shared.last_auth_fail_ms.get().is_some_and(|prev| now_ms.wrapping_sub(prev) < AUTH_FAIL_BACKOFF_MS) {
            return Err(CaseError::Busy);
        }
        let Some(nonce) = self.shared.auth_challenge.take() else {
            self.shared.auth_slot.set(None);
            return Err(CaseError::PresenceRequired);
        };
        let streaming = self.shared.uac.borrow().audio_status().stream.is_some();
        if streaming && self.shared.auth_slot.get().is_none() {
            return Err(CaseError::Busy);
        }
        let sig = request.signature_bytes();
        let previous = board::cpu_profile();
        if !streaming {
            board::set_cpu_profile(kumi_chip::power::CpuProfile::Turbo360);
        }
        let mut matched = None;
        for (idx, host) in controls.paired_hosts().iter().enumerate() {
            board::kick_watchdog();
            if kumi_boot_core::verify_auth_challenge(&host.pubkey, &nonce, &sig) {
                matched = Some(idx as u8);
                break;
            }
        }
        board::kick_watchdog();
        if !streaming {
            board::set_cpu_profile(previous);
        }
        if let Some(slot) = matched {
            self.shared.auth_slot.set(Some(slot));
            self.shared.last_auth_fail_ms.set(None);
            return Ok(slot);
        }
        self.shared.auth_slot.set(None);
        self.shared.last_auth_fail_ms.set(Some(self.shared.mono_ms()));
        Err(CaseError::PresenceRequired)
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_revoke(&mut self, controls: &mut Controls, slot: u8) -> Ack {
        let removed = controls.paired_hosts().get(usize::from(slot)).cloned().ok_or(CaseError::InvalidArgument)?;
        controls.revoke_host(slot)?;
        if let Err(err) = self.persist_immediate_or_defer(controls) {
            let _ = controls.pair_host(removed.pubkey, removed.label);
            return Err(err);
        }
        if let Some(current) = self.shared.auth_slot.get() {
            if current == slot {
                self.shared.auth_slot.set(None);
            } else if current > slot {
                self.shared.auth_slot.set(Some(current - 1));
            }
        }
        Ok(())
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_unpair(&mut self, controls: &mut Controls) -> Ack {
        self.shared.consume_tier2()?;
        let mut previous = heapless::Vec::<kumi_settings::PairedHost, MAX_PAIRED_HOSTS>::new();
        for host in controls.paired_hosts() {
            let _ = previous.push(host.clone());
        }
        controls.unpair_all()?;
        if let Err(err) = self.persist_immediate_or_defer(controls) {
            for host in previous {
                let _ = controls.pair_host(host.pubkey, host.label);
            }
            return Err(err);
        }
        self.shared.clear_auth_session();
        Ok(())
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn auth_lock(&mut self) -> Ack {
        self.shared.clear_auth_session();
        Ok(())
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn rotate_serial(&mut self, controls: &mut Controls) -> SerialResult {
        if self.shared.safe_mode() {
            return Err(CaseError::Unsupported);
        }
        let previous = controls.serial_salt();
        let bytes = self.shared.next_random_bytes();
        let mut salt = u64::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7]]);
        if salt == 0 || salt == previous {
            salt = salt.wrapping_add(1).max(1);
        }
        controls.set_serial_salt(salt);
        if let Err(err) = self.persist_immediate_or_defer(controls) {
            controls.set_serial_salt(previous);
            return Err(err);
        }
        self.shared.serial_salt.set(salt);
        Ok(board::serial_with_salt(salt))
    }

    fn measure_impedance(&mut self) -> ImpedanceResult {
        let now_ms = (board::monotonic_us() / 1_000) as u32;
        if self.shared.last_impedance_ms.get().is_some_and(|prev| now_ms.wrapping_sub(prev) < AUDIO_DIAG_COOLDOWN_MS) {
            return Err(CaseError::Busy);
        }
        let result = self.shared.audio.borrow_mut().measure_impedance();
        self.shared.last_impedance_ms.set(Some((board::monotonic_us() / 1_000) as u32));
        if let Ok(report) = result {
            self.measured_impedance = Some(report);
        }
        result
    }

    fn audio_meters(&mut self) -> AudioMeters {
        self.shared.uac.borrow_mut().take_meters()
    }

    fn audio_spectrum(&mut self) -> AudioSpectrum {
        let now_ms = self.shared.milliseconds.get();
        self.shared.uac.borrow_mut().take_spectrum(now_ms)
    }

    fn play_test_tone(&mut self, request: TestToneRequest) -> Ack {
        let now_ms = (board::monotonic_us() / 1_000) as u32;
        if request.frequency_hz != 0
            && self.shared.last_test_tone_ms.get().is_some_and(|prev| now_ms.wrapping_sub(prev) < AUDIO_DIAG_COOLDOWN_MS)
        {
            return Err(CaseError::Busy);
        }
        let result = self.shared.audio.borrow_mut().start_test_tone(request, now_ms, self.volume_limit);
        if result.is_ok() && request.frequency_hz != 0 {
            self.shared.last_test_tone_ms.set(Some(now_ms));
        }
        result
    }

    fn jack_auto_status(&mut self, controls: &Controls) -> JackAutoStatus {
        self.shared.uac.borrow().jack_auto_status(controls)
    }

    fn hold_status(&mut self) -> HoldStatus {
        self.shared.hold_status()
    }

    fn set_hold_mode(&mut self, mode: HoldMode) -> Ack {
        let prev = self.shared.hold_mode.get();
        self.shared.set_hold_mode_internal(mode);
        if mode != HoldMode::Off || prev != HoldMode::Off {
            self.shared.hold_release_pending.set(true);
            self.shared.clear_hid_outputs();
        }
        Ok(())
    }

    fn on_dac_extras_changed(&mut self, prev: DacExtras, next: DacExtras) {
        if prev.class_h != next.class_h {
            self.shared.uac.borrow_mut().set_manual_class_h_override();
        }
    }

    fn on_eq_selected(&mut self, _selection: EqSelection) {
        self.shared.uac.borrow_mut().set_manual_eq_override();
    }

    fn on_hw_volume_changed(&mut self, _prev: HwVolumeSettings, next: HwVolumeSettings) {
        self.shared.uac.borrow_mut().set_runtime_hw_volume(next.hw_volume_centi_db);
    }

    fn subscribe(&mut self, events: EventMask) -> EventsResult {
        let uart_allowed = board::raw_access() && self.shared.developer().is_ok();
        let available = (EventMask::KEYS | EventMask::LOG).with(EventMask::UART, uart_allowed);
        let granted = events & available;
        self.shared.subscribed.set(granted.contains(EventMask::KEYS));
        self.shared.startup_log.set(granted.contains(EventMask::LOG));
        self.shared.events.borrow_mut().clear();
        self.shared.stop_mirror();
        self.shared.mirror.set(granted.contains(EventMask::UART));
        Ok(granted)
    }
    fn device_info(&mut self) -> DeviceInfo {
        let storage = self.storage();
        let table = storage.slots();
        let firmware = table
            .booted
            .and_then(|slot| table.slots.iter().find(|s| s.slot == slot).and_then(|s| s.version))
            .unwrap_or(Version { major: 0, minor: 1, patch: 0 });
        let audio_present = self.shared.uac.borrow().present();
        let build = if board::loaded_by_host() {
            RAM_BUILD
        } else if !board::LAB
            && let Some(name) = RELEASE_BUILD
            && !name.is_empty()
            && name.len() <= 24
        {
            name
        } else {
            SLOT_BUILD
        };
        DeviceInfo {
            protocol: PROTOCOL_VERSION,
            firmware,
            build: build.try_into().unwrap(),
            chip_id: board::read(kumi_chip::regs::CHIP_ID),
            flash_jedec: self.jedec,
            serial: board::serial_with_salt(self.shared.serial_salt.get()),
            running_from_ram: board::loaded_by_host(),
            capabilities: (Capabilities::KEYMAP | Capabilities::LAYERS)
                .with(Capabilities::DEVELOPER, board::raw_access())
                .with(Capabilities::AUDIO_OUT | Capabilities::PARAMETRIC_EQ | Capabilities::DSD, audio_present)
                .with(Capabilities::PERSISTENT_SETTINGS | Capabilities::FIRMWARE_UPDATE, storage.writable())
                .with(Capabilities::LAB, board::LAB),
        }
    }

    fn audio_supported(&self) -> bool {
        true
    }

    fn audio_status(&mut self) -> AudioStatus {
        self.shared.uac.borrow().audio_status()
    }

    fn keyboard_status(&mut self) -> KeyboardStatus {
        let mut status = self.shared.status.get();
        status.host_leds = self.shared.leds.get();
        status
    }

    fn slots(&mut self) -> SlotTable {
        self.storage().slots()
    }

    fn save(&mut self, settings: &StoredSettings) -> Ack {
        if self.shared.uac.borrow().audio_status().stream.is_some() || self.shared.audio.borrow().busy() {
            return Err(CaseError::Busy);
        }
        let now_ms = self.shared.mono_ms();
        if self.shared.last_explicit_save_ms.get().is_some_and(|prev| now_ms.wrapping_sub(prev) < EXPLICIT_SAVE_COOLDOWN_MS) {
            return Err(CaseError::Busy);
        }
        let saved = self.storage().save(settings);
        if saved.is_ok() {
            self.shared.autosave.borrow_mut().saved();
            self.shared.explicit_save.set(true);
            self.shared.last_explicit_save_ms.set(Some(self.shared.mono_ms()));
        }
        saved
    }

    fn reboot(&mut self, target: RebootTarget) -> Ack {
        if target == RebootTarget::BootRom {
            self.shared.consume_tier2()?;
        }
        self.storage().request_reboot(target, board::verify)
    }

    fn confirm_boot(&mut self) -> Ack {
        self.storage().confirm()
    }

    fn update_begin(&mut self, manifest: UpdateManifest) -> Ack {
        let res = self.storage().update_begin(manifest);
        if res.is_ok() {
            self.shared.uac.borrow_mut().set_ota_silence(true);
        }
        res
    }

    fn update_chunk(&mut self, block: UpdateBlock) -> CountResult {
        self.storage().update_chunk(block)
    }

    fn update_finish(&mut self) -> SlotResult {
        let res = self.storage().update_finish_with_policy(board::LAB, board::verify);
        if res.is_err() {
            self.shared.uac.borrow_mut().set_ota_silence(false);
        }
        res
    }

    fn dev_unlock(&mut self, request: DevUnlockRequest) -> Ack {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.unlock(request.seconds);
        Ok(())
    }

    fn dev_peek(&mut self, request: PeekRequest) -> WordsResult {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        if !board::peekable(request.address, request.words) {
            return Err(CaseError::InvalidArgument);
        }
        let words = if request.address >= kumi_layout::FLASH_XIP_BASE {
            board::peek_flash(self.storage().flash(), request.address - kumi_layout::FLASH_XIP_BASE, request.words)
                .map_err(|_| CaseError::HardwareFault)?
        } else {
            board::peek(request.address, request.words)
        };
        Ok(WordBlock { address: request.address, words })
    }

    fn dev_poke(&mut self, request: PokeRequest) -> CountResult {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        #[cfg(feature = "lab")]
        if crate::lab::control_pokeable(request.address) {
            return Ok(board::poke(request.address, request.value, request.mask));
        }
        if !board::pokeable(request.address, request.mask) {
            return Err(CaseError::InvalidArgument);
        }
        Ok(board::poke(request.address, request.value, request.mask))
    }

    fn dev_i2c(&mut self, request: I2cRequest) -> I2cResult {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        if !board::i2c_permitted(request.bus, request.address, &request.write, request.read) {
            return Err(CaseError::InvalidArgument);
        }
        let mut data = heapless::Vec::<u8, BYTE_BLOCK>::new();
        data.resize(usize::from(request.read), 0).map_err(|_| CaseError::InvalidArgument)?;
        match board::i2c(request.bus, request.address, &request.write, &mut data) {
            Ok(()) => Ok(I2cReply { acked: true, data }),
            Err(kumi_audio::i2c::I2cError::Nack) => Ok(I2cReply { acked: false, data: heapless::Vec::new() }),
            Err(kumi_audio::i2c::I2cError::Invalid) => Err(CaseError::InvalidArgument),
            Err(_) => Err(CaseError::HardwareFault),
        }
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn dev_uart(&mut self, block: ByteBlock) -> Ack {
        if !board::LAB {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        if block.bytes.is_empty() {
            return Err(CaseError::InvalidArgument);
        }
        let mut queue = self.shared.uart_tx.borrow_mut();
        if queue.capacity() - queue.len() < block.bytes.len() {
            return Err(CaseError::Busy);
        }
        for byte in block.bytes {
            let _ = queue.push_back(byte);
        }
        Ok(())
    }

    #[unsafe(link_section = ".text.cold")]
    #[inline(never)]
    fn dev_audio(&mut self, request: AudioBenchRequest) -> AudioBenchResult {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        self.shared.audio.borrow_mut().request(request)
    }

    fn dev_fault(&mut self, kind: FaultKind) -> Ack {
        if !board::raw_access() {
            return Err(CaseError::Unsupported);
        }
        self.shared.developer()?;
        self.shared.fault.set(Some(kind));
        Ok(())
    }

    fn dev_flash_test(&mut self) -> FlashTestResult {
        if !board::loaded_by_host() {
            return Err(CaseError::WrongState);
        }
        self.shared.developer()?;
        if self.jedec != kumi_chip::scratch::JEDEC {
            return Err(CaseError::HardwareFault);
        }
        let report = board::flash_test(self.storage().flash()).map_err(|_| CaseError::HardwareFault)?;
        Ok(FlashTestReport {
            window_was_erased: report.window_was_erased,
            page_matches: report.page_matches,
            unaligned_matches: report.unaligned_matches,
            sector_erased: report.sector_erased,
            block_erased: report.block_erased,
            page_program_cycles: report.page_program_cycles,
            sector_erase_cycles: report.sector_erase_cycles,
            block_erase_cycles: report.block_erase_cycles,
            stock_head_crc_before: report.head_crc_before,
            stock_head_crc_after: report.head_crc_after,
        })
    }
}

struct Reply {
    bytes: heapless::Vec<u8, { MAX_PAYLOAD + 16 }>,
    reboot: Option<RebootTarget>,
    fault: Option<FaultKind>,
}

#[unsafe(link_section = ".text.cold")]
pub async fn rpc<'d>(input: usb::Endpoint<'d>, output: usb::Endpoint<'d>, shared: &Shared, jedec: [u8; 3]) -> ! {
    let queue = RefCell::new(Deque::<Reply, 4>::new());
    let mut reader = pin!(requests(input, shared, jedec, &queue));
    let mut writer = pin!(responses(output, shared, &queue));
    poll_fn(|cx| {
        let _ = reader.as_mut().poll(cx);
        let _ = writer.as_mut().poll(cx);
        Poll::<()>::Pending
    })
    .await;
    unreachable!()
}

async fn requests<'d>(mut input: usb::Endpoint<'d>, shared: &Shared, jedec: [u8; 3], queue: &RefCell<Deque<Reply, 4>>) -> ! {
    let mut provider = Services { shared, jedec, volume_limit: 0, measured_impedance: None };
    let mut frame = [0u8; MAX_PAYLOAD + 16];
    let mut response = [0u8; MAX_PAYLOAD + 16];
    loop {
        poll_fn(|_| if queue.borrow().is_full() { Poll::Pending } else { Poll::Ready(()) }).await;
        input.wait_enabled().await;
        let mut used = 0;
        let mut overflow = false;
        let max_packet = usize::from(embassy_usb_driver::Endpoint::info(&input).max_packet_size);
        loop {
            let mut packet = [0u8; 512];
            let count = match input.read(&mut packet).await {
                Ok(n) => n,
                Err(_) => {
                    used = 0;
                    break;
                }
            };
            if let Some(dst) = frame.get_mut(used..used + count) {
                dst.copy_from_slice(&packet[..count]);
                used += count;
            } else {
                overflow = true;
            }
            if count < max_packet {
                break;
            }
        }
        if overflow || used == 0 {
            continue;
        }
        if shared.bus_reset.replace(false) {
            shared.storage.borrow_mut().abort_update();
            shared.uac.borrow_mut().set_ota_silence(false);
        }
        shared.touch_activity();
        shared.rpc_activity.set(shared.rpc_activity.get().wrapping_add(1));
        shared.flush_mirror();
        let prev_hw_vol = {
            let controls = shared.controls.borrow();
            provider.volume_limit = shared.uac.borrow().jack_auto_status(&controls).effective_limit_centi_db;
            controls.hw_volume().hw_volume_centi_db
        };
        let (size, active_eq, new_hw_vol) = {
            let mut controls = shared.controls.borrow_mut();
            let size = kumi_service::serve_frame(&mut controls, &mut provider, &frame[..used], &mut response);
            (size, controls.active_eq(), controls.hw_volume().hw_volume_centi_db)
        };
        if new_hw_vol != prev_hw_vol {
            shared.uac.borrow_mut().set_runtime_hw_volume(new_hw_vol);
        }
        if let Some(report) = provider.measured_impedance.take() {
            let controls = shared.controls.borrow();
            shared.uac.borrow_mut().apply_impedance_report(report, &controls);
            shared.settings_revision.set(shared.settings_revision.get().wrapping_add(1));
        }
        {
            let mut uac = shared.uac.borrow_mut();
            if !uac.present() || uac.ota_silenced() {
                uac.set_eq_active(active_eq);
            }
        }
        if let Some(size) = size {
            let reply = Reply {
                bytes: heapless::Vec::from_slice(&response[..size]).unwrap(),
                reboot: shared.storage.borrow_mut().take_reboot(),
                fault: shared.fault.take(),
            };
            let _ = queue.borrow_mut().push_back(reply);
        }
    }
}

fn topic_key<M: serde::Serialize + ?Sized>(key: postcard_rpc::Key, value: &M) -> Option<Reply> {
    let mut bytes = [0; MAX_PAYLOAD + 16];
    let length = frame::encode(key, frame::TOPIC_SEQUENCE, value, &mut bytes)?;
    Some(Reply { bytes: heapless::Vec::from_slice(&bytes[..length]).ok()?, reboot: None, fault: None })
}

fn topic<T: Topic>(value: &T::Message) -> Option<Reply>
where
    T::Message: serde::Serialize,
{
    topic_key(T::TOPIC_KEY, value)
}

async fn responses<'d>(mut output: usb::Endpoint<'d>, shared: &Shared, queue: &RefCell<Deque<Reply, 4>>) -> ! {
    loop {
        output.wait_enabled().await;
        let reply = poll_fn(|_| {
            if shared.startup_log.replace(false) {
                return topic::<LogTopic>(&LogLine {
                    uptime_ms: shared.milliseconds.get(),
                    level: LogLevel::Info,
                    module: "runtime".try_into().unwrap(),
                    text: if shared.usb_high_speed.get() {
                        "Event stream started at USB high speed"
                    } else {
                        "Event stream started at USB full speed"
                    }
                    .try_into()
                    .unwrap(),
                })
                .map_or(Poll::Pending, Poll::Ready);
            }
            if let Some(event) = shared.events.borrow_mut().pop_front() {
                let key = if event.is_v1() { KeyEventTopic::TOPIC_KEY } else { kumi_icd::KeyEventV2Topic::TOPIC_KEY };
                return topic_key(key, &event).map_or(Poll::Pending, Poll::Ready);
            }
            if let Some(block) = shared.mirrored.borrow_mut().pop_front() {
                return topic::<UartMirrorTopic>(&block).map_or(Poll::Pending, Poll::Ready);
            }
            if let Some(reply) = queue.borrow_mut().pop_front() {
                return Poll::Ready(reply);
            }
            Poll::Pending
        })
        .await;
        if output.write_transfer(&reply.bytes, true).await.is_ok() {
            if let Some(kind) = reply.fault {
                board::fault(kind);
            }
            if let Some(target) = reply.reboot {
                let _ = shared.note_changes();
                shared.persist_settings(SaveTrigger::LinkDown, false);
                board::reset(target);
            }
        } else {
            shared.events.borrow_mut().clear();
            shared.mirrored.borrow_mut().clear();
            queue.borrow_mut().clear();
        }
    }
}

pub async fn hid_reports<'d>(
    mut writer: hid::HidWriter<'d, usb::Driver<'d>, 16>,
    shared: &Shared,
    bus: &usb::State,
    mouse_enabled: bool,
) -> ! {
    let mut epoch = u32::MAX;
    let mut protocol = HidProtocolMode::Report;
    let mut sent_at = [0u32; 2];
    let mut last_mouse_buttons = 0u8;
    loop {
        writer.ready().await;
        let (keyboard, consumer, mouse) = poll_fn(|_| {
            let current = (shared.keyboard.get(), shared.consumer.get(), shared.mouse.get());
            if epoch != bus.epoch() || protocol != shared.protocol.get() {
                shared.reports.borrow_mut().clear();
                shared.hid_resync.set(false);
                return Poll::Ready(current);
            }
            if !shared.suspended.get() && shared.hid_resync.replace(false) {
                return Poll::Ready(current);
            }
            if let Some(next) = shared.reports.borrow_mut().pop_front() {
                return Poll::Ready(next);
            }
            let now = shared.milliseconds.get();
            let count = if shared.protocol.get() == HidProtocolMode::Boot { 1 } else { 2 };
            if shared
                .idle
                .iter()
                .zip(sent_at)
                .take(count)
                .any(|(idle, at)| idle.get() != u32::MAX && now.wrapping_sub(at) >= idle.get())
            {
                Poll::Ready(current)
            } else {
                Poll::Pending
            }
        })
        .await;
        epoch = bus.epoch();
        protocol = shared.protocol.get();
        let keyboard_result = if protocol == HidProtocolMode::Boot {
            writer.write(&kumi_keymap::hid::boot_keyboard_report(&keyboard)).await
        } else {
            writer.write(&kumi_keymap::hid::keyboard_report(&keyboard)).await
        };
        if keyboard_result.is_err() {
            epoch = u32::MAX;
            continue;
        }
        sent_at[0] = shared.milliseconds.get();
        if protocol == HidProtocolMode::Report {
            if writer.write(&kumi_keymap::hid::consumer_report(consumer)).await.is_err() {
                epoch = u32::MAX;
                continue;
            }
            sent_at[1] = shared.milliseconds.get();
            if mouse_enabled && (mouse.buttons != last_mouse_buttons || mouse.has_motion()) {
                if writer.write(&kumi_keymap::hid::mouse_report(&mouse)).await.is_err() {
                    epoch = u32::MAX;
                    continue;
                }
                last_mouse_buttons = mouse.buttons;
            }
        }
    }
}
