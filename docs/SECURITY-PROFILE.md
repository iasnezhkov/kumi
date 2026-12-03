<!-- SPDX-FileCopyrightText: 2026 Ilia Snezhkov -->
<!-- SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0 -->

# Open Peripheral Security Profile (OPSP-1)

A practical security profile for open-source and source-available firmware and companion apps running on programmable USB-C and BLE smartphone accessories (keyboard cases, DAC dongles, game controllers) whose silicon lacks hardware Secure Boot or flash read-out protection.

OPSP-1 adapts **NIST SP 800-193** (*Platform Firmware Resiliency*), **ETSI EN 303 645**, and **FIDO2/CTAP2 User Presence + Host Bonding** to resource-constrained consumer peripherals without sacrificing everyday UX.

---

## 1. Threat model & honest hardware boundary

A smartphone keyboard/DAC case is a permanently attached, OS-trusted USB-C HID + Audio peripheral plugged into a device holding email, banking, MFA, passkeys, and encrypted messaging.

- **In scope (defended by OPSP-1):** untrusted Android/desktop apps, malicious browser tabs (WebUSB / WebHID), compromised or foreign USB hosts (charging kiosks, borrowed laptops), tampered OTA mirrors, and accidental/malicious hearing-damage commands.
- **Out of scope on non-Secure-Boot MCUs (must be disclosed honestly):** physical disassembly with direct SPI NOR flash clip/programmer access, or silicon-resident unsigned BootROMs once entered.

---

## 2. Four-Tier Authorization Model (Zero-Friction Daily UX + Host Isolation)

Requiring physical button holds for every routine setting ruins daily usability; leaving all RPCs unauthenticated turns the case into an open keylogger and BadUSB device. OPSP-1 resolves this tension with four tiers:

| Tier | Operations | Authorization rule | Daily UX on owner's phone |
|---|---|---|---|
| **Tier 0 — Benign Read & Audio DSP** | Telemetry, status, RTA/LUFS meters, EQ bands, Tone, Sound Engine DSP (DC Phase, Vinyl, DSEE, `2×`/`4×` oversampling), Crossfeed, Auto-Level, DAC filter, balance, attenuating hardware volume, preset switching | Open over control interface (strictly range-validated) | **0 extra steps** (instant) |
| **Tier 1 — High-Impact Control** | Keymap/macro/combo/media/HOLD mutations, HID Mouse activation, live `KEYS` event stream, raising hearing-safety `volume_limit` / HPLOAD per-tier limits / attenuated hardware volume or enabling 2 Vrms `Line-Out` / `dsd_direct`, toggling `auto_uac_on_jack` / `stay_awake_while_active`, `settings/reset`, `system/reboot` (`Normal`/`OtherSlot`), `system/confirm`, and full OTA (`update/begin`, `update/chunk`, `update/finish`) | **Cryptographically Paired Host** (one-time physical chord registers host Ed25519 pubkey; each USB connect silently verifies a 32-byte random nonce challenge-response under Turbo360 boost, throttled on failure and blocked while audio streams on unpaired sessions) **OR** live physical presence chord for unpaired hosts. Hosts that share a USB session across tabs/clients call `auth/lock` on disconnect to drop RAM auth state without a bus reset. | **0 extra steps** after one-time pairing; unknown apps/PCs/browsers blocked (`PresenceRequired`) |
| **Tier 2 — Trust-Boundary Exit** | Entering unsigned silicon BootROM (`0666:0888`), unpairing all hosts, factory restore | **Fresh Physical Presence Chord only** (`LShift + Backspace` 2 s on raw pre-keymap hardware scan stream; short one-shot window cleared on USB reset/suspend) — never granted by software alone | Rare recovery / factory-restore action only |
| **Tier 3 — Debug / Lab** | Memory peek/poke, raw I2C/UART inject, fault injection, raw bus mirror | **Compiled out / `Unsupported` on release slots**; lab binaries carry `FLAG_LAB` and are unconditionally rejected by release `stage0` | Never exposed to end users |

---

## 3. Mandatory Firmware Invariants (7 Rules)

