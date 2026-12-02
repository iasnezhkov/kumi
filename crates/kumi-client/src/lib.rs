// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use std::fmt;

use kumi_icd::{
    AudioBench, AudioBenchRequest, AudioMeters, AudioSpectrum, AudioStart, AudioStatus, AuthChallenge, AuthLock, AuthPair,
    AuthRevoke, AuthStatus, AuthUnpair, AuthVerify, AuthVerifyRequest, BYTE_BLOCK, ByteBlock, CaseError, CaseResult, ClearKeymap,
    ComboSlotUpdate, ConfirmBoot, DacExtras, DevAudio, DevFault, DevFlashTest, DevI2c, DevPeek, DevPoke, DevUartSend, DevUnlock,
    DevUnlockRequest, DeviceInfo, Diagnostics, DspExtras, DspSettings, EqBaseSettings, EqProfile, EqSelection, EqSlotUpdate,
    EventMask, FaultKind, FlashTestReport, GetAudioMeters, GetAudioSpectrum, GetAudioStatus, GetAuthChallenge, GetAuthStatus,
    GetCombo, GetComboV2, GetDacExtras, GetDeviceInfo, GetDiagnostics, GetDspExtras, GetDspSettings, GetEq, GetEqBase,
    GetEqBaseV2, GetEqV2, GetHoldSettings, GetHoldStatus, GetHwVolume, GetJackAutoStatus, GetJackSettings, GetKeyConfig,
    GetKeyboardStatus, GetKeymap, GetKeymapV2, GetMacro, GetMediaGestures, GetMic, GetOutputSettings, GetPresence, GetSlots,
    GetSoundEngine, GetTelemetry, GetToneEq, HoldMode, HoldSettings, HoldStatus, HwVolumeSettings, I2cReply, I2cRequest,
    ImpedanceReport, JackAutoStatus, JackSettings, KeyAction, KeyCombo, KeyConfig, KeyboardStatus, KeymapChunk, KeymapEntry,
    KeymapPage, LAYERS, MacroProgram, MacroSlotUpdate, MeasureImpedance, MediaGestures, MicSettings, OutputSettings,
    PairHostRequest, PeekRequest, PingEndpoint, PlayTestTone, PokeRequest, PresenceStatus, Reboot, RebootTarget, ResetSettings,
    RotateSerial, SaveSettings, SelectEq, SetCombo, SetComboV2, SetDacExtras, SetDspExtras, SetDspSettings, SetEq, SetEqBase,
    SetEqBaseV2, SetEqV2, SetHoldMode, SetHoldSettings, SetHwVolume, SetJackSettings, SetKey, SetKeyConfig, SetKeyV2, SetMacro,
    SetMediaGestures, SetMic, SetOutputSettings, SetSoundEngine, SetToneEq, SettingsScope, SlotTable, SoundEngineSettings,
    SubscribeEvents, SystemTelemetry, TestToneRequest, ToneEqSettings, WordBlock,
};
use postcard_rpc::{Endpoint, Key};
use serde::Serialize;
use serde::de::DeserializeOwned;

#[cfg(feature = "adb")]
pub mod bridge;
pub mod events;
pub mod update;
#[cfg(feature = "usb")]
pub mod usb;
#[cfg(feature = "virtual-case")]
pub mod virtual_case;
pub mod wire;

pub use events::Event;
pub use kumi_icd;
use wire::{FrameError, FrameLink, FrameTransport};

pub const PROTOCOL_VERSION: u16 = kumi_icd::PROTOCOL_VERSION;

pub trait Transport {
    type Error;

    fn request(&mut self, request: Key, response: Key, payload: &[u8]) -> Result<Vec<u8>, Self::Error>;

    fn is_unknown_endpoint(_error: &Self::Error) -> bool {
        false
    }
}

#[derive(Debug, PartialEq)]
#[non_exhaustive]
pub enum ClientError<E> {
    Transport(E),
    Encode,
    Decode,
    Case(CaseError),
}

