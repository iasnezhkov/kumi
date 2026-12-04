// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use kumi_chip::regs as hw;
use kumi_icd::Jack;

use crate::regs::{MmioOp, Registers, apply};

pub const CMU_ENABLE: u32 = hw::CMU_CLKEN0 as u32;
pub const RMU_RESET: u32 = hw::RMU_RSTEN0 as u32;
pub const AON_BIT: u32 = 1 << 27;
pub const AON_CMU_ENABLE: u32 = hw::AON_CMU_ENABLE as u32;
pub const AON_LRADC_CLK: u32 = hw::AON_LRADC_CLK as u32;
pub const AON_RMU_RESET: u32 = hw::AON_RMU_RESET as u32;
pub const AON_PMU_CONTROL: u32 = hw::AON_PMU_PWR_CTL as u32;
pub const AON_PMU_LRADC_BIAS: u32 = 0x1000;
pub const SPIO0_PAD: u32 = hw::AON_SPIO0_PAD as u32;
pub const SPIO1_PAD: u32 = hw::AON_SPIO1_PAD as u32;
pub const SPIO0_INPUT_PULLUP: u32 = 0xE0;
pub const LRADC_BASE: u32 = hw::LRADC_BASE as u32;
pub const LRADC0_CTRL: u32 = LRADC_BASE;
pub const LRADC1_CTRL: u32 = LRADC_BASE + 0x04;
pub const LRADC_CFG: u32 = LRADC_BASE + 0x2C;
pub const LRADC_SAMPLE: u32 = LRADC_BASE + 0x30;
pub const LRADC_ENABLE: u32 = LRADC_BASE + 0x40;
pub const LRADC_PENDING: u32 = LRADC_BASE + 0x4C;
pub const LRADC0_DATA: u32 = LRADC_BASE + 0x50;
pub const LRADC1_DATA: u32 = LRADC_BASE + 0x54;
pub const LRADC0_CTRL_VALUE: u32 = 0x0035_2C0F;
pub const LRADC0_ENABLE_BIT: u32 = 1;
pub const LRADC1_ENABLE_BIT: u32 = 1 << 1;
pub const LRADC_ALL_ENABLE: u32 = LRADC0_ENABLE_BIT | LRADC1_ENABLE_BIT;
pub const LRADC0_SAMPLE_EN_BIT: u32 = 1 << 18;
pub const LRADC0_STOP_CLEAR: u32 = LRADC0_ENABLE_BIT | LRADC0_SAMPLE_EN_BIT;
pub const LRADC0_READY: u32 = 1;
pub const LRADC1_READY: u32 = 1 << 1;
pub const LRADC_ALL_READY: u32 = LRADC0_READY | LRADC1_READY;
pub const UNPLUGGED_THRESHOLD: u32 = 900;
pub const PLUGGED_THRESHOLD: u32 = 850;
pub const DEBOUNCE_SAMPLES: u8 = 4;
pub const RESUME_DISCARD_SAMPLES: u8 = 1;
pub const CTIA_PLAY_MAX: u32 = 40;
pub const CTIA_VOICE_MAX: u32 = 83;
pub const CTIA_VOL_UP_MAX: u32 = 131;
pub const CTIA_VOL_DOWN_MAX: u32 = 270;
pub const CTIA_IDLE_MIN: u32 = 310;
pub const CTIA_SETTLE_POLLS: u8 = 20;
pub const CTIA_RESUME_SETTLE_POLLS: u8 = 2;
pub const CTIA_ARM_IDLE_SAMPLES: u8 = 8;
pub const BUTTON_DEBOUNCE_SAMPLES: u8 = 3;
pub const BUTTON_STUCK_MS: u32 = 10_000;

