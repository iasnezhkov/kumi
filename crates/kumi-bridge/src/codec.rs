// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use std::collections::HashMap;

use kumi_client::events::Event;
use kumi_icd::frame;
use kumi_icd::*;
use postcard_rpc::header::{VarHeader, VarKey, VarSeq};
use postcard_rpc::standard_icd::{ERROR_KEY, WireError};
use postcard_rpc::{Endpoint, Key};
use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::{Value, json};

use crate::api::{fail, fail_with, ok};

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct EncodedRequest {
    pub path: &'static str,
    pub seq: u32,
    pub resp_key: Key,
    pub frame: Vec<u8>,
}

fn encode_one<E>(request_json: &str, seq: u32) -> Result<EncodedRequest, Value>
where
    E: Endpoint,
    E::Request: DeserializeOwned + Serialize,
{
    let req: E::Request =
        serde_json::from_str(request_json).map_err(|e| fail_with("Request", json!({ "detail": e.to_string() })))?;
    let mut buf = [0u8; frame::MAX_FRAME];
    let total = frame::encode(E::REQ_KEY, VarSeq::Seq4(seq), &req, &mut buf).ok_or_else(|| fail("Encode"))?;
    Ok(EncodedRequest { path: E::PATH, seq, resp_key: E::RESP_KEY, frame: buf[..total].to_vec() })
}

fn decode_one<E>(body: &[u8]) -> Result<Value, Value>
where
    E: Endpoint,
    E::Response: DeserializeOwned + Serialize,
{
    let resp: E::Response = postcard::from_bytes(body).map_err(|_| fail("Decode"))?;
    serde_json::to_value(resp).map_err(|_| fail("Encode"))
}

fn encode_keyed<Req>(
    path: &'static str,
    req_key: Key,
    resp_key: Key,
    request_json: &str,
    seq: u32,
) -> Result<EncodedRequest, Value>
where
    Req: DeserializeOwned + Serialize,
{
    let req: Req = serde_json::from_str(request_json).map_err(|_| fail("Request"))?;
    let mut buf = [0u8; frame::MAX_FRAME];
    let len = frame::encode(req_key, VarSeq::Seq4(seq), &req, &mut buf).ok_or_else(|| fail("Encode"))?;
    Ok(EncodedRequest { path, seq, resp_key, frame: buf[..len].to_vec() })
}

fn decode_keyed<Resp>(path: &str, expected_key: Key, key: Key, body: &[u8]) -> Result<Value, Value>
where
    Resp: DeserializeOwned + Serialize,
{
    if key != expected_key {
        return Err(fail_with("KeyMismatch", json!({ "path": path })));
    }
    let resp: Resp = postcard::from_bytes(body).map_err(|_| fail("Decode"))?;
    serde_json::to_value(resp).map_err(|_| fail("Encode"))
}

macro_rules! codec_routes {
    (
        direct: [$($endpoint:ty),* $(,)?],
        compat: [$($v1:ty => $v2:ty),* $(,)?],
    ) => {
        pub fn encode_request(path: &str, request_json: &str, seq: u32) -> Result<EncodedRequest, Value> {
            match path {
                $(p if p == <$endpoint as Endpoint>::PATH => encode_one::<$endpoint>(request_json, seq),)*
                $(p if p == <$v1 as Endpoint>::PATH => encode_keyed::<<$v2 as Endpoint>::Request>(<$v1 as Endpoint>::PATH, <$v1 as Endpoint>::REQ_KEY, <$v1 as Endpoint>::RESP_KEY, request_json, seq),)*
                _ => Err(fail("UnknownPath")),
            }
        }

        fn decode_response_for_path(path: &str, key: Key, body: &[u8]) -> Result<Value, Value> {
            match path {
                $(
                    p if p == <$endpoint as Endpoint>::PATH => {
                        if key != <$endpoint as Endpoint>::RESP_KEY {
                            return Err(fail_with("KeyMismatch", json!({ "path": path })));
                        }
                        decode_one::<$endpoint>(body)
                    }
                )*
                $(
                    p if p == <$v1 as Endpoint>::PATH => {
                        decode_keyed::<<$v2 as Endpoint>::Response>(path, <$v1 as Endpoint>::RESP_KEY, key, body)
                    }
                )*
                _ => Err(fail("UnknownPath")),
            }
        }
    };
}

