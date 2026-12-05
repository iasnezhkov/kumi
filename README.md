<!-- SPDX-FileCopyrightText: 2026 Ilia Snezhkov -->
<!-- SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0 -->

<div align="center">

# Kumi

### Independent firmware, open USB control protocol, and companion Android app for the iKKO Snap keyboard &amp; DAC case

**SpaceTouch SPV5048 · Andes D25F RV32IMCF · USB High Speed · CS43198 DAC · Rust `no_std` · Android 15–17**

<br>

<img src="docs/images/kumi-home.png" alt="Kumi 1.3.0 companion app on iKKO MindOne showing monochrome AMOLED theme, 192 kHz 32-bit PCM, live post-DSP spectrum, LUFS and True-Peak loudness meter, stereo VU bars, and physical keyboard shortcuts" width="380">

<sub><em>Kumi 1.3.0 on iKKO MindOne: monochrome AMOLED UI, 192 kHz / 32-bit PCM, live post-DSP RTA, LUFS / True-Peak meter, stereo VU, and physical keyboard shortcuts.</em></sub>

</div>

---

> Source-available firmware and Android app for the iKKO Snap case of the iKKO MindOne.
> Read [Status](#status-130) and [Flashing](docs/FLASHING.md) before touching hardware.
> Host emulation and real-hardware acceptance are tracked separately.

Kumi replaces the stock firmware of the iKKO Snap case with an independent Rust `no_std` firmware,
a verified A/B bootloader (`stage0`), an open USB control protocol (`postcard-rpc`), a desktop/ADB
CLI (`kumi`), and a companion Android app (`Kumi`) with a physical-keyboard autocomplete bar
(`Kumi Strip`).

Chip support, board support, hardware-independent Rust crates, and the product layer stay separate
so core logic can be tested on the host and reused on other SpaceTouch SPV5048 hardware.

## Install prebuilt releases (`1.3.1`)

Signed firmware bundles (`kumi-<ver>.kumi`), signed Android APKs (`kumi-app-<ver>.apk`), desktop CLI
archives, and `SHA256SUMS.txt` are published on [GitHub Releases](https://github.com/iasnezhkov/kumi/releases)
(see [CHANGELOG.md](CHANGELOG.md) for release notes).

1. Install `kumi-app-1.3.1.apk` on MindOne (stock Android 15 or LineageOS 23/24, no root needed).
2. Connect the Snap case and follow the guided installer in the **Case** tab. The app backs up the
   full 4 MiB stock flash with double-read verification before writing, and can restore stock
   firmware bit for bit at any time through the immutable boot ROM (`0666:0888`).
3. Pair the phone once via `LShift + Backspace` (2 s) when prompted so privileged controls and future
   A/B firmware updates authenticate silently over USB.

## What Kumi provides

- **Audio &amp; DSP (`CS43198` + RV32F):** UAC2 asynchronous playback (44.1–384 kHz PCM, DoP64/128,
  Native DSD64/128/256), 120-step CS43198 hardware volume (`-60..0 dB`, `0.5 dB` steps, per-tier
  memory), HPLOAD auto-impedance measurement with auto-gain (`LowPowerLv` 1 Vrms / `AdaptiveHv` /
  `FixedHv` 2 Vrms), monotonic hearing-safety caps, and auto-EQ slot switching. Sound Engine DSP adds
  DC Phase Linearizer (6 Class A/B phase profiles), Vinyl Processor (2nd-harmonic warmth + optional
  12 Hz Arm Resonance), Classic DSEE upper-treble harmonic exciter, and linear-phase `2×`/`4×` PCM
  oversampling paired with CS43198 NOS. Also includes 24-band post-DSP RTA spectrum, EBU R128 LUFS /
  True-Peak metering with optional Auto-Level AGC, two-layer 10-band parametric EQ (Headphone Base /
  AutoEQ + 4 flash slots + 5-band Tone + Subsonic high-pass + Mono-Bass crossover), ISO 226 dynamic
  loudness, crossfeed, soft peak limiter, fixed 2 Vrms Line-Out mode, pre-stop soft-ramp mute, and
  L/R/Phase test tones.
- **Keyboard, HOLD &amp; HID:** Standard USB HID keyboard and consumer control (plus optional HID mouse
  keys via CLI/protocol), working without any companion app on Android, macOS, Windows, Linux, and
  iOS. Includes 4-layer QMK keymaps with tap-hold, one-shot modifiers, Caps Word, 8 combos, 8 macros,
  hardware HOLD / Pocket Lock (`Shift + Enter`, `TransportOnly` or `FullLock` without waking the
  screen), instant hardware jack-unplug auto-pause (24 ms HID Pause), stay-awake toggle, and
  in-firmware double-tap media gestures (`2x Shift` / `2x Backspace` / `2x Space` with configurable
  `180 / 240 / 320 ms` tap window).
- **Bootloader &amp; recovery (`stage0`):** 360 MHz DC-DC and 90 MHz Quad-SPI XIP flash read with
  unrolled 4-word copy and `BootState` handoff, Ed25519-verified A/B slots, persisted monotonic
  `min_generation` anti-rollback, `FLAG_LAB` release isolation, crash-only recovery escalation,
  automatic rollback (preserving pre-upgrade settings across unconfirmed trials), and crash records.
- **Security ([OPSP-1](docs/SECURITY-PROFILE.md)):** Four-tier authorization model with Ed25519
  host pairing (up to 4 paired hosts), `auth/lock` session clearing, physical `LShift + Backspace`
  (2 s) presence gate for BootROM entry and unpairing, rotatable SipHash-2-4 USB `iSerialNumber`,
  release-slot lockdown (`dev/*` disabled), and settings v9 with CRC over the format byte. The
  SPV5048 boot ROM itself has no hardware Secure Boot; [SECURITY-PROFILE.md](docs/SECURITY-PROFILE.md)
  documents that hardware boundary explicitly.
- **Companion app (`app/`) &amp; Kumi Strip IME:** Pure monochrome AMOLED + warm gold Material 3 UI in
  13 languages, Sony-style global sound mode presets (`Direct` with one-tap previous-state restore,
  `Hi-Fi NOS`, `Walkman`, `Commute`, plus 3 user snapshots), guided Stock to Kumi installer with
  per-case stock backups (up to 8 cases), Stable / Developer (RC) update channels with fail-closed
  APK verification, live RTA / LUFS / stereo VU meters, 16 built-in EQ presets + AutoEQ bases, 5
  hardware 36-key presets, automatic **Kumi Strip** keyboard switching on case attach/detach (20
  typing languages, offline and pinned downloadable dictionaries, typing haptics, RAM-only clipboard
  with 1 h TTL), opt-in charger-plug playback resume, **System Shortcuts** (Home screen type-to-search
  overlay, optional Backspace-as-Back with 4-layer text-field guards, Speed Keys), and an in-process
  simulated demo case.

## Design principles

1. **Keep recovery available.** Development runs from RAM through the immutable boot ROM service
   mode (`0666:0888`). Flash writes follow power-fail-resumable plans gated by hardware checks
   ([Flashing](docs/FLASHING.md)) and always preserve a verified stock backup.
2. **One protocol definition.** Types, 74 endpoints (+ ping), and 4 topics live once in `kumi-icd`.
   Firmware, CLI, Android JNI bridge, and WebUSB clients share that schema and check compatibility
   by endpoint key.
3. **Standard USB classes first.** Keyboard, media keys, and audio use standard HID and UAC2.
   Only configuration uses a vendor bulk interface (`FF/4B/01`) with MS OS 2.0 (WinUSB
   `DeviceInterfaceGUIDs`) descriptors and opt-in WebUSB BOS (`--features webusb`).
4. **Measured, not assumed.** Hardware notes carry evidence and confidence labels. Logic has host
   and Unicorn emulator test suites; hardware acceptance is tracked separately.
5. **No vendor binaries or keys.** This repository holds our own source code, hardware notes, and
   checksums. It never includes vendor firmware images, flash dumps, or signing keys.

## Status (`1.3.1`)

| Component | Scope | State |
|---|---|---|
| Protocol (`kumi-icd`) | Version 1 wire schema, 74 endpoints + ping, 4 topics | Host- and emulator-tested |
| Bootloader (`firmware/stage0`) | Ed25519 A/B slots, monotonic anti-rollback, crash-only escalation, fast XIP load, rollback | Hardware- and emulator-verified |
| Runtime (`firmware/runtime`) | Embassy USB HS, UAC2/DSD + Sound Engine DSP/RTA/LUFS, CS43198 120-step vol &amp; HPLOAD auto-gain, HID/QMK/HOLD, OPSP-1 pairing, DVFS + WFI, settings v9 (`54 KiB` stack HWM / `80 KiB` free in RPC/HID emulator vector pass) | Hardware- and emulator-verified |
| Core crates (`crates/`) | 19 Rust crates (`kumi-dsp`, `kumi-keymap`, `kumi-audio`, `kumi-control`, `kumi-install`, `kumi-flasher`, `kumi-jni`, etc.) | Host-tested (`no_std` where applicable) |
| SDK &amp; CLI (`kumi-client`, `kumi-cli`) | Direct `libusb`, Android `adb` bridge, AutoEQ import/export, `doctor`, shell completions, emulator server, virtual case ([SDK](docs/SDK.md)) | Host- and hardware-verified |
| Bundle tooling (`kumi-pack`) | Signed `.kumi` bundle packing, inspection, strict Ed25519 verification | Host-tested |
| Android app (`app/`) | Kumi companion app, Sound Presets, Kumi Strip IME (20 typing / 13 UI languages, auto-switch), System Shortcuts | Unit-, lint-, and emulator-verified on Android 15–17 |

When loaded into RAM from the boot ROM without `stage0`, flash-backed features (persistent settings,
boot confirmation, A/B updates) report unavailable via `device/info` capabilities.

## Repository layout

| Path | Contents |
|---|---|
| `crates/` | 19 host-testable Rust crates (most `no_std`), shared by firmware, CLI, and Android JNI |
| `firmware/` | RV32 target binaries (`kumi-stage0`, `kumi-fw`, `kumi-probe`) in a separate Cargo workspace |
| `app/` | Companion Android app (**Kumi** &amp; **Kumi Strip** IME, Kotlin + Jetpack Compose + Material 3); see [app/README.md](app/README.md) |
| `tools/` | Unicorn host emulator (`brom_emu.py`), test runner, tree linter (`tree-lint.py`), Android USB helper (`tools/android/spv40-usb.c`) |
| `docs/` | Architecture, hardware, audio, flashing, diagnostics, protocol, security profile, SDK, and roadmap |
| `check.sh` | Single entry point for `fast`, `full`, and `app` checks |

## Build and test

### Firmware and Rust crates

```sh
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo target-build
(cd firmware && cargo build --release)
python3 tools/tree-lint.py
```

Set `KUMI_STOCK_DUMP=<path to a 4 MiB flash dump>` to enable tests that install Kumi over a real
stock image and restore it bit for bit. Keep flash dumps outside the repository.

### Companion Android app

```sh
cd app
./gradlew testDebugUnitTest assembleDebug lint
```

`libkumi_jni.so` (`arm64-v8a`) builds automatically from `crates/kumi-jni` using `rustup`
(`aarch64-linux-android`) and Android NDK `28.2.13676358`. Pass `-Pkumi.skipNative=true` to run JVM
unit tests and lint without the NDK. See [app/README.md](app/README.md) for all Gradle properties
(`kumi.releaseKey`, `kumi.packagesDir`, `kumi.releasesRepo`).

## Host emulation

The Unicorn-based emulator executes your own 64 KiB boot ROM and 4 MiB stock flash dumps, or a
rebuilt RV32 ELF, modeling SPI NOR, MUSB device + host, PLIC, UART, and selected SoC registers. Keep
dumps and generated files outside the source tree.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r tools/requirements-emu.txt
(cd firmware && cargo build --release -p kumi-fw)
cargo run --release -p kumi-client --example emulator-vectors > /tmp/kumi-rpc.json
.venv/bin/python tools/brom_emu.py --mode stock --brom "$BROM" --flash "$STOCK" --output /tmp/stock-report.json
.venv/bin/python tools/brom_emu.py --mode runtime --brom "$BROM" --flash "$STOCK" \
  --elf firmware/target/riscv32imc-unknown-none-elf/release/kumi-fw \
  --rpc-vectors /tmp/kumi-rpc.json --output /tmp/runtime-report.json
KUMI_RUNTIME_ELF=firmware/target/riscv32imc-unknown-none-elf/release/kumi-fw \
  KUMI_RPC_VECTORS=/tmp/kumi-rpc.json .venv/bin/python tools/run_tests.py tools
```

`kumi` also runs full update and recovery exercises against `tools/emulator_server.py`:

```sh
cargo build --release -p kumi-cli
target/release/kumi --emulator emulator.json exercise update.bin
target/release/kumi --emulator emulator.json exercise-recovery
```

Without private dumps, runtime tests run against a synthetic ROM ABI fixture
(`FixtureRomRuntimeTests`). Set `KUMI_BROM_DUMP`, `KUMI_STOCK_DUMP`, `KUMI_STAGE0_BIN`,
`KUMI_G2_REPORT`, `KUMI_RUNTIME_IMAGE`, and `KUMI_NATIVE_RPC_VECTORS` for the full real-ROM suite
(`KUMI_REQUIRE_EMULATOR=1` turns skips into failures). Snapshots cache under `KUMI_EMULATOR_CACHE`,
keyed by every emulator input and source file listed in `CODE_FILES` in `tools/brom_emu.py`.

## Building installable images

Signing keys never enter the repository. Generate a development keypair (prints the hex public key):

```sh
cargo run --release -p kumi-install --bin kumi-pack -- keygen ~/kumi-dev.key
```

`stage0` embeds the Ed25519 public key at build time; built without one, it accepts no runtime image
and stays in the boot ROM. `kumi-pack` packs `stage0`, signs images (pass `--lab` for lab/dev builds),
and builds `.kumi` bundles:

```sh
(cd firmware && KUMI_PUBLIC_KEY_HEX=<public key> cargo build --release)
cargo run --release -p kumi-install --bin kumi-pack -- stage0 \
  firmware/target/riscv32imc-unknown-none-elf/release/kumi-stage0 stage0.bin <public key>
cargo run --release -p kumi-install --bin kumi-pack -- image \
  firmware/target/riscv32imc-unknown-none-elf/release/kumi-fw image.bin ~/kumi-dev.key 1.3.1 100300199
cargo run --release -p kumi-install --bin kumi-pack -- bundle \
  stage0.bin image.bin ~/kumi-dev.key 1.3.1 kumi-1.3.1.kumi
cargo run --release -p kumi-install --bin kumi-pack -- inspect image.bin <public key>
```

## Documentation

| Document | Contents |
|---|---|
| [Architecture](docs/ARCHITECTURE.md) | Layers, crates, USB interfaces, runtime model, flash map |
| [Hardware](docs/HARDWARE.md) | SPV5048, CS43198, keyboard MCU, evidence and confidence labels |
| [Audio](docs/AUDIO.md) | UAC2, I2S/DMA, CS43198 sequences, RV32F EQ/DSP, DoP and Native DSD |
| [Flashing](docs/FLASHING.md) | Boot ROM rules, hardware gates, install, A/B update, rollback, return to stock |
| [Diagnostics](docs/DIAGNOSTICS.md) | Crash records, safe mode, stage0 reports, M1 probe |
| [Protocol](docs/PROTOCOL.md) | Open `postcard-rpc` control interface for apps, CLI, and WebUSB |
| [Security Profile (OPSP-1)](docs/SECURITY-PROFILE.md) | Four-tier authorization model, hardware boundary, firmware and app invariants |
| [SDK](docs/SDK.md) | Rust client and flasher crates, transports, errors, events, examples |
| [Roadmap](docs/ROADMAP.md) | Milestones, hardware feature status, comparison with stock firmware |
| [Android app](app/README.md) | Companion app architecture, Kumi Strip IME, dictionaries, Gradle build |
| [Changelog](CHANGELOG.md) | Release history from `1.0.0` to `1.3.1` |
| [Contributing](CONTRIBUTING.md) | Issue reports, patch rules, pre-submit checks |

## Companion repositories

- **Kernel (Linux 6.18 GKI / MT6789):** [iasnezhkov/android_kernel_ikko_mindone](https://github.com/iasnezhkov/android_kernel_ikko_mindone)
- **Device tree (LineageOS 24):** [iasnezhkov/android_device_ikko_mindone](https://github.com/iasnezhkov/android_device_ikko_mindone)
- **WebUSB configurator:** <https://nonbiri.dev/mindone/case>

## License

Licensed under the **PolyForm Noncommercial License 1.0.0** (`PolyForm-Noncommercial-1.0.0`); see
[LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Personal, hobbyist, educational, and non-commercial research use is permitted. Use in commercial
products or commercial offerings is not permitted under this license.

For commercial licensing, OEM integration, or collaboration, contact Ilia Snezhkov at
`iasnezhkov@nonbiri.dev` or [nonbiri.dev/about](https://nonbiri.dev/about).
