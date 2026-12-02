// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#![cfg_attr(not(test), no_std)]

use kumi_control::Controls;
use kumi_icd::frame;
use kumi_icd::{
    Ack, AudioBenchRequest, AudioBenchResult, AudioMeters, AudioSpectrum, AudioStatus, AuthChallengeResult, AuthStatus,
    AuthVerifyRequest, ByteBlock, CaseError, ComboSlotUpdate, CountResult, DacExtras, DevUnlockRequest, DeviceInfo,
    DiagnosticsResult, EqBaseSettings, EqSelection, EqSlotUpdate, EventMask, EventsResult, FaultKind, FlashTestResult, HoldMode,
    HoldStatus, HwVolumeSettings, I2cRequest, I2cResult, ImpedanceResult, JackAutoStatus, KeyAction, KeyboardStatus,
    KeymapEntry, KeymapPage, PairHostRequest, PeekRequest, PokeRequest, PresenceStatus, RebootTarget, SerialResult,
    SettingsScope, SlotIndexResult, SlotResult, SlotTable, TelemetryResult, TestToneRequest, UpdateBlock, UpdateManifest,
    WordsResult,
};
use kumi_icd::{
    AuthLock, AuthPair, AuthRevoke, AuthUnpair, AuthVerify, ClearKeymap, ConfirmBoot, DevAudio, DevFault, DevFlashTest, DevI2c,
    DevPeek, DevPoke, DevUartSend, DevUnlock, GetAudioMeters, GetAudioSpectrum, GetAudioStatus, GetAuthChallenge, GetAuthStatus,
    GetCombo, GetComboV2, GetDacExtras, GetDeviceInfo, GetDiagnostics, GetDspExtras, GetDspSettings, GetEq, GetEqBase,
    GetEqBaseV2, GetEqV2, GetHoldSettings, GetHoldStatus, GetHwVolume, GetJackAutoStatus, GetJackSettings, GetKeyConfig,
    GetKeyboardStatus, GetKeymap, GetKeymapV2, GetMacro, GetMediaGestures, GetMic, GetOutputSettings, GetPresence, GetSlots,
    GetSoundEngine, GetTelemetry, GetToneEq, MeasureImpedance, PingEndpoint, PlayTestTone, Reboot, ResetSettings, RotateSerial,
    SaveSettings, SelectEq, SetCombo, SetComboV2, SetDacExtras, SetDspExtras, SetDspSettings, SetEq, SetEqBase, SetEqBaseV2,
    SetEqV2, SetHoldMode, SetHoldSettings, SetHwVolume, SetJackSettings, SetKey, SetKeyConfig, SetKeyV2, SetMacro,
    SetMediaGestures, SetMic, SetOutputSettings, SetSoundEngine, SetToneEq, SubscribeEvents, UpdateBegin, UpdateChunk,
    UpdateFinish,
};
use kumi_settings::StoredSettings;
use postcard_rpc::header::VarKey;
use postcard_rpc::standard_icd::{ERROR_KEY, WireError};
use postcard_rpc::{Endpoint, Key, Key2, Key4};
use serde::Serialize;
use serde::de::DeserializeOwned;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DispatchError {
    UnknownKey,
    KeyTooSmall,
    Decode,
    Encode,
}

impl From<DispatchError> for WireError {
    fn from(error: DispatchError) -> Self {
        match error {
            DispatchError::UnknownKey => WireError::UnknownKey,
            DispatchError::KeyTooSmall => WireError::KeyTooSmall,
            DispatchError::Decode => WireError::DeserFailed,
            DispatchError::Encode => WireError::SerFailed,
        }
    }
}

pub trait Provider {
    fn audio_supported(&self) -> bool {
        true
    }

    fn device_info(&mut self) -> DeviceInfo;
    fn audio_status(&mut self) -> AudioStatus;
    fn keyboard_status(&mut self) -> KeyboardStatus;
    fn slots(&mut self) -> SlotTable;
    fn save(&mut self, settings: &StoredSettings) -> Ack;
    fn reboot(&mut self, target: RebootTarget) -> Ack;
    fn confirm_boot(&mut self) -> Ack;