pub const SETUP: [MmioOp; 12] = [
    MmioOp::Update { address: RMU_RESET, clear: 0, set: AON_BIT },
    MmioOp::Update { address: CMU_ENABLE, clear: 0, set: AON_BIT },
    MmioOp::Update { address: AON_RMU_RESET, clear: 0, set: 1 },
    MmioOp::Update { address: AON_CMU_ENABLE, clear: 0, set: 1 },
    MmioOp::Write { address: AON_LRADC_CLK, value: 0 },
    MmioOp::Write { address: LRADC_CFG, value: 3 },
    MmioOp::Update { address: AON_PMU_CONTROL, clear: 0, set: AON_PMU_LRADC_BIAS },
    MmioOp::Write { address: LRADC0_CTRL, value: LRADC0_CTRL_VALUE },
    MmioOp::Write { address: SPIO0_PAD, value: SPIO0_INPUT_PULLUP },
    MmioOp::Write { address: LRADC_SAMPLE, value: 0x101 },
    MmioOp::Write { address: LRADC_ENABLE, value: 1 },
    MmioOp::Write { address: LRADC_PENDING, value: LRADC0_READY },
];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HeadsetButton {
    PlayPause,
    Voice,
    VolumeUp,
    VolumeDown,
}

impl HeadsetButton {
    pub const fn consumer_usage(self) -> u16 {
        match self {
            Self::PlayPause => 0x00CD,
            Self::Voice => 0x00CF,
            Self::VolumeUp => 0x00E9,
            Self::VolumeDown => 0x00EA,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum HeadsetEvent {
    Pressed(HeadsetButton),
    Released(HeadsetButton),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum ButtonBand {
    Idle,
    Button(HeadsetButton),
    Deadband,
}

fn classify_button(raw: u32) -> ButtonBand {
    if raw >= CTIA_IDLE_MIN {
        ButtonBand::Idle
    } else if raw <= CTIA_PLAY_MAX {
        ButtonBand::Button(HeadsetButton::PlayPause)
    } else if raw <= CTIA_VOICE_MAX {
        ButtonBand::Button(HeadsetButton::Voice)
    } else if raw <= CTIA_VOL_UP_MAX {
        ButtonBand::Button(HeadsetButton::VolumeUp)
    } else if raw <= CTIA_VOL_DOWN_MAX {
        ButtonBand::Button(HeadsetButton::VolumeDown)
    } else {
        ButtonBand::Deadband
    }
}

pub fn classify(raw: u32, current: Jack) -> Jack {
    if raw >= UNPLUGGED_THRESHOLD {
        Jack::Empty
    } else if raw <= PLUGGED_THRESHOLD {
        if current == Jack::Headset { Jack::Headset } else { Jack::Headphones }
    } else {
        current
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Detector {
    initialized: bool,
    paused: bool,
    discard_samples: u8,
    state: Jack,
    candidate: Jack,
    streak: u8,
    last_raw: Option<u32>,
    ch1_enabled: bool,
    ch1_discard: u8,
    last_ch1_raw: Option<u32>,
    settle_polls: u8,
    idle_streak: u8,
    low_streak: u8,
    headset_armed: bool,
    btn_candidate: Option<ButtonBand>,
    btn_streak: u8,
    pressed: Option<HeadsetButton>,
    pressed_at_ms: u32,
    require_idle: bool,
}

impl Default for Detector {
    fn default() -> Self {
        Self::new()
    }
}

impl Detector {
    pub const fn new() -> Self {
        Self {
            initialized: false,
            paused: false,
            discard_samples: 0,
            state: Jack::Unknown,
            candidate: Jack::Unknown,
            streak: 0,
            last_raw: None,
            ch1_enabled: false,
            ch1_discard: 0,
            last_ch1_raw: None,
            settle_polls: 0,
            idle_streak: 0,
            low_streak: 0,
            headset_armed: false,
            btn_candidate: None,
            btn_streak: 0,
            pressed: None,
            pressed_at_ms: 0,
            require_idle: false,
        }
    }

    pub fn init<R: Registers>(&mut self, registers: &mut R) {
        apply(registers, &SETUP);
        self.initialized = true;
        self.paused = false;
        self.discard_samples = 0;
        self.ch1_enabled = false;
        self.reset_button_state();
    }

    pub fn is_paused(&self) -> bool {
        self.paused
    }

    pub fn button_active(&self) -> bool {
        self.pressed.is_some() || matches!(self.btn_candidate, Some(ButtonBand::Button(_)))
    }

    pub fn last_ch1_raw(&self) -> Option<u32> {
        self.last_ch1_raw
    }

    fn reset_button_state(&mut self) {
        self.ch1_discard = 0;
        self.settle_polls = 0;
        self.idle_streak = 0;
        self.low_streak = 0;
        self.headset_armed = false;
        self.btn_candidate = None;
        self.btn_streak = 0;
        self.pressed = None;
        self.pressed_at_ms = 0;
        self.require_idle = false;
    }

    fn enable_ch1<R: Registers>(&mut self, registers: &mut R, settle_polls: u8) {
        registers.write(SPIO1_PAD, SPIO0_INPUT_PULLUP);
        registers.write(LRADC1_CTRL, LRADC0_CTRL_VALUE);
        registers.update(LRADC_ENABLE, 0, LRADC1_ENABLE_BIT);
        registers.write(LRADC_PENDING, LRADC1_READY);
        self.ch1_enabled = true;
        self.ch1_discard = RESUME_DISCARD_SAMPLES;
        self.settle_polls = settle_polls;
        self.idle_streak = 0;
        self.low_streak = 0;
        self.headset_armed = false;
        self.btn_candidate = None;
        self.btn_streak = 0;
        self.pressed = None;
        self.require_idle = false;
    }

    fn disable_ch1<R: Registers>(&mut self, registers: &mut R) {
        if self.ch1_enabled {
            registers.update(LRADC_ENABLE, LRADC1_ENABLE_BIT, 0);
            registers.update(LRADC1_CTRL, LRADC0_STOP_CLEAR, 0);
            registers.write(LRADC_PENDING, LRADC1_READY);
            self.ch1_enabled = false;
        }
        self.reset_button_state();
    }

    pub fn suspend<R: Registers>(&mut self, registers: &mut R) {
        if !self.initialized || self.paused {
            return;
        }
        if self.ch1_enabled {
            registers.update(LRADC_ENABLE, LRADC_ALL_ENABLE, 0);
            registers.update(LRADC0_CTRL, LRADC0_STOP_CLEAR, 0);
            registers.update(LRADC1_CTRL, LRADC0_STOP_CLEAR, 0);
            registers.write(LRADC_PENDING, LRADC_ALL_READY);
            self.ch1_enabled = false;
        } else {
            registers.update(LRADC_ENABLE, LRADC0_ENABLE_BIT, 0);
            registers.update(LRADC0_CTRL, LRADC0_STOP_CLEAR, 0);
            registers.write(LRADC_PENDING, LRADC0_READY);
        }
        self.paused = true;
        self.discard_samples = 0;
        self.candidate = self.state;
        self.streak = 0;
        self.btn_candidate = None;
        self.btn_streak = 0;
        self.pressed = None;
        self.require_idle = false;
    }

    pub fn resume<R: Registers>(&mut self, registers: &mut R) {
        if !self.initialized || !self.paused {
            return;
        }
        registers.write(LRADC0_CTRL, LRADC0_CTRL_VALUE);
        registers.write(LRADC_SAMPLE, 0x101);
        registers.update(LRADC_ENABLE, 0, LRADC0_ENABLE_BIT);
        registers.write(LRADC_PENDING, LRADC0_READY);
        self.paused = false;
        self.discard_samples = RESUME_DISCARD_SAMPLES;
        self.candidate = self.state;
        self.streak = 0;
        if matches!(self.state, Jack::Headphones | Jack::Headset) {
            self.enable_ch1(registers, CTIA_RESUME_SETTLE_POLLS);
        }
    }

    pub fn sample_now<R: Registers>(&mut self, registers: &mut R, polls: u32) -> Jack {
        for _ in 0..polls {
            if registers.read(LRADC_PENDING) & LRADC0_READY != 0 {
                let raw = registers.read(LRADC0_DATA) & 0x3FF;
                registers.write(LRADC_PENDING, LRADC0_READY);
                self.last_raw = Some(raw);
                let detected = classify(raw, Jack::Unknown);
                if detected != Jack::Unknown {
                    self.state = detected;
                    self.candidate = detected;
                    self.streak = 0;
                    if matches!(detected, Jack::Headphones | Jack::Headset) {
                        self.enable_ch1(registers, CTIA_SETTLE_POLLS);
                    } else {
                        self.disable_ch1(registers);
                    }
                }
                return detected;
            }
            registers.delay_us(100);
        }
        Jack::Unknown
    }

    pub fn init_and_sample<R: Registers>(&mut self, registers: &mut R, polls: u32) -> Jack {
        self.init(registers);
        self.sample_now(registers, polls)
    }

    pub fn state(&self) -> Jack {
        self.state
    }

    pub fn last_raw(&self) -> Option<u32> {
        self.last_raw
    }

    pub fn poll<R: Registers>(&mut self, registers: &mut R) -> Option<Jack> {
        if !self.initialized || self.paused || registers.read(LRADC_PENDING) & LRADC0_READY == 0 {
            return None;
        }
        let raw = registers.read(LRADC0_DATA) & 0x3FF;
        registers.write(LRADC_PENDING, LRADC0_READY);
        if self.discard_samples > 0 {
            self.discard_samples -= 1;
            return None;
        }
        let changed = self.observe(raw);
        if let Some(next) = changed {
            if matches!(next, Jack::Headphones | Jack::Headset) {
                if !self.ch1_enabled {
                    self.enable_ch1(registers, CTIA_SETTLE_POLLS);
                }
            } else {
                self.disable_ch1(registers);
            }
        }
        changed
    }

    pub fn observe(&mut self, raw: u32) -> Option<Jack> {
        self.last_raw = Some(raw);
        let next = classify(raw, self.state);
        if next == Jack::Unknown || next == self.state {
            self.candidate = self.state;
            self.streak = 0;
            return None;
        }
        if next == self.candidate {
            self.streak = self.streak.saturating_add(1);
        } else {
            self.candidate = next;
            self.streak = 1;
        }
        if next == Jack::Empty {
            self.btn_candidate = None;
            self.btn_streak = 0;
        }
        if self.streak >= DEBOUNCE_SAMPLES {
            self.state = next;
            self.streak = 0;
            if next == Jack::Empty {
                self.reset_button_state();
            }
            Some(next)
        } else {
            None
        }
    }

    pub fn poll_button<R: Registers>(&mut self, registers: &mut R, mono_ms: u32) -> (Option<Jack>, Option<HeadsetEvent>) {
        if !self.initialized || self.paused || !self.ch1_enabled || !matches!(self.state, Jack::Headphones | Jack::Headset) {
            return (None, None);
        }
        if let Some(btn) = self.pressed
            && mono_ms.wrapping_sub(self.pressed_at_ms) >= BUTTON_STUCK_MS
        {
            self.pressed = None;
            self.btn_candidate = None;
            self.btn_streak = 0;
            self.require_idle = true;
            return (None, Some(HeadsetEvent::Released(btn)));
        }
        if registers.read(LRADC_PENDING) & LRADC1_READY == 0 {
            return (None, None);
        }
        let raw = registers.read(LRADC1_DATA) & 0x3FF;
        registers.write(LRADC_PENDING, LRADC1_READY);
        if self.ch1_discard > 0 {
            self.ch1_discard -= 1;
            return (None, None);
        }
        self.observe_button(raw, mono_ms)
    }

    pub fn observe_button(&mut self, raw: u32, mono_ms: u32) -> (Option<Jack>, Option<HeadsetEvent>) {
        self.last_ch1_raw = Some(raw);
        if self.candidate == Jack::Empty && self.streak > 0 {
            self.btn_candidate = None;
            self.btn_streak = 0;
            return (None, None);
        }
        if !self.headset_armed {
            if self.settle_polls > 0 {
                self.settle_polls -= 1;
                return (None, None);
            }
            if raw >= CTIA_IDLE_MIN {
                self.low_streak = 0;
                self.idle_streak = self.idle_streak.saturating_add(1);
                if self.idle_streak >= CTIA_ARM_IDLE_SAMPLES {
                    self.headset_armed = true;
                    if self.state != Jack::Headset {
                        self.state = Jack::Headset;
                        return (Some(Jack::Headset), None);
                    }
                }
            } else if raw <= CTIA_PLAY_MAX {
                self.idle_streak = 0;
                self.low_streak = self.low_streak.saturating_add(1);
                if self.low_streak >= CTIA_ARM_IDLE_SAMPLES && self.state == Jack::Headset {
                    self.state = Jack::Headphones;
                    return (Some(Jack::Headphones), None);
                }
            } else {
                self.idle_streak = 0;
                self.low_streak = 0;
            }
            return (None, None);
        }
        let band = classify_button(raw);
        if band == ButtonBand::Deadband {
            self.btn_candidate = None;
            self.btn_streak = 0;
            return (None, None);
        }
        if self.btn_candidate == Some(band) {
            self.btn_streak = self.btn_streak.saturating_add(1);
        } else {
            self.btn_candidate = Some(band);
            self.btn_streak = 1;
        }
        if self.btn_streak < BUTTON_DEBOUNCE_SAMPLES {
            return (None, None);
        }
        self.btn_streak = BUTTON_DEBOUNCE_SAMPLES;
        match band {
            ButtonBand::Idle => {
                self.require_idle = false;
                if let Some(btn) = self.pressed.take() {
                    return (None, Some(HeadsetEvent::Released(btn)));
                }
                (None, None)
            }
            ButtonBand::Button(btn) => {
                if self.pressed.is_none() && !self.require_idle {
                    self.pressed = Some(btn);
                    self.pressed_at_ms = mono_ms;
                    self.require_idle = true;
                    return (None, Some(HeadsetEvent::Pressed(btn)));
                }
                (None, None)
            }
            ButtonBand::Deadband => (None, None),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::testing::Recorder;

    #[test]
    fn setup_enables_aon_lradc0_with_spio0_pullup() {
        let mut r = Recorder::default();
        let mut detector = Detector::new();
        detector.init(&mut r);
        assert_eq!(r.get(RMU_RESET) & AON_BIT, AON_BIT);
        assert_eq!(r.get(CMU_ENABLE) & AON_BIT, AON_BIT);
        assert_eq!(r.get(AON_RMU_RESET) & 1, 1);
        assert_eq!(r.get(AON_CMU_ENABLE) & 1, 1);
        assert_eq!(r.get(AON_LRADC_CLK), 0);
        assert_eq!(r.get(LRADC_CFG), 3);
        assert_eq!(r.get(AON_PMU_CONTROL) & AON_PMU_LRADC_BIAS, AON_PMU_LRADC_BIAS);
        assert_eq!(r.get(LRADC0_CTRL), LRADC0_CTRL_VALUE);
        assert_eq!(r.get(SPIO0_PAD), SPIO0_INPUT_PULLUP);
        assert_eq!(r.get(LRADC_SAMPLE), 0x101);
        assert_eq!(r.get(LRADC_ENABLE), 1);
    }

    #[test]
    fn detector_debounces_unplugged_and_plugged_readings_with_hysteresis() {
        let mut r = Recorder::default();
        let mut detector = Detector::new();
        detector.init(&mut r);
        assert_eq!(detector.state(), Jack::Unknown);
        assert_eq!(detector.poll(&mut r), None);
        r.script(LRADC_PENDING, &[LRADC0_READY; 10]);
        r.script(LRADC0_DATA, &[1023, 1023, 1023, 1023, 875, 12, 10, 14, 11]);
        for _ in 0..3 {
            assert_eq!(detector.poll(&mut r), None);
            assert_eq!(detector.state(), Jack::Unknown);
        }
        assert_eq!(detector.poll(&mut r), Some(Jack::Empty));
        assert_eq!(detector.state(), Jack::Empty);
        assert_eq!(detector.last_raw(), Some(1023));
        assert_eq!(detector.poll(&mut r), None);
        assert_eq!(detector.state(), Jack::Empty);
        for _ in 0..3 {
            assert_eq!(detector.poll(&mut r), None);
        }
        assert_eq!(detector.poll(&mut r), Some(Jack::Headphones));
        assert_eq!(detector.state(), Jack::Headphones);
        assert_eq!(detector.last_raw(), Some(11));
        assert_eq!(r.get(LRADC_ENABLE), LRADC_ALL_ENABLE);
    }

    #[test]
    fn init_and_sample_seeds_initial_jack_state_from_first_ready_reading() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[0, LRADC0_READY]);
        r.script(LRADC0_DATA, &[0]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 10), Jack::Headphones);
        assert_eq!(detector.state(), Jack::Headphones);
        assert_eq!(detector.last_raw(), Some(0));
        assert_eq!(r.get(LRADC_ENABLE), LRADC_ALL_ENABLE);
    }

    #[test]
    fn suspend_disables_lradc0_without_clearing_aon_pmu_bias() {
        let mut r = Recorder::default();
        let mut detector = Detector::new();
        detector.init(&mut r);
        detector.suspend(&mut r);
        assert!(detector.is_paused());
        assert_eq!(r.get(LRADC_ENABLE), 0);
        assert_eq!(r.get(LRADC0_CTRL) & LRADC0_STOP_CLEAR, 0);
        assert_eq!(r.get(AON_PMU_CONTROL) & AON_PMU_LRADC_BIAS, AON_PMU_LRADC_BIAS);
        assert_eq!(r.get(SPIO0_PAD), SPIO0_INPUT_PULLUP);
        r.script(LRADC_PENDING, &[LRADC0_READY; 4]);
        r.script(LRADC0_DATA, &[0; 4]);
        for _ in 0..4 {
            assert_eq!(detector.poll(&mut r), None);
        }
    }

    #[test]
    fn resume_reenables_lradc0_discards_first_sample_and_detects_change() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[LRADC0_READY; 10]);
        r.script(LRADC0_DATA, &[1023, 0, 0, 500, 12, 10, 11, 9]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 1), Jack::Empty);
        assert_eq!(detector.poll(&mut r), None);
        assert_eq!(detector.poll(&mut r), None);
        detector.suspend(&mut r);
        detector.resume(&mut r);
        assert!(!detector.is_paused());
        assert_eq!(r.get(LRADC_ENABLE), 1);
        assert_eq!(r.get(LRADC0_CTRL), LRADC0_CTRL_VALUE);
        assert_eq!(r.get(LRADC_SAMPLE), 0x101);
        assert_eq!(detector.poll(&mut r), None);
        for _ in 0..3 {
            assert_eq!(detector.poll(&mut r), None);
            assert_eq!(detector.state(), Jack::Empty);
        }
        assert_eq!(detector.poll(&mut r), Some(Jack::Headphones));
        assert_eq!(detector.state(), Jack::Headphones);
        assert_eq!(r.get(LRADC_ENABLE), LRADC_ALL_ENABLE);
    }

    #[test]
    fn trs_short_to_ground_never_arms_headset_or_fires_buttons() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[LRADC0_READY]);
        r.script(LRADC0_DATA, &[0]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 1), Jack::Headphones);
        r.script(LRADC_PENDING, &[LRADC1_READY; 40]);
        r.script(LRADC1_DATA, &[0; 40]);
        for i in 0..40u32 {
            assert_eq!(detector.poll_button(&mut r, i * 10), (None, None));
        }
        assert_eq!(detector.state(), Jack::Headphones);
    }

    #[test]
    fn ctia_arms_headset_decodes_all_four_buttons_and_blocks_slide() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[LRADC0_READY]);
        r.script(LRADC0_DATA, &[0]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 1), Jack::Headphones);
        let settle_count =
            usize::from(RESUME_DISCARD_SAMPLES) + usize::from(CTIA_SETTLE_POLLS) + usize::from(CTIA_ARM_IDLE_SAMPLES);
        r.script(LRADC_PENDING, &vec![LRADC1_READY; settle_count]);
        r.script(LRADC1_DATA, &vec![720; settle_count]);
        let mut promoted = None;
        for i in 0..settle_count {
            let (j, ev) = detector.poll_button(&mut r, (i as u32) * 10);
            assert_eq!(ev, None);
            if j.is_some() {
                promoted = j;
            }
        }
        assert_eq!(promoted, Some(Jack::Headset));
        assert_eq!(detector.state(), Jack::Headset);
        assert!(!detector.button_active());

        for &(raw, expected) in &[
            (20u32, HeadsetButton::PlayPause),
            (59u32, HeadsetButton::Voice),
            (101u32, HeadsetButton::VolumeUp),
            (180u32, HeadsetButton::VolumeDown),
        ] {
            let seq = [raw, raw, raw, 101, 101, 101, 450, 450, 450];
            r.script(LRADC_PENDING, &[LRADC1_READY; 9]);
            r.script(LRADC1_DATA, &seq);
            let mut events = Vec::new();
            for i in 0..9u32 {
                let (_, ev) = detector.poll_button(&mut r, 1000 + i * 10);
                if let Some(e) = ev {
                    events.push(e);
                }
            }
            assert_eq!(events, vec![HeadsetEvent::Pressed(expected), HeadsetEvent::Released(expected)]);
            assert!(!detector.button_active());
        }

        assert_eq!(detector.observe(UNPLUGGED_THRESHOLD + 50), None);
        for i in 0..4u32 {
            assert_eq!(detector.observe_button(20, 2000 + i * 10), (None, None));
        }
        assert!(!detector.button_active());
    }

    #[test]
    fn headset_downgrades_to_headphones_after_resume_with_trs() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[LRADC0_READY]);
        r.script(LRADC0_DATA, &[0]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 1), Jack::Headphones);
        let settle_count =
            usize::from(RESUME_DISCARD_SAMPLES) + usize::from(CTIA_SETTLE_POLLS) + usize::from(CTIA_ARM_IDLE_SAMPLES);
        r.script(LRADC_PENDING, &vec![LRADC1_READY; settle_count]);
        r.script(LRADC1_DATA, &vec![450; settle_count]);
        for i in 0..settle_count {
            let _ = detector.poll_button(&mut r, (i as u32) * 10);
        }
        assert_eq!(detector.state(), Jack::Headset);
        detector.suspend(&mut r);
        detector.resume(&mut r);
        let resume_count =
            usize::from(RESUME_DISCARD_SAMPLES) + usize::from(CTIA_RESUME_SETTLE_POLLS) + usize::from(CTIA_ARM_IDLE_SAMPLES);
        r.script(LRADC_PENDING, &vec![LRADC1_READY; resume_count]);
        r.script(LRADC1_DATA, &vec![0; resume_count]);
        let mut downgraded = None;
        for i in 0..resume_count {
            let (j, ev) = detector.poll_button(&mut r, 5000 + (i as u32) * 10);
            assert_eq!(ev, None);
            if j.is_some() {
                downgraded = j;
            }
        }
        assert_eq!(downgraded, Some(Jack::Headphones));
        assert_eq!(detector.state(), Jack::Headphones);
    }

    #[test]
    fn stuck_headset_button_auto_releases_and_suspend_disables_both_channels() {
        let mut r = Recorder::default();
        r.script(LRADC_PENDING, &[LRADC0_READY]);
        r.script(LRADC0_DATA, &[0]);
        let mut detector = Detector::new();
        assert_eq!(detector.init_and_sample(&mut r, 1), Jack::Headphones);
        let settle_count =
            usize::from(RESUME_DISCARD_SAMPLES) + usize::from(CTIA_SETTLE_POLLS) + usize::from(CTIA_ARM_IDLE_SAMPLES);
        r.script(LRADC_PENDING, &vec![LRADC1_READY; settle_count + 3]);
        let mut data = vec![750; settle_count];
        data.extend_from_slice(&[20, 20, 20]);
        r.script(LRADC1_DATA, &data);
        let mut pressed = None;
        for i in 0..(settle_count + 3) {
            let (_, ev) = detector.poll_button(&mut r, (i as u32) * 10);
            if ev.is_some() {
                pressed = ev;
            }
        }
        assert_eq!(pressed, Some(HeadsetEvent::Pressed(HeadsetButton::PlayPause)));
        assert_eq!(detector.poll_button(&mut r, 20_000), (None, Some(HeadsetEvent::Released(HeadsetButton::PlayPause))));
        detector.suspend(&mut r);
        assert_eq!(r.get(LRADC_ENABLE), 0);
        assert_eq!(r.get(LRADC1_CTRL) & LRADC0_STOP_CLEAR, 0);
        detector.resume(&mut r);
        assert_eq!(r.get(LRADC_ENABLE), LRADC_ALL_ENABLE);
    }
}
