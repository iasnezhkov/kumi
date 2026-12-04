// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use kumi_bridge::api;
use kumi_bridge::codec::{self, RpcCodec};
use serde_json::json;
use wasm_bindgen::prelude::*;

fn to_json_string(value: serde_json::Value) -> String {
    value.to_string()
}

#[wasm_bindgen]
pub fn bridge_version() -> u32 {
    api::BRIDGE_VERSION
}

#[wasm_bindgen]
pub fn info() -> String {
    to_json_string(api::info())
}

#[wasm_bindgen]
pub fn endpoint_paths() -> String {
    to_json_string(json!(api::endpoint_paths()))
}

#[wasm_bindgen]
pub fn encode_request(path: &str, request_json: &str, seq: u32) -> String {
    match codec::encode_request(path, request_json, seq) {
        Ok(enc) => to_json_string(api::ok(json!({
            "path": enc.path,
            "seq": enc.seq,
            "frame": enc.frame,
        }))),
        Err(err) => to_json_string(err),
    }
}

#[wasm_bindgen]
pub fn decode_frame(raw: &[u8], expected_path: Option<String>, expected_seq: Option<u32>) -> String {
    to_json_string(codec::decode_frame(raw, expected_path.as_deref(), expected_seq))
}

#[wasm_bindgen]
pub fn split_packets(raw: &[u8], max_packet: usize) -> String {
    to_json_string(api::ok(json!(codec::split_packets(raw, max_packet))))
}

#[wasm_bindgen]
pub fn eq_response(profile_json: &str, sample_rate: u32, points: usize, low_hz: f64, high_hz: f64) -> String {
    to_json_string(api::eq_response(profile_json, sample_rate, points, low_hz, high_hz))
}

#[wasm_bindgen]
pub fn eq_auto_preamp(profile_json: &str, sample_rate: u32) -> String {
    to_json_string(api::eq_auto_preamp(profile_json, sample_rate))
}

#[wasm_bindgen]
pub fn autoeq_parse(text: &str, auto_preamp: bool) -> String {
    to_json_string(api::autoeq_parse(text, auto_preamp))
}

#[wasm_bindgen]
pub fn autoeq_export(profile_json: &str) -> String {
    to_json_string(api::autoeq_export(profile_json))
}

#[wasm_bindgen]
pub fn ed25519_public_key(seed: &[u8]) -> String {
    to_json_string(api::ed25519_public_key(seed))
}

#[wasm_bindgen]
pub fn ed25519_sign_challenge(seed: &[u8], nonce: &[u8]) -> String {
    to_json_string(api::ed25519_sign_challenge(seed, nonce))
}

#[wasm_bindgen]
pub fn open_package(data: &[u8], key_hex: &str) -> String {
    to_json_string(api::open_package(data, key_hex))
}

#[wasm_bindgen]
pub struct WasmSession {
    codec: RpcCodec,
}

#[wasm_bindgen]
impl WasmSession {
    #[wasm_bindgen(constructor)]
    pub fn new(max_packet: usize) -> Self {
        Self { codec: RpcCodec::new(max_packet) }
    }

    pub fn next_request(&mut self, path: &str, request_json: &str) -> String {
        match self.codec.next_request(path, request_json) {
            Ok(enc) => to_json_string(api::ok(json!({
                "path": enc.path,
                "seq": enc.seq,
                "frame": enc.frame,
            }))),
            Err(err) => to_json_string(err),
        }
    }

    pub fn push_packet(&mut self, packet: &[u8]) -> String {
        to_json_string(self.codec.push_packet(packet))
    }

    pub fn decode_incoming(&mut self, raw: &[u8]) -> String {
        to_json_string(self.codec.decode_incoming(raw))
    }

    pub fn cancel_pending(&mut self, seq: u32) -> bool {
        self.codec.cancel_pending(seq)
    }

    pub fn reset(&mut self) {
        self.codec.reset();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wasm_api_roundtrips_json_and_autoeq() {
        assert_eq!(bridge_version(), 1);
        let parsed: serde_json::Value = serde_json::from_str(&info()).unwrap();
        assert_eq!(parsed["bridge"], 1);
        let enc: serde_json::Value = serde_json::from_str(&encode_request("postcard-rpc/ping", "7", 1)).unwrap();
        assert_eq!(enc["ok"]["seq"], 1);
        let aq: serde_json::Value =
            serde_json::from_str(&autoeq_parse("Preamp: -3.0 dB\nFilter 1: ON PK Fc 1000 Hz Gain 3.0 dB Q 1.0\n", false))
                .unwrap();
        assert_eq!(aq["ok"]["preamp_centi_db"], -300);
        let exported: serde_json::Value = serde_json::from_str(&autoeq_export(&aq["ok"].to_string())).unwrap();
        assert!(exported["ok"].as_str().unwrap().contains("Preamp: -3.00 dB"));
    }
}