    fn diagnostics(&mut self) -> DiagnosticsResult {
        Err(CaseError::Unsupported)
    }
    fn telemetry(&mut self) -> TelemetryResult {
        Err(CaseError::Unsupported)
    }
    fn presence(&mut self) -> PresenceStatus {
        PresenceStatus::default()
    }
    fn require_tier1(&mut self) -> Ack {
        Ok(())
    }
    fn auth_status(&mut self, controls: &Controls) -> AuthStatus {
        let _ = controls;
        AuthStatus::default()
    }
    fn auth_pair(&mut self, controls: &mut Controls, request: PairHostRequest) -> SlotIndexResult {
        let _ = (controls, request);
        Err(CaseError::Unsupported)
    }
    fn auth_challenge(&mut self) -> AuthChallengeResult {
        Err(CaseError::Unsupported)
    }
    fn auth_verify(&mut self, controls: &Controls, request: AuthVerifyRequest) -> SlotIndexResult {
        let _ = (controls, request);
        Err(CaseError::Unsupported)
    }
    fn auth_revoke(&mut self, controls: &mut Controls, slot: u8) -> Ack {
        let _ = (controls, slot);
        Err(CaseError::Unsupported)
    }
    fn auth_unpair(&mut self, controls: &mut Controls) -> Ack {
        let _ = controls;
        Err(CaseError::Unsupported)
    }
    fn auth_lock(&mut self) -> Ack {
        Err(CaseError::Unsupported)
    }
    fn rotate_serial(&mut self, controls: &mut Controls) -> SerialResult {
        let _ = controls;
        Err(CaseError::Unsupported)
    }
    fn measure_impedance(&mut self) -> ImpedanceResult {
        Err(CaseError::Unsupported)
    }
    fn audio_meters(&mut self) -> AudioMeters {
        AudioMeters::default()
    }
    fn audio_spectrum(&mut self) -> AudioSpectrum {
        AudioSpectrum::default()
    }
    fn play_test_tone(&mut self, request: TestToneRequest) -> Ack {
        let _ = request;
        Err(CaseError::Unsupported)
    }
    fn jack_auto_status(&mut self, controls: &Controls) -> JackAutoStatus {
        JackAutoStatus {
            effective_class_h: controls.dac_extras().class_h,
            effective_limit_centi_db: controls.output().volume_limit_centi_db,
            effective_eq: controls.active_eq(),
            effective_hw_volume_centi_db: controls.hw_volume().hw_volume_centi_db,
            ..JackAutoStatus::default()
        }
    }
    fn hold_status(&mut self) -> HoldStatus {
        HoldStatus::default()
    }
    fn set_hold_mode(&mut self, mode: HoldMode) -> Ack {
        let _ = mode;
        Err(CaseError::Unsupported)
    }
    fn on_dac_extras_changed(&mut self, prev: DacExtras, next: DacExtras) {
        let _ = (prev, next);
    }
    fn on_eq_selected(&mut self, selection: EqSelection) {
        let _ = selection;
    }
    fn on_hw_volume_changed(&mut self, prev: HwVolumeSettings, next: HwVolumeSettings) {
        let _ = (prev, next);
    }
    fn subscribe(&mut self, events: EventMask) -> EventsResult {
        let _ = events;
        Err(CaseError::Unsupported)
    }
    fn update_begin(&mut self, manifest: UpdateManifest) -> Ack {
        let _ = manifest;
        Err(CaseError::Unsupported)
    }
    fn update_chunk(&mut self, block: UpdateBlock) -> CountResult {
        let _ = block;
        Err(CaseError::Unsupported)
    }
    fn update_finish(&mut self) -> SlotResult {
        Err(CaseError::Unsupported)
    }
    fn dev_unlock(&mut self, request: DevUnlockRequest) -> Ack {
        let _ = request;
        Err(CaseError::Unsupported)
    }
    fn dev_peek(&mut self, request: PeekRequest) -> WordsResult {
        let _ = request;
        Err(CaseError::Unsupported)
    }
    fn dev_poke(&mut self, request: PokeRequest) -> CountResult {
        let _ = request;
        Err(CaseError::Unsupported)
    }
    fn dev_i2c(&mut self, request: I2cRequest) -> I2cResult {
        let _ = request;
        Err(CaseError::Unsupported)
    }
    fn dev_uart(&mut self, block: ByteBlock) -> Ack {
        let _ = block;
        Err(CaseError::Unsupported)
    }
    fn dev_fault(&mut self, kind: FaultKind) -> Ack {
        let _ = kind;
        Err(CaseError::Unsupported)
    }
    fn dev_flash_test(&mut self) -> FlashTestResult {
        Err(CaseError::Unsupported)
    }
    fn dev_audio(&mut self, request: AudioBenchRequest) -> AudioBenchResult {
        let _ = request;
        Err(CaseError::Unsupported)
    }
}