impl<E> ClientError<E> {
    pub fn case_error(&self) -> Option<CaseError> {
        match self {
            ClientError::Case(error) => Some(*error),
            _ => None,
        }
    }

    pub fn is_unsupported(&self) -> bool {
        self.case_error() == Some(CaseError::Unsupported)
    }

    pub fn is_not_unlocked(&self) -> bool {
        self.case_error() == Some(CaseError::NotUnlocked)
    }

    pub fn is_presence_required(&self) -> bool {
        self.case_error() == Some(CaseError::PresenceRequired)
    }
}

impl<E> ClientError<FrameError<E>> {
    pub fn is_unknown_endpoint(&self) -> bool {
        matches!(self, ClientError::Transport(FrameError::Wire(postcard_rpc::standard_icd::WireError::UnknownKey)))
    }

    pub fn is_link(&self) -> bool {
        matches!(self, ClientError::Transport(FrameError::Link(_) | FrameError::NoReply))
    }
}

impl<E: fmt::Display> fmt::Display for ClientError<E> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ClientError::Transport(error) => write!(f, "transport: {error}"),
            ClientError::Encode => f.write_str("the request does not fit the protocol types"),
            ClientError::Decode => f.write_str("the reply does not decode as the endpoint's response"),
            ClientError::Case(error) => write!(f, "the case answered {error}"),
        }
    }
}

impl<E: std::error::Error + 'static> std::error::Error for ClientError<E> {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            ClientError::Transport(error) => Some(error),
            ClientError::Case(error) => Some(error),
            _ => None,
        }
    }
}

pub struct Client<T> {
    transport: T,
}

impl<T: Transport> Client<T> {
    pub fn new(transport: T) -> Self {
        Self { transport }
    }

    pub fn transport_mut(&mut self) -> &mut T {
        &mut self.transport
    }

    pub fn into_transport(self) -> T {
        self.transport
    }

    fn call_keys<Req, Resp>(&mut self, req_key: Key, resp_key: Key, request: &Req) -> Result<Resp, ClientError<T::Error>>
    where
        Req: Serialize,
        Resp: DeserializeOwned,
    {
        let payload = postcard::to_allocvec(request).map_err(|_| ClientError::Encode)?;
        let response = self.transport.request(req_key, resp_key, &payload).map_err(ClientError::Transport)?;
        postcard::from_bytes::<Resp>(&response).map_err(|_| ClientError::Decode)
    }

    fn call_case_keys<Req, R>(&mut self, req_key: Key, resp_key: Key, request: &Req) -> Result<R, ClientError<T::Error>>
    where
        Req: Serialize,
        R: DeserializeOwned,
    {
        self.call_keys::<Req, CaseResult<R>>(req_key, resp_key, request)?.map_err(ClientError::Case)
    }

    fn is_unknown_err(error: &ClientError<T::Error>) -> bool {
        matches!(error, ClientError::Transport(e) if T::is_unknown_endpoint(e))
    }

    pub fn call<E: Endpoint>(&mut self, request: &E::Request) -> Result<E::Response, ClientError<T::Error>>
    where
        E::Request: Serialize,
        E::Response: DeserializeOwned,
    {
        self.call_keys::<E::Request, E::Response>(E::REQ_KEY, E::RESP_KEY, request)
    }

    pub fn call_case<E, R>(&mut self, request: &E::Request) -> Result<R, ClientError<T::Error>>
    where
        E: Endpoint<Response = CaseResult<R>>,
        E::Request: Serialize,
        R: DeserializeOwned,
    {
        self.call::<E>(request)?.map_err(ClientError::Case)
    }

    pub fn ping(&mut self, value: u32) -> Result<u32, ClientError<T::Error>> {
        self.call::<PingEndpoint>(&value)
    }

    pub fn device_info(&mut self) -> Result<DeviceInfo, ClientError<T::Error>> {
        self.call::<GetDeviceInfo>(&())
    }

