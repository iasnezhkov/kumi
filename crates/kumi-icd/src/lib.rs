// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#![no_std]

mod flags;

pub mod audio;
pub mod bench;
pub mod compat;
pub mod developer;
pub mod device;
pub mod error;
pub mod events;
pub mod frame;
pub mod keys;
pub mod system;

use postcard_rpc::{TopicDirection, endpoints, topics};

pub use audio::*;
pub use bench::*;
pub use developer::*;
pub use device::*;
pub use error::*;
pub use events::*;
pub use keys::*;
pub use postcard_rpc::standard_icd::PingEndpoint;
pub use system::*;

pub const PROTOCOL_VERSION: u16 = 1;
pub const USB_VENDOR_ID: u16 = 0x1209;
pub const USB_PRODUCT_ID: u16 = 0x0001;
pub const VENDOR_INTERFACE_CLASS: u8 = 0xFF;
pub const VENDOR_INTERFACE_SUBCLASS: u8 = 0x4B;
pub const VENDOR_INTERFACE_PROTOCOL: u8 = 0x01;
pub const MAX_PAYLOAD: usize = 512;
pub const UNSERVED_PATHS: [&str; 1] = ["postcard-rpc/schemas/get"];

pub type CaseResult<T> = Result<T, CaseError>;
pub type Ack = CaseResult<()>;
pub type DiagnosticsResult = CaseResult<Diagnostics>;
pub type EventsResult = CaseResult<EventMask>;
pub type EqResult = CaseResult<Option<EqProfile>>;
pub type MicResult = CaseResult<MicSettings>;
pub type KeymapResult = CaseResult<KeymapChunk>;
pub type CountResult = CaseResult<u32>;
pub type SlotResult = CaseResult<SlotInfo>;
pub type WordsResult = CaseResult<WordBlock>;
pub type I2cResult = CaseResult<I2cReply>;
pub type FlashTestResult = CaseResult<FlashTestReport>;
pub type AudioBenchResult = CaseResult<AudioBench>;
pub type ImpedanceResult = CaseResult<ImpedanceReport>;
pub type MacroResult = CaseResult<Option<MacroProgram>>;
pub type ComboResult = CaseResult<Option<KeyCombo>>;
pub type TelemetryResult = CaseResult<SystemTelemetry>;
pub type SlotIndexResult = CaseResult<u8>;
pub type AuthChallengeResult = CaseResult<AuthChallenge>;
pub type SerialResult = CaseResult<Option<[u8; 8]>>;
pub type EqSelection = Option<u8>;
type V1EqBaseSettings = compat::v1::EqBaseSettings;
type V1EqResult = compat::v1::EqResult;
type V1EqSlotUpdate = compat::v1::EqSlotUpdate;
type V1KeymapResult = compat::v1::KeymapResult;
type V1KeymapEntry = compat::v1::KeymapEntry;
type V1ComboResult = compat::v1::ComboResult;
type V1ComboSlotUpdate = compat::v1::ComboSlotUpdate;
type V1KeyEvent = compat::v1::KeyEvent;