fn reply_key<Req, Resp, F>(resp_key: Key, payload: &[u8], out: &mut [u8], handler: F) -> Result<(Key, usize), DispatchError>
where
    Req: DeserializeOwned,
    Resp: Serialize,
    F: FnOnce(Req) -> Resp,
{
    let request = postcard::from_bytes::<Req>(payload).map_err(|_| DispatchError::Decode)?;
    let response = handler(request);
    let used = postcard::to_slice(&response, out).map_err(|_| DispatchError::Encode)?.len();
    Ok((resp_key, used))
}

fn reply<E, F>(payload: &[u8], out: &mut [u8], handler: F) -> Result<(Key, usize), DispatchError>
where
    E: Endpoint,
    E::Request: DeserializeOwned,
    E::Response: Serialize,
    F: FnOnce(E::Request) -> E::Response,
{
    reply_key::<E::Request, E::Response, F>(E::RESP_KEY, payload, out, handler)
}

const ENDPOINT_KEYS: [Key; 83] = [
    PingEndpoint::REQ_KEY,
    GetDeviceInfo::REQ_KEY,
    GetDiagnostics::REQ_KEY,
    GetTelemetry::REQ_KEY,
    GetPresence::REQ_KEY,
    GetAuthStatus::REQ_KEY,
    AuthPair::REQ_KEY,
    GetAuthChallenge::REQ_KEY,
    AuthVerify::REQ_KEY,
    AuthRevoke::REQ_KEY,
    AuthUnpair::REQ_KEY,
    AuthLock::REQ_KEY,
    RotateSerial::REQ_KEY,
    SubscribeEvents::REQ_KEY,
    GetAudioStatus::REQ_KEY,
    GetOutputSettings::REQ_KEY,
    SetOutputSettings::REQ_KEY,
    GetDspSettings::REQ_KEY,
    SetDspSettings::REQ_KEY,
    GetDacExtras::REQ_KEY,
    SetDacExtras::REQ_KEY,
    MeasureImpedance::REQ_KEY,
    GetAudioMeters::REQ_KEY,
    GetAudioSpectrum::REQ_KEY,
    GetDspExtras::REQ_KEY,
    SetDspExtras::REQ_KEY,
    GetEqBase::REQ_KEY,
    SetEqBase::REQ_KEY,
    GetToneEq::REQ_KEY,
    SetToneEq::REQ_KEY,
    PlayTestTone::REQ_KEY,
    GetEq::REQ_KEY,
    SetEq::REQ_KEY,
    SelectEq::REQ_KEY,
    GetMic::REQ_KEY,
    SetMic::REQ_KEY,
    GetKeymap::REQ_KEY,
    SetKey::REQ_KEY,
    ClearKeymap::REQ_KEY,
    GetMacro::REQ_KEY,
    SetMacro::REQ_KEY,
    GetCombo::REQ_KEY,
    SetCombo::REQ_KEY,
    GetKeyConfig::REQ_KEY,
    SetKeyConfig::REQ_KEY,
    GetMediaGestures::REQ_KEY,
    SetMediaGestures::REQ_KEY,
    GetKeyboardStatus::REQ_KEY,
    SaveSettings::REQ_KEY,
    ResetSettings::REQ_KEY,
    GetSlots::REQ_KEY,
    Reboot::REQ_KEY,
    ConfirmBoot::REQ_KEY,
    UpdateBegin::REQ_KEY,
    UpdateChunk::REQ_KEY,
    UpdateFinish::REQ_KEY,
    DevUnlock::REQ_KEY,
    DevPeek::REQ_KEY,
    DevPoke::REQ_KEY,
    DevI2c::REQ_KEY,
    DevUartSend::REQ_KEY,
    DevFault::REQ_KEY,
    DevFlashTest::REQ_KEY,
    DevAudio::REQ_KEY,
    GetJackSettings::REQ_KEY,
    SetJackSettings::REQ_KEY,
    GetJackAutoStatus::REQ_KEY,
    GetHwVolume::REQ_KEY,
    SetHwVolume::REQ_KEY,
    GetSoundEngine::REQ_KEY,
    SetSoundEngine::REQ_KEY,
    GetHoldSettings::REQ_KEY,
    SetHoldSettings::REQ_KEY,
    GetHoldStatus::REQ_KEY,
    SetHoldMode::REQ_KEY,
    GetEqBaseV2::REQ_KEY,
    SetEqBaseV2::REQ_KEY,
    GetEqV2::REQ_KEY,
    SetEqV2::REQ_KEY,
    GetKeymapV2::REQ_KEY,
    SetKeyV2::REQ_KEY,
    GetComboV2::REQ_KEY,
    SetComboV2::REQ_KEY,
];