    pub fn diagnostics(&mut self) -> Result<Diagnostics, ClientError<T::Error>> {
        self.call_case::<GetDiagnostics, _>(&())
    }

    pub fn telemetry(&mut self) -> Result<SystemTelemetry, ClientError<T::Error>> {
        self.call_case::<GetTelemetry, _>(&())
    }

    pub fn presence(&mut self) -> Result<PresenceStatus, ClientError<T::Error>> {
        self.call::<GetPresence>(&())
    }

    pub fn auth_status(&mut self) -> Result<AuthStatus, ClientError<T::Error>> {
        self.call::<GetAuthStatus>(&())
    }

    pub fn auth_pair(&mut self, request: PairHostRequest) -> Result<u8, ClientError<T::Error>> {
        self.call_case::<AuthPair, _>(&request)
    }

    pub fn auth_challenge(&mut self) -> Result<AuthChallenge, ClientError<T::Error>> {
        self.call_case::<GetAuthChallenge, _>(&())
    }

    pub fn auth_verify(&mut self, request: AuthVerifyRequest) -> Result<u8, ClientError<T::Error>> {
        self.call_case::<AuthVerify, _>(&request)
    }

    pub fn auth_revoke(&mut self, slot: u8) -> Result<(), ClientError<T::Error>> {
        self.call_case::<AuthRevoke, _>(&slot)
    }

    pub fn auth_unpair(&mut self) -> Result<(), ClientError<T::Error>> {
        self.call_case::<AuthUnpair, _>(&())
    }

    pub fn auth_lock(&mut self) -> Result<(), ClientError<T::Error>> {
        self.call_case::<AuthLock, _>(&())
    }

    pub fn rotate_serial(&mut self) -> Result<Option<[u8; 8]>, ClientError<T::Error>> {
        self.call_case::<RotateSerial, _>(&())
    }

    pub fn subscribe(&mut self, events: EventMask) -> Result<EventMask, ClientError<T::Error>> {
        self.call_case::<SubscribeEvents, _>(&events)
    }

    pub fn audio_status(&mut self) -> Result<AudioStatus, ClientError<T::Error>> {
        self.call::<GetAudioStatus>(&())
    }

    pub fn keyboard_status(&mut self) -> Result<KeyboardStatus, ClientError<T::Error>> {
        self.call::<GetKeyboardStatus>(&())
    }

    pub fn slots(&mut self) -> Result<SlotTable, ClientError<T::Error>> {
        self.call::<GetSlots>(&())
    }

    pub fn output(&mut self) -> Result<OutputSettings, ClientError<T::Error>> {
        self.call::<GetOutputSettings>(&())
    }

    pub fn set_output(&mut self, output: OutputSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetOutputSettings, _>(&output)
    }

    pub fn dsp(&mut self) -> Result<DspSettings, ClientError<T::Error>> {
        self.call::<GetDspSettings>(&())
    }

    pub fn set_dsp(&mut self, dsp: DspSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetDspSettings, _>(&dsp)
    }

    pub fn dac_extras(&mut self) -> Result<DacExtras, ClientError<T::Error>> {
        self.call::<GetDacExtras>(&())
    }