endpoints! {
    list = ENDPOINT_LIST;
    | EndpointTy           | RequestTy        | ResponseTy        | Path                    |
    | ----------           | ---------        | ----------        | ----                    |
    | GetDeviceInfo        | ()               | DeviceInfo        | "device/info"           |
    | GetDiagnostics       | ()               | DiagnosticsResult | "system/diagnostics"    |
    | GetTelemetry         | ()               | TelemetryResult   | "system/telemetry"      |
    | GetPresence          | ()               | PresenceStatus    | "system/presence"       |
    | GetAuthStatus        | ()               | AuthStatus        | "auth/status"           |
    | AuthPair             | PairHostRequest  | SlotIndexResult   | "auth/pair"             |
    | GetAuthChallenge     | ()               | AuthChallengeResult | "auth/challenge"      |
    | AuthVerify           | AuthVerifyRequest | SlotIndexResult  | "auth/verify"           |
    | AuthRevoke           | u8               | Ack               | "auth/revoke"           |
    | AuthUnpair           | ()               | Ack               | "auth/unpair"           |
    | AuthLock             | ()               | Ack               | "auth/lock"             |
    | RotateSerial         | ()               | SerialResult      | "device/rotate-serial"  |
    | SubscribeEvents      | EventMask        | EventsResult      | "events/subscribe"      |
    | GetAudioStatus       | ()               | AudioStatus       | "audio/status"          |
    | GetOutputSettings    | ()               | OutputSettings    | "audio/output/get"      |
    | SetOutputSettings    | OutputSettings   | Ack               | "audio/output/set"      |
    | GetDspSettings       | ()               | DspSettings       | "audio/dsp/get"         |
    | SetDspSettings       | DspSettings      | Ack               | "audio/dsp/set"         |
    | GetDacExtras         | ()               | DacExtras         | "audio/dac-extras/get"  |
    | SetDacExtras         | DacExtras        | Ack               | "audio/dac-extras/set"  |
    | MeasureImpedance     | ()               | ImpedanceResult   | "audio/impedance"       |
    | GetAudioMeters       | ()               | AudioMeters       | "audio/meters"          |
    | GetAudioSpectrum     | ()               | AudioSpectrum     | "audio/spectrum"        |
    | GetDspExtras         | ()               | DspExtras         | "audio/dsp-extras/get"  |
    | SetDspExtras         | DspExtras        | Ack               | "audio/dsp-extras/set"  |
    | GetEqBase            | ()               | V1EqBaseSettings  | "audio/eq/base/get"     |
    | SetEqBase            | V1EqBaseSettings | Ack               | "audio/eq/base/set"     |
    | GetEqBaseV2          | ()               | EqBaseSettings    | "audio/eq/base/v2/get"  |
    | SetEqBaseV2          | EqBaseSettings   | Ack               | "audio/eq/base/v2/set"  |
    | GetToneEq            | ()               | ToneEqSettings    | "audio/eq/tone/get"     |
    | SetToneEq            | ToneEqSettings   | Ack               | "audio/eq/tone/set"     |
    | PlayTestTone         | TestToneRequest  | Ack               | "audio/test-tone"       |
    | GetEq                | u8               | V1EqResult        | "audio/eq/get"          |
    | SetEq                | V1EqSlotUpdate   | Ack               | "audio/eq/set"          |
    | GetEqV2              | u8               | EqResult          | "audio/eq/v2/get"       |
    | SetEqV2              | EqSlotUpdate     | Ack               | "audio/eq/v2/set"       |
    | SelectEq             | EqSelection      | Ack               | "audio/eq/select"       |
    | GetMic               | ()               | MicResult         | "audio/mic/get"         |
    | SetMic               | MicSettings      | Ack               | "audio/mic/set"         |
    | GetJackSettings      | ()               | JackSettings      | "audio/jack/get"        |
    | SetJackSettings      | JackSettings     | Ack               | "audio/jack/set"        |
    | GetJackAutoStatus    | ()               | JackAutoStatus    | "audio/jack/status"     |
    | GetHwVolume          | ()               | HwVolumeSettings  | "audio/volume/get"      |
    | SetHwVolume          | HwVolumeSettings | Ack               | "audio/volume/set"      |
    | GetSoundEngine       | ()               | SoundEngineSettings | "audio/engine/get"    |
    | SetSoundEngine       | SoundEngineSettings | Ack            | "audio/engine/set"      |
    | GetKeymap            | KeymapPage       | V1KeymapResult    | "keys/map/get"          |
    | SetKey               | V1KeymapEntry    | Ack               | "keys/map/set"          |
    | GetKeymapV2          | KeymapPage       | KeymapResult      | "keys/map/v2/get"       |
    | SetKeyV2             | KeymapEntry      | Ack               | "keys/map/v2/set"       |
    | ClearKeymap          | ()               | Ack               | "keys/map/clear"        |
    | GetMacro             | u8               | MacroResult       | "keys/macro/get"        |
    | SetMacro             | MacroSlotUpdate  | Ack               | "keys/macro/set"        |
    | GetCombo             | u8               | V1ComboResult     | "keys/combo/get"        |
    | SetCombo             | V1ComboSlotUpdate | Ack              | "keys/combo/set"        |
    | GetComboV2           | u8               | ComboResult       | "keys/combo/v2/get"     |
    | SetComboV2           | ComboSlotUpdate  | Ack               | "keys/combo/v2/set"     |
    | GetKeyConfig         | ()               | KeyConfig         | "keys/config/get"       |
    | SetKeyConfig         | KeyConfig        | Ack               | "keys/config/set"       |
    | GetMediaGestures     | ()               | MediaGestures     | "keys/media/get"        |
    | SetMediaGestures     | MediaGestures    | Ack               | "keys/media/set"        |
    | GetHoldSettings      | ()               | HoldSettings      | "keys/hold/get"         |
    | SetHoldSettings      | HoldSettings     | Ack               | "keys/hold/set"         |
    | GetHoldStatus        | ()               | HoldStatus        | "keys/hold/status"      |
    | SetHoldMode          | HoldMode         | Ack               | "keys/hold/mode"        |
    | GetKeyboardStatus    | ()               | KeyboardStatus    | "keys/status"           |
    | SaveSettings         | ()               | Ack               | "settings/save"         |
    | ResetSettings        | SettingsScope    | Ack               | "settings/reset"        |
    | GetSlots             | ()               | SlotTable         | "system/slots"          |
    | Reboot               | RebootTarget     | Ack               | "system/reboot"         |
    | ConfirmBoot          | ()               | Ack               | "system/confirm"        |
    | UpdateBegin          | UpdateManifest   | Ack               | "update/begin"          |
    | UpdateChunk          | UpdateBlock      | CountResult       | "update/chunk"          |
    | UpdateFinish         | ()               | SlotResult        | "update/finish"         |
    | DevUnlock            | DevUnlockRequest | Ack               | "dev/unlock"            |
    | DevPeek              | PeekRequest      | WordsResult       | "dev/peek"              |
    | DevPoke              | PokeRequest      | CountResult       | "dev/poke"              |
    | DevI2c               | I2cRequest       | I2cResult         | "dev/i2c"               |
    | DevUartSend          | ByteBlock        | Ack               | "dev/uart/send"         |
    | DevFault             | FaultKind        | Ack               | "dev/fault"             |
    | DevFlashTest         | ()               | FlashTestResult   | "dev/flash/test"        |
    | DevAudio             | AudioBenchRequest | AudioBenchResult | "dev/audio"             |
}

topics! {
    list = TOPICS_OUT_LIST;
    direction = TopicDirection::ToClient;
    | TopicTy              | MessageTy        | Path                    |
    | -------              | ---------        | ----                    |
    | AudioStatusTopic     | AudioStatus      | "audio/status/changed"  |
    | KeyEventTopic        | V1KeyEvent       | "keys/events"           |
    | KeyEventV2Topic      | KeyEvent         | "keys/events/v2"        |
    | LogTopic             | LogLine          | "log"                   |
    | UartMirrorTopic      | ByteBlock        | "dev/uart/mirror"       |
}

topics! {
    list = TOPICS_IN_LIST;
    direction = TopicDirection::ToServer;
    | TopicTy              | MessageTy        | Path                    |
    | -------              | ---------        | ----                    |
}