fn lookup_endpoint(key: &VarKey) -> Result<usize, DispatchError> {
    if matches!(key, VarKey::Key1(_)) {
        return Err(DispatchError::KeyTooSmall);
    }
    ENDPOINT_KEYS
        .iter()
        .position(|&entry| match key {
            VarKey::Key8(k) => k.to_bytes() == entry.to_bytes(),
            VarKey::Key4(k) => k.to_bytes() == Key4::from_key8(entry).to_bytes(),
            VarKey::Key2(k) => k.to_bytes() == Key2::from_key8(entry).to_bytes(),
            VarKey::Key1(_) => false,
        })
        .ok_or(DispatchError::UnknownKey)
}

fn valid(ok: bool) -> Result<(), CaseError> {
    if ok { Ok(()) } else { Err(CaseError::InvalidArgument) }
}

fn audio<P: Provider>(provider: &P) -> Result<(), CaseError> {
    if provider.audio_supported() { Ok(()) } else { Err(CaseError::Unsupported) }
}

pub fn dispatch<P: Provider>(
    controls: &mut Controls,
    provider: &mut P,
    key: Key,
    payload: &[u8],
    out: &mut [u8],
) -> Result<usize, DispatchError> {
    route(controls, provider, &VarKey::Key8(key), payload, out).map(|(_, used)| used)
}

