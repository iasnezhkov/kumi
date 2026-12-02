// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
pub mod v1 {
    use heapless::Vec;
    use postcard_schema::Schema;

    use crate::{CaseResult, EQ_MAX_BANDS, KEYMAP_CHUNK, MouseAction};

    #[derive(Schema)]
    #[allow(dead_code)]
    pub enum FilterKind {
        Peak,
        LowShelf,
        HighShelf,
        LowPass,
        HighPass,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct EqBand {
        pub kind: FilterKind,
        pub frequency_hz: u32,
        pub q_milli: u16,
        pub gain_centi_db: i16,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct EqProfile {
        pub preamp_centi_db: i16,
        pub bands: Vec<EqBand, EQ_MAX_BANDS>,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct EqSlotUpdate {
        pub slot: u8,
        pub profile: EqProfile,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct EqBaseSettings {
        pub enabled: bool,
        pub profile: EqProfile,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub enum CaseHotkey {
        CycleEq,
        CycleFilter,
        CycleCrossfeed,
        ToggleLimiter,
        ToggleMono,
        ToggleMute,
        ToggleLineOut,
        ToggleLoudness,
        ToggleCapsWord,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub enum KeyAction {
        Transparent,
        Disabled,
        Key(u8),
        Modifiers(u8),
        KeyWithModifiers { usage: u8, modifiers: u8 },
        Consumer(u16),
        LayerHold(u8),
        LayerToggle(u8),
        TapHoldMod { tap: u8, hold_mods: u8 },
        TapHoldLayer { tap: u8, hold_layer: u8 },
        OneShotMod(u8),
        Macro(u8),
        CaseControl(CaseHotkey),
        CapsWord,
        Mouse(MouseAction),
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct KeyCombo {
        pub key_a: u8,
        pub key_b: u8,
        pub action: KeyAction,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct ComboSlotUpdate {
        pub slot: u8,
        pub combo: Option<KeyCombo>,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct KeymapEntry {
        pub layer: u8,
        pub source: u8,
        pub action: KeyAction,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct KeymapChunk {
        pub entries: Vec<KeymapEntry, KEYMAP_CHUNK>,
        pub more: bool,
    }

    #[derive(Schema)]
    #[allow(dead_code)]
    pub struct KeyEvent {
        pub source: u8,
        pub pressed: bool,
        pub layer: u8,
        pub action: KeyAction,
    }

    pub type EqResult = CaseResult<Option<EqProfile>>;
    pub type KeymapResult = CaseResult<KeymapChunk>;
    pub type ComboResult = CaseResult<Option<KeyCombo>>;
}