    pub fn set_dac_extras(&mut self, extras: DacExtras) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetDacExtras, _>(&extras)
    }

    pub fn measure_impedance(&mut self) -> Result<ImpedanceReport, ClientError<T::Error>> {
        self.call_case::<MeasureImpedance, _>(&())
    }

    pub fn audio_meters(&mut self) -> Result<AudioMeters, ClientError<T::Error>> {
        self.call::<GetAudioMeters>(&())
    }

    pub fn audio_spectrum(&mut self) -> Result<AudioSpectrum, ClientError<T::Error>> {
        self.call::<GetAudioSpectrum>(&())
    }

    pub fn dsp_extras(&mut self) -> Result<DspExtras, ClientError<T::Error>> {
        self.call::<GetDspExtras>(&())
    }

    pub fn set_dsp_extras(&mut self, extras: DspExtras) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetDspExtras, _>(&extras)
    }

    pub fn eq_base(&mut self) -> Result<EqBaseSettings, ClientError<T::Error>> {
        match self.call::<GetEqBaseV2>(&()) {
            Err(err) if Self::is_unknown_err(&err) => self.call_keys(GetEqBase::REQ_KEY, GetEqBase::RESP_KEY, &()),
            other => other,
        }
    }

    pub fn set_eq_base(&mut self, base: EqBaseSettings) -> Result<(), ClientError<T::Error>> {
        match self.call_case::<SetEqBaseV2, _>(&base) {
            Err(err) if Self::is_unknown_err(&err) => {
                if !base.is_v1() {
                    return Err(ClientError::Case(CaseError::Unsupported));
                }
                self.call_case_keys(SetEqBase::REQ_KEY, SetEqBase::RESP_KEY, &base)
            }
            other => other,
        }
    }

    pub fn tone_eq(&mut self) -> Result<ToneEqSettings, ClientError<T::Error>> {
        self.call::<GetToneEq>(&())
    }

    pub fn set_tone_eq(&mut self, tone: ToneEqSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetToneEq, _>(&tone)
    }

    pub fn play_test_tone(&mut self, request: TestToneRequest) -> Result<(), ClientError<T::Error>> {
        self.call_case::<PlayTestTone, _>(&request)
    }

    pub fn eq(&mut self, slot: u8) -> Result<Option<EqProfile>, ClientError<T::Error>> {
        match self.call_case::<GetEqV2, _>(&slot) {
            Err(err) if Self::is_unknown_err(&err) => self.call_case_keys(GetEq::REQ_KEY, GetEq::RESP_KEY, &slot),
            other => other,
        }
    }

    pub fn set_eq(&mut self, update: EqSlotUpdate) -> Result<(), ClientError<T::Error>> {
        match self.call_case::<SetEqV2, _>(&update) {
            Err(err) if Self::is_unknown_err(&err) => {
                if !update.is_v1() {
                    return Err(ClientError::Case(CaseError::Unsupported));
                }
                self.call_case_keys(SetEq::REQ_KEY, SetEq::RESP_KEY, &update)
            }
            other => other,
        }
    }

    pub fn select_eq(&mut self, selection: EqSelection) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SelectEq, _>(&selection)
    }

    pub fn mic(&mut self) -> Result<MicSettings, ClientError<T::Error>> {
        self.call_case::<GetMic, _>(&())
    }

    pub fn set_mic(&mut self, mic: MicSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetMic, _>(&mic)
    }

    pub fn jack_settings(&mut self) -> Result<JackSettings, ClientError<T::Error>> {
        self.call::<GetJackSettings>(&())
    }

    pub fn set_jack_settings(&mut self, jack: JackSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetJackSettings, _>(&jack)
    }

    pub fn jack_auto_status(&mut self) -> Result<JackAutoStatus, ClientError<T::Error>> {
        self.call::<GetJackAutoStatus>(&())
    }

    pub fn hw_volume(&mut self) -> Result<HwVolumeSettings, ClientError<T::Error>> {
        self.call::<GetHwVolume>(&())
    }

    pub fn set_hw_volume(&mut self, volume: HwVolumeSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetHwVolume, _>(&volume)
    }

    pub fn sound_engine(&mut self) -> Result<SoundEngineSettings, ClientError<T::Error>> {
        self.call::<GetSoundEngine>(&())
    }

    pub fn set_sound_engine(&mut self, engine: SoundEngineSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetSoundEngine, _>(&engine)
    }

    pub fn hold_settings(&mut self) -> Result<HoldSettings, ClientError<T::Error>> {
        self.call::<GetHoldSettings>(&())
    }

    pub fn set_hold_settings(&mut self, hold: HoldSettings) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetHoldSettings, _>(&hold)
    }

    pub fn hold_status(&mut self) -> Result<HoldStatus, ClientError<T::Error>> {
        self.call::<GetHoldStatus>(&())
    }

    pub fn set_hold_mode(&mut self, mode: HoldMode) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetHoldMode, _>(&mode)
    }

    pub fn keymap(&mut self, page: KeymapPage) -> Result<KeymapChunk, ClientError<T::Error>> {
        match self.call_case::<GetKeymapV2, _>(&page) {
            Err(err) if Self::is_unknown_err(&err) => self.call_case_keys(GetKeymap::REQ_KEY, GetKeymap::RESP_KEY, &page),
            other => other,
        }
    }

    pub fn keymap_all(&mut self, layer: u8) -> Result<Vec<KeymapEntry>, ClientError<T::Error>> {
        let mut entries = Vec::new();
        let mut start = 0u8;
        loop {
            let chunk = self.keymap(KeymapPage { layer, start })?;
            let next = chunk.entries.last().map(|entry| entry.source.checked_add(1));
            entries.extend_from_slice(&chunk.entries);
            match next {
                Some(Some(next)) if chunk.more && next > start => start = next,
                _ => return Ok(entries),
            }
        }
    }

    pub fn keymap_layers(&mut self) -> Result<Vec<KeymapEntry>, ClientError<T::Error>> {
        let mut entries = Vec::new();
        for layer in 0..LAYERS {
            entries.extend(self.keymap_all(layer)?);
        }
        Ok(entries)
    }

    pub fn set_key(&mut self, entry: KeymapEntry) -> Result<(), ClientError<T::Error>> {
        match self.call_case::<SetKeyV2, _>(&entry) {
            Err(err) if Self::is_unknown_err(&err) => {
                if !entry.is_v1() {
                    return Err(ClientError::Case(CaseError::Unsupported));
                }
                self.call_case_keys(SetKey::REQ_KEY, SetKey::RESP_KEY, &entry)
            }
            other => other,
        }
    }

    pub fn unmap_key(&mut self, layer: u8, source: u8) -> Result<(), ClientError<T::Error>> {
        self.set_key(KeymapEntry { layer, source, action: KeyAction::Transparent })
    }

    pub fn clear_keymap(&mut self) -> Result<(), ClientError<T::Error>> {
        self.call_case::<ClearKeymap, _>(&())
    }

    pub fn macro_slot(&mut self, slot: u8) -> Result<Option<MacroProgram>, ClientError<T::Error>> {
        self.call_case::<GetMacro, _>(&slot)
    }

    pub fn set_macro(&mut self, update: MacroSlotUpdate) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetMacro, _>(&update)
    }

    pub fn combo_slot(&mut self, slot: u8) -> Result<Option<KeyCombo>, ClientError<T::Error>> {
        match self.call_case::<GetComboV2, _>(&slot) {
            Err(err) if Self::is_unknown_err(&err) => self.call_case_keys(GetCombo::REQ_KEY, GetCombo::RESP_KEY, &slot),
            other => other,
        }
    }

    pub fn set_combo(&mut self, update: ComboSlotUpdate) -> Result<(), ClientError<T::Error>> {
        match self.call_case::<SetComboV2, _>(&update) {
            Err(err) if Self::is_unknown_err(&err) => {
                if !update.is_v1() {
                    return Err(ClientError::Case(CaseError::Unsupported));
                }
                self.call_case_keys(SetCombo::REQ_KEY, SetCombo::RESP_KEY, &update)
            }
            other => other,
        }
    }

    pub fn key_config(&mut self) -> Result<KeyConfig, ClientError<T::Error>> {
        self.call::<GetKeyConfig>(&())
    }

    pub fn set_key_config(&mut self, config: KeyConfig) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetKeyConfig, _>(&config)
    }

    pub fn media_gestures(&mut self) -> Result<MediaGestures, ClientError<T::Error>> {
        self.call::<GetMediaGestures>(&())
    }

    pub fn set_media_gestures(&mut self, gestures: MediaGestures) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SetMediaGestures, _>(&gestures)
    }

    pub fn save_settings(&mut self) -> Result<(), ClientError<T::Error>> {
        self.call_case::<SaveSettings, _>(&())
    }

    pub fn reset_settings(&mut self, scope: SettingsScope) -> Result<(), ClientError<T::Error>> {
        self.call_case::<ResetSettings, _>(&scope)
    }

    pub fn reboot(&mut self, target: RebootTarget) -> Result<(), ClientError<T::Error>> {
        self.call_case::<Reboot, _>(&target)
    }

    pub fn confirm_boot(&mut self) -> Result<(), ClientError<T::Error>> {
        self.call_case::<ConfirmBoot, _>(&())
    }

    pub fn dev_unlock(&mut self, seconds: u16) -> Result<(), ClientError<T::Error>> {
        self.call_case::<DevUnlock, _>(&DevUnlockRequest { seconds })
    }

    pub fn dev_peek(&mut self, address: u32, words: u8) -> Result<WordBlock, ClientError<T::Error>> {
        self.call_case::<DevPeek, _>(&PeekRequest { address, words })
    }

    pub fn dev_poke(&mut self, address: u32, value: u32, mask: u32) -> Result<u32, ClientError<T::Error>> {
        self.call_case::<DevPoke, _>(&PokeRequest { address, value, mask })
    }

    pub fn dev_i2c(&mut self, bus: u8, address: u8, write: &[u8], read: u8) -> Result<I2cReply, ClientError<T::Error>> {
        let write = heapless::Vec::<u8, BYTE_BLOCK>::from_slice(write).map_err(|_| ClientError::Encode)?;
        self.call_case::<DevI2c, _>(&I2cRequest { bus, address, write, read })
    }

    pub fn dev_uart_send(&mut self, bytes: &[u8]) -> Result<(), ClientError<T::Error>> {
        let bytes = heapless::Vec::<u8, BYTE_BLOCK>::from_slice(bytes).map_err(|_| ClientError::Encode)?;
        self.call_case::<DevUartSend, _>(&ByteBlock { bytes })
    }

    pub fn dev_fault(&mut self, kind: FaultKind) -> Result<(), ClientError<T::Error>> {
        self.call_case::<DevFault, _>(&kind)
    }

    pub fn dev_flash_test(&mut self) -> Result<FlashTestReport, ClientError<T::Error>> {
        self.call_case::<DevFlashTest, _>(&())
    }

    pub fn audio_bench(&mut self, request: AudioBenchRequest) -> Result<AudioBench, ClientError<T::Error>> {
        self.call_case::<DevAudio, _>(&request)
    }

    pub fn audio_bench_calibrate(&mut self) -> Result<AudioBench, ClientError<T::Error>> {
        self.audio_bench(AudioBenchRequest::Calibrate)
    }

    pub fn audio_bench_start(&mut self, start: AudioStart) -> Result<AudioBench, ClientError<T::Error>> {
        self.audio_bench(AudioBenchRequest::Start(start))
    }

    pub fn audio_bench_stop(&mut self) -> Result<AudioBench, ClientError<T::Error>> {
        self.audio_bench(AudioBenchRequest::Stop)
    }

    pub fn audio_bench_status(&mut self) -> Result<AudioBench, ClientError<T::Error>> {
        self.audio_bench(AudioBenchRequest::Status)
    }
}

impl<L: FrameLink> Client<FrameTransport<L>> {
    pub fn over(link: L) -> Self {
        Self::new(FrameTransport::new(link))
    }

    pub fn link_mut(&mut self) -> &mut L {
        self.transport.link_mut()
    }

    pub fn events(&mut self, max_frames: usize) -> Result<Vec<Event>, ClientError<FrameError<L::Error>>> {
        self.transport.poll_events(max_frames).map_err(ClientError::Transport)
    }

    pub fn take_events(&mut self) -> Vec<Event> {
        self.transport.take_events()
    }
}