1. **Cryptographic Boot Verification (`verify_strict`):** Stage0 embeds a non-zero, non-weak Ed25519 verifying key and verifies header + full payload SHA-256 + Ed25519 signature before jumping.
2. **Monotonic Persisted Anti-Rollback (`min_generation`):** `BootState` persists an immutable-increasing `min_generation` high-water mark (preserved across `begin_update` and slot switches). Neither `stage0` nor runtime OTA nor `OtherSlot` reboot may boot or install any image below `min_generation`.
3. **Crash-Only Recovery Escalation (Anti-Brick Boundary):** Clean VBUS power-cycles on a `Confirmed` slot may enter Safe Mode (signed firmware with factory defaults) but must **never** escalate to an unsigned silicon BootROM without an actual recorded crash/watchdog reset. Reaching BootROM after `BOOTROM_AFTER` recorded crashes/watchdog resets is an explicit anti-brick boundary on non-Secure-Boot silicon so a broken firmware/hardware fault never permanently bricks the case.
4. **Verify-Before-Destructive-Write & DoS Throttling:** Do not execute or load disallowed/downgraded payloads into executable RAM (`stage0`), do not leave UAC2 permanently muted after USB reset during an aborted OTA, kick the hardware watchdog during 1-wire slot verification, and enforce dirty-check + streaming-busy guards + cooldown rate limits (`2 s` explicit save, `500 ms` failed `auth/verify` backoff) on NOR flash and Ed25519 paths.
5. **Hardware Safety Clamps & Emergency Passthrough:** Enforce hearing-safety invariants in firmware (refuse 2 Vrms `Line-Out` whenever `volume_limit < 0`; auto-disable `Line-Out` if a volume limit is set). Keep a hardware chord (`LShift + Backspace + Space` 3 s) that bypasses all custom keymaps/macros so users can never be locked out.
6. **Minimal Browser & OS Attack Surface:** Keep WebUSB BOS descriptors opt-in (off in default release builds), never ship unauthenticated debug commands on Vendor HID Usage Pages (`0xFF00–0xFFFF`, reachable via WebHID on desktop and Android 17 / Chrome 158+), and restrict BootROM/stock VID:PIDs in Linux `udev` rules to a dedicated flashing group instead of blanket `uaccess`.
7. **Privacy-Preserving Identifiers:** Derive USB `iSerialNumber` via keyed domain-separated hashing (SipHash-2-4) rather than exposing raw silicon OTP/eFuse identifiers.

---

## 4. Mandatory Companion-App Invariants (5 Rules)

1. **Fail-Closed Update & Bundle Verification:** Reject null/empty signing certificate arrays on APK self-updates, verify Ed25519 signatures over firmware bundles, pin HTTPS hosts, disable automatic redirects, and enforce strict download byte caps.
2. **Integrity-Checked Auxiliary Assets:** Downloaded dictionaries or profiles must validate HTTPS origin, disable redirects, enforce size limits, use overflow-safe (`64-bit`) binary parser bounds, and verify pinned hashes.
3. **Strict Input & Privacy Isolation:** Honor `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING` (incognito) and all password input variations in IME learning and recents; prune unpinned clipboard TTL on read as well as write; exclude sensitive `filesDir`/IME/DataStore paths via `android:dataExtractionRules` and `allowBackup="false"`.
4. **Lockscreen & Password-Field Guards in Accessibility Services:** Check `isKeyguardLocked || isDeviceLocked` before handling key gestures (including media double-taps), check `node.isPassword` alongside editability heuristics, and keep IPC providers signature-protected and default-disabled.
5. **Defensive USB Client Parsing:** Treat attached USB devices matching generic test VID/PIDs as potentially hostile; bound pagination loops with strict monotonic progress checks and hard page/entry caps.

---

## 5. Kumi Compliance Matrix

| Requirement | Status in Kumi |
|---|---|
| Ed25519 `verify_strict` + `FLAG_LAB` release isolation | Implemented & tested |
| Persisted monotonic `min_generation` anti-rollback (survives `OtherSlot` + `begin_update`) | Implemented & tested (`kumi-boot-core`) |
| Crash-only `CrashStreak` (clean VBUS power-cycles stay in Safe Mode, never open BootROM) | Implemented & tested (`stage0`) |
| Fresh physical presence chord (`LShift + Backspace` 2 s) for BootROM + Emergency Passthrough | Implemented & hardware-verified |
| `dev/*` & `EventMask::UART` disabled on release; opt-in WebUSB BOS; SipHash `iSerialNumber` + user-rotatable `serial_salt` | Implemented & verified |
| Hearing-safety `Line-Out` vs `volume_limit` clamp; `bus_reset` clears `ota_silence`; dirty-gated `save` | Implemented & tested |
| Tier-1 Cryptographic Host Pairing (Ed25519 challenge-response for zero-friction phone UX + untrusted-host block) | Implemented & verified (`kumi-fw`, `kumi-client`, `kumi-cli`, `app/`) |
| Companion App hardening (Incognito IME, clipboard read-prune, Accessibility lockscreen/`isPassword`, dict bounds/redirects, `launcherBridgeEnabled=false`, bounded `keymap()`, `dataExtractionRules`) | Implemented in `app/` |