codec_routes!(
    direct: [
        PingEndpoint,
        GetDeviceInfo,
        GetDiagnostics,
        GetTelemetry,
        GetPresence,
        GetAuthStatus,
        AuthPair,
        GetAuthChallenge,
        AuthVerify,
        AuthRevoke,
        AuthUnpair,
        AuthLock,
        RotateSerial,
        SubscribeEvents,
        GetAudioStatus,
        GetOutputSettings,
        SetOutputSettings,
        GetDspSettings,
        SetDspSettings,
        GetDacExtras,
        SetDacExtras,
        MeasureImpedance,
        GetAudioMeters,
        GetAudioSpectrum,
        GetDspExtras,
        SetDspExtras,
        GetEqBaseV2,
        SetEqBaseV2,
        GetToneEq,
        SetToneEq,
        PlayTestTone,
        GetEqV2,
        SetEqV2,
        SelectEq,
        GetMic,
        SetMic,
        GetJackSettings,
        SetJackSettings,
        GetJackAutoStatus,
        GetHwVolume,
        SetHwVolume,
        GetSoundEngine,
        SetSoundEngine,
        GetKeymapV2,
        SetKeyV2,
        ClearKeymap,
        GetMacro,
        SetMacro,
        GetComboV2,
        SetComboV2,
        GetKeyConfig,
        SetKeyConfig,
        GetMediaGestures,
        SetMediaGestures,
        GetHoldSettings,
        SetHoldSettings,
        GetHoldStatus,
        SetHoldMode,
        GetKeyboardStatus,
        SaveSettings,
        ResetSettings,
        GetSlots,
        Reboot,
        ConfirmBoot,
        DevUnlock,
        DevPeek,
        DevPoke,
        DevI2c,
        DevUartSend,
        DevFault,
        DevFlashTest,
        DevAudio,
    ],
    compat: [
        GetEqBase => GetEqBaseV2,
        SetEqBase => SetEqBaseV2,
        GetEq => GetEqV2,
        SetEq => SetEqV2,
        GetKeymap => GetKeymapV2,
        SetKey => SetKeyV2,
        GetCombo => GetComboV2,
        SetCombo => SetComboV2,
    ],
);

pub fn decode_frame(raw: &[u8], expected_path: Option<&str>, expected_seq: Option<u32>) -> Value {
    let Some((header, body)) = VarHeader::take_from_slice(raw) else {
        return fail("Decode");
    };
    let key = match header.key {
        VarKey::Key8(k) => k,
        _ => return fail("Decode"),
    };
    let seq = match header.seq_no {
        VarSeq::Seq1(s) => u32::from(s),
        VarSeq::Seq2(s) => u32::from(s),
        VarSeq::Seq4(s) => s,
    };
    if seq == 0 {
        return match Event::decode(&header.key, body) {
            Some(ev) => match serde_json::to_value(ev) {
                Ok(val) => json!({ "topic": val }),
                Err(_) => fail("Encode"),
            },
            None => fail("Decode"),
        };
    }
    if let Some(want_seq) = expected_seq
        && seq != want_seq
    {
        return fail_with("SequenceMismatch", json!({ "expected": want_seq, "got": seq }));
    }
    if key == ERROR_KEY {
        return match postcard::from_bytes::<WireError>(body) {
            Ok(w) => fail_with("Wire", json!({ "detail": format!("{w:?}"), "seq": seq })),
            Err(_) => fail("Decode"),
        };
    }
    let Some(path) = expected_path else {
        return fail_with("UnexpectedReply", json!({ "seq": seq }));
    };
    match decode_response_for_path(path, key, body) {
        Ok(response) => json!({ "ok": response, "seq": seq, "path": path }),
        Err(err) => err,
    }
}

pub fn split_packets(raw: &[u8], max_packet: usize) -> Vec<Vec<u8>> {
    if max_packet == 0 {
        return Vec::new();
    }
    frame::packets(raw, max_packet).map(|p| p.to_vec()).collect()
}

pub struct FrameReassembler {
    max_packet: usize,
    inner: frame::Reassembler<{ frame::MAX_FRAME }>,
}

impl FrameReassembler {
    pub fn new(max_packet: usize) -> Self {
        let mp = if max_packet == 0 { frame::FULL_SPEED_PACKET } else { max_packet };
        Self { max_packet: mp, inner: frame::Reassembler::new(mp) }
    }

    pub fn push(&mut self, packet: &[u8]) -> Option<Vec<u8>> {
        if packet.len() <= self.max_packet {
            return self.inner.push(packet).map(|slice| slice.to_vec());
        }
        let mut out = None;
        for chunk in packet.chunks(self.max_packet) {
            if let Some(done) = self.inner.push(chunk) {
                out = Some(done.to_vec());
            }
        }
        if out.is_none() && packet.len().is_multiple_of(self.max_packet) {
            out = self.inner.push(&[]).map(|slice| slice.to_vec());
        }
        out
    }

    pub fn clear(&mut self) {
        self.inner.reset();
    }
}