fn route<P: Provider>(
    controls: &mut Controls,
    provider: &mut P,
    key: &VarKey,
    payload: &[u8],
    out: &mut [u8],
) -> Result<(Key, usize), DispatchError> {
    match lookup_endpoint(key)? {
        0 => reply::<PingEndpoint, _>(payload, out, |value: u32| value),
        1 => reply::<GetDeviceInfo, _>(payload, out, |()| provider.device_info()),
        2 => reply::<GetDiagnostics, _>(payload, out, |()| provider.diagnostics()),
        3 => reply::<GetTelemetry, _>(payload, out, |()| provider.telemetry()),
        4 => reply::<GetPresence, _>(payload, out, |()| provider.presence()),
        5 => reply::<GetAuthStatus, _>(payload, out, |()| provider.auth_status(controls)),
        6 => reply::<AuthPair, _>(payload, out, |request: PairHostRequest| {
            valid(request.is_valid())?;
            provider.auth_pair(controls, request)
        }),
        7 => reply::<GetAuthChallenge, _>(payload, out, |()| provider.auth_challenge()),
        8 => reply::<AuthVerify, _>(payload, out, |request| provider.auth_verify(controls, request)),
        9 => reply::<AuthRevoke, _>(payload, out, |slot| {
            provider.require_tier1()?;
            provider.auth_revoke(controls, slot)
        }),
        10 => reply::<AuthUnpair, _>(payload, out, |()| provider.auth_unpair(controls)),
        11 => reply::<AuthLock, _>(payload, out, |()| provider.auth_lock()),
        12 => reply::<RotateSerial, _>(payload, out, |()| {
            provider.require_tier1()?;
            provider.rotate_serial(controls)
        }),
        13 => reply::<SubscribeEvents, _>(payload, out, |events: EventMask| {
            if events.contains(EventMask::KEYS) {
                provider.require_tier1()?;
            }
            provider.subscribe(events)
        }),
        14 => reply::<GetAudioStatus, _>(payload, out, |()| provider.audio_status()),
        15 => reply::<GetOutputSettings, _>(payload, out, |()| controls.output()),
        16 => reply::<SetOutputSettings, _>(payload, out, |value| {
            audio(provider)?;
            if controls.output_raises_risk(&value) {
                provider.require_tier1()?;
            }
            controls.set_output(value)
        }),
        17 => reply::<GetDspSettings, _>(payload, out, |()| controls.dsp()),
        18 => reply::<SetDspSettings, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_dsp(value))),
        19 => reply::<GetDacExtras, _>(payload, out, |()| controls.dac_extras()),
        20 => reply::<SetDacExtras, _>(payload, out, |value| {
            audio(provider)?;
            if controls.dac_extras_raises_risk(&value) {
                provider.require_tier1()?;
            }
            let prev = controls.dac_extras();
            controls.set_dac_extras(value)?;
            provider.on_dac_extras_changed(prev, value);
            Ok(())
        }),
        21 => reply::<MeasureImpedance, _>(payload, out, |()| audio(provider).and_then(|()| provider.measure_impedance())),
        22 => reply::<GetAudioMeters, _>(payload, out, |()| provider.audio_meters()),
        23 => reply::<GetAudioSpectrum, _>(payload, out, |()| provider.audio_spectrum()),
        24 => reply::<GetDspExtras, _>(payload, out, |()| controls.dsp_extras()),
        25 => reply::<SetDspExtras, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_dsp_extras(value))),
        26 => reply_key::<(), EqBaseSettings, _>(GetEqBase::RESP_KEY, payload, out, |()| {
            let mut base = controls.eq_base();
            base.profile.bands.retain(|band| band.kind.is_v1());
            base
        }),
        27 => reply_key::<EqBaseSettings, Ack, _>(SetEqBase::RESP_KEY, payload, out, |value| {
            valid(value.is_v1())?;
            audio(provider).and_then(|()| controls.set_eq_base(value))
        }),
        28 => reply::<GetToneEq, _>(payload, out, |()| controls.tone_eq()),
        29 => reply::<SetToneEq, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_tone_eq(value))),
        30 => reply::<PlayTestTone, _>(payload, out, |request: TestToneRequest| {
            audio(provider)?;
            valid(request.is_valid())?;
            provider.play_test_tone(request)
        }),
        31 => reply_key::<u8, _, _>(GetEq::RESP_KEY, payload, out, |slot| match controls.eq(slot) {
            Ok(Some(profile)) if !profile.is_v1() => Err(CaseError::Unsupported),
            other => other,
        }),
        32 => reply_key::<EqSlotUpdate, Ack, _>(SetEq::RESP_KEY, payload, out, |value| {
            valid(value.is_v1())?;
            audio(provider).and_then(|()| controls.set_eq(value))
        }),
        33 => reply::<SelectEq, _>(payload, out, |value| {
            audio(provider)?;
            controls.select_eq(value)?;
            provider.on_eq_selected(value);
            Ok(())
        }),
        34 => reply::<GetMic, _>(payload, out, |()| Ok(controls.mic())),
        35 => reply::<SetMic, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_mic(value))),
        36 => reply_key::<KeymapPage, _, _>(GetKeymap::RESP_KEY, payload, out, |page| {
            controls.keymap(page).map(|mut chunk| {
                for entry in &mut chunk.entries {
                    if !entry.action.is_v1() {
                        entry.action = KeyAction::Disabled;
                    }
                }
                chunk
            })
        }),
        37 => reply_key::<KeymapEntry, Ack, _>(SetKey::RESP_KEY, payload, out, |entry| {
            valid(entry.is_v1())?;
            provider.require_tier1()?;
            controls.set_key(entry)
        }),
        38 => reply::<ClearKeymap, _>(payload, out, |()| {
            provider.require_tier1()?;
            controls.clear_keymap()
        }),
        39 => reply::<GetMacro, _>(payload, out, |slot| controls.macro_slot(slot)),
        40 => reply::<SetMacro, _>(payload, out, |update| {
            provider.require_tier1()?;
            controls.set_macro(update)
        }),
        41 => reply_key::<u8, _, _>(GetCombo::RESP_KEY, payload, out, |slot| match controls.combo_slot(slot) {
            Ok(Some(combo)) if !combo.is_v1() => Err(CaseError::Unsupported),
            other => other,
        }),
        42 => reply_key::<ComboSlotUpdate, Ack, _>(SetCombo::RESP_KEY, payload, out, |update| {
            valid(update.is_v1())?;
            provider.require_tier1()?;
            controls.set_combo(update)
        }),
        43 => reply::<GetKeyConfig, _>(payload, out, |()| controls.key_config()),
        44 => reply::<SetKeyConfig, _>(payload, out, |value| {
            provider.require_tier1()?;
            controls.set_key_config(value)
        }),
        45 => reply::<GetMediaGestures, _>(payload, out, |()| controls.media_gestures()),
        46 => reply::<SetMediaGestures, _>(payload, out, |value| {
            provider.require_tier1()?;
            controls.set_media_gestures(value)
        }),
        47 => reply::<GetKeyboardStatus, _>(payload, out, |()| provider.keyboard_status()),
        48 => reply::<SaveSettings, _>(payload, out, |()| {
            let res = provider.save(controls.settings());
            if res.is_ok() {
                controls.clear_dirty();
            }
            res
        }),
        49 => reply::<ResetSettings, _>(payload, out, |scope| {
            if scope == SettingsScope::Audio {
                audio(provider)?;
                if controls.audio_reset_raises_risk() {
                    provider.require_tier1()?;
                }
            } else {
                provider.require_tier1()?;
            }
            controls.reset(scope)
        }),
        50 => reply::<GetSlots, _>(payload, out, |()| provider.slots()),
        51 => reply::<Reboot, _>(payload, out, |target| {
            provider.require_tier1()?;
            provider.reboot(target)
        }),
        52 => reply::<ConfirmBoot, _>(payload, out, |()| {
            provider.require_tier1()?;
            provider.confirm_boot()
        }),
        53 => reply::<UpdateBegin, _>(payload, out, |manifest| {
            provider.require_tier1()?;
            provider.update_begin(manifest)
        }),
        54 => reply::<UpdateChunk, _>(payload, out, |block| {
            provider.require_tier1()?;
            provider.update_chunk(block)
        }),
        55 => reply::<UpdateFinish, _>(payload, out, |()| {
            provider.require_tier1()?;
            provider.update_finish()
        }),
        56 => reply::<DevUnlock, _>(payload, out, |request: DevUnlockRequest| {
            valid(request.is_valid()).and_then(|()| provider.dev_unlock(request))
        }),
        57 => reply::<DevPeek, _>(payload, out, |request: PeekRequest| {
            valid(request.is_valid()).and_then(|()| provider.dev_peek(request))
        }),
        58 => reply::<DevPoke, _>(payload, out, |request: PokeRequest| {
            valid(request.is_valid()).and_then(|()| provider.dev_poke(request))
        }),
        59 => reply::<DevI2c, _>(payload, out, |request: I2cRequest| {
            valid(request.is_valid()).and_then(|()| provider.dev_i2c(request))
        }),
        60 => reply::<DevUartSend, _>(payload, out, |block| provider.dev_uart(block)),
        61 => reply::<DevFault, _>(payload, out, |kind| provider.dev_fault(kind)),
        62 => reply::<DevFlashTest, _>(payload, out, |()| provider.dev_flash_test()),
        63 => reply::<DevAudio, _>(payload, out, |request: AudioBenchRequest| {
            valid(request.is_valid()).and_then(|()| provider.dev_audio(request))
        }),
        64 => reply::<GetJackSettings, _>(payload, out, |()| controls.jack_settings()),
        65 => reply::<SetJackSettings, _>(payload, out, |value| {
            audio(provider)?;
            if controls.jack_settings_raises_risk(&value) {
                provider.require_tier1()?;
            }
            controls.set_jack_settings(value)
        }),
        66 => reply::<GetJackAutoStatus, _>(payload, out, |()| provider.jack_auto_status(controls)),
        67 => reply::<GetHwVolume, _>(payload, out, |()| controls.hw_volume()),
        68 => reply::<SetHwVolume, _>(payload, out, |value| {
            audio(provider)?;
            if controls.hw_volume_raises_risk(&value) {
                provider.require_tier1()?;
            }
            let prev = controls.hw_volume();
            controls.set_hw_volume(value)?;
            provider.on_hw_volume_changed(prev, value);
            Ok(())
        }),
        69 => reply::<GetSoundEngine, _>(payload, out, |()| controls.sound_engine()),
        70 => reply::<SetSoundEngine, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_sound_engine(value))),
        71 => reply::<GetHoldSettings, _>(payload, out, |()| controls.hold_settings()),
        72 => reply::<SetHoldSettings, _>(payload, out, |value| {
            provider.require_tier1()?;
            controls.set_hold_settings(value)
        }),
        73 => reply::<GetHoldStatus, _>(payload, out, |()| provider.hold_status()),
        74 => reply::<SetHoldMode, _>(payload, out, |mode| {
            provider.require_tier1()?;
            provider.set_hold_mode(mode)
        }),
        75 => reply::<GetEqBaseV2, _>(payload, out, |()| controls.eq_base()),
        76 => reply::<SetEqBaseV2, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_eq_base(value))),
        77 => reply::<GetEqV2, _>(payload, out, |slot| controls.eq(slot)),
        78 => reply::<SetEqV2, _>(payload, out, |value| audio(provider).and_then(|()| controls.set_eq(value))),
        79 => reply::<GetKeymapV2, _>(payload, out, |page| controls.keymap(page)),
        80 => reply::<SetKeyV2, _>(payload, out, |entry| {
            provider.require_tier1()?;
            controls.set_key(entry)
        }),
        81 => reply::<GetComboV2, _>(payload, out, |slot| controls.combo_slot(slot)),
        82 => reply::<SetComboV2, _>(payload, out, |update| {
            provider.require_tier1()?;
            controls.set_combo(update)
        }),
        _ => Err(DispatchError::UnknownKey),
    }
}

#[inline(never)]
pub fn serve_frame<P: Provider>(controls: &mut Controls, provider: &mut P, request: &[u8], out: &mut [u8]) -> Option<usize> {
    let (header, body) = frame::decode(request)?;
    let header_len = frame::header_len(&header.seq_no);
    let (key, used) = match route(controls, provider, &header.key, body, out.get_mut(header_len..)?) {
        Ok(done) => done,
        Err(error) => (ERROR_KEY, postcard::to_slice(&WireError::from(error), out.get_mut(header_len..)?).ok()?.len()),
    };
    frame::write_header(key, header.seq_no, out)?;
    Some(header_len + used)
}