pub struct RpcCodec {
    next_seq: u32,
    pending: HashMap<u32, &'static str>,
    reassembler: FrameReassembler,
}

impl RpcCodec {
    pub fn new(max_packet: usize) -> Self {
        Self { next_seq: 1, pending: HashMap::new(), reassembler: FrameReassembler::new(max_packet) }
    }

    pub fn next_request(&mut self, path: &str, request_json: &str) -> Result<EncodedRequest, Value> {
        let seq = self.next_seq;
        self.next_seq = self.next_seq.wrapping_add(1).max(1);
        let encoded = encode_request(path, request_json, seq)?;
        self.pending.insert(seq, encoded.path);
        Ok(encoded)
    }

    pub fn push_packet(&mut self, packet: &[u8]) -> Value {
        match self.reassembler.push(packet) {
            Some(raw) => self.decode_incoming(&raw),
            None => ok(Value::Null),
        }
    }

    pub fn decode_incoming(&mut self, raw: &[u8]) -> Value {
        let Some((header, _)) = VarHeader::take_from_slice(raw) else {
            return fail("Decode");
        };
        let seq = match header.seq_no {
            VarSeq::Seq1(s) => u32::from(s),
            VarSeq::Seq2(s) => u32::from(s),
            VarSeq::Seq4(s) => s,
        };
        if seq == 0 {
            return decode_frame(raw, None, None);
        }
        let path = self.pending.remove(&seq);
        decode_frame(raw, path, Some(seq))
    }

    pub fn cancel_pending(&mut self, seq: u32) -> bool {
        self.pending.remove(&seq).is_some()
    }

    pub fn pending_len(&self) -> usize {
        self.pending.len()
    }

    pub fn reset(&mut self) {
        self.pending.clear();
        self.reassembler.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::api::endpoint_paths;

    #[test]
    fn codec_covers_all_bridge_endpoints() {
        for path in endpoint_paths() {
            let err = encode_request(path, "invalid-json", 1).unwrap_err();
            assert_eq!(err["err"]["kind"], "Request", "missing codec route for {path}");
        }
    }

    #[test]
    fn ping_roundtrip_and_zlp_packet_split() {
        let mut codec = RpcCodec::new(64);
        let enc = codec.next_request(PingEndpoint::PATH, "42").unwrap();
        assert_eq!(enc.seq, 1);
        let pkts = split_packets(&[0xAAu8; 64], 64);
        assert_eq!(pkts.len(), 2);
        assert_eq!(pkts[0].len(), 64);
        assert!(pkts[1].is_empty());

        let mut buf = [0u8; 64];
        let total = frame::encode(PingEndpoint::RESP_KEY, VarSeq::Seq4(enc.seq), &42u32, &mut buf).unwrap();
        let decoded = codec.push_packet(&buf[..total]);
        assert_eq!(decoded["ok"], 42);
        assert_eq!(decoded["seq"], 1);
        assert_eq!(decoded["path"], PingEndpoint::PATH);
    }

    #[test]
    fn wire_error_and_malformed_frames_decode_cleanly() {
        let mut buf = [0u8; 64];
        let total = frame::encode(ERROR_KEY, VarSeq::Seq4(7), &WireError::UnknownKey, &mut buf).unwrap();
        let out = decode_frame(&buf[..total], Some(PingEndpoint::PATH), Some(7));
        assert_eq!(out["err"]["kind"], "Wire");
        assert_eq!(decode_frame(&[], None, None)["err"]["kind"], "Decode");
    }

    #[test]
    fn multi_packet_transfer_v1_path_and_monotonic_reset() {
        let mut codec = RpcCodec::new(64);
        let v1 = codec.next_request(GetEqBase::PATH, "null").unwrap();
        assert_eq!(v1.path, GetEqBase::PATH);
        let (hdr, _) = VarHeader::take_from_slice(&v1.frame).unwrap();
        assert_eq!(hdr.key, VarKey::Key8(GetEqBase::REQ_KEY));
        assert_eq!(codec.pending_len(), 1);
        assert!(codec.cancel_pending(v1.seq));
        assert_eq!(codec.pending_len(), 0);

        let req2 = codec.next_request(GetDiagnostics::PATH, "null").unwrap();
        assert_eq!(req2.seq, 2);
        codec.reset();
        let req3 = codec.next_request(PingEndpoint::PATH, "9").unwrap();
        assert_eq!(req3.seq, 3);

        let mut reasm = FrameReassembler::new(64);
        let big: Vec<u8> = (0u8..100).collect();
        assert_eq!(reasm.push(&big), Some(big));
        let exact: Vec<u8> = (0u8..128).collect();
        assert_eq!(reasm.push(&exact), Some(exact));
    }
}
