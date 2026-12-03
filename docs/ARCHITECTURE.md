<!-- SPDX-FileCopyrightText: 2026 Ilia Snezhkov -->
<!-- SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0 -->

# Architecture

## Layers

```
 community apps ─┐   Kumi app (Android) ─┐   kumi CLI ─┐   web configurator (WebUSB) ─┐
                 └─────────────── kumi-client (Rust; JNI/Kotlin & WebUSB clients) ────┘
                                        │ USB vendor bulk interface, postcard-rpc
 ┌───────────────────────────── kumi-fw firmware (Embassy) ─────────────────────────────┐
 │ usb: UAC2 + HID + vendor │ audio: DMA/I2S, EQ, DAC │ keys: layers, remap │ rpc, log    │
 │ storage: settings (KV)   │ power                   │ kbd-link: UART to the keyboard MCU │
 ├────────── kumi-dsp, kumi-keymap, kumi-kbdlink, usb-uac2, kumi-storage (chip-independent) ┤
 ├────────── snap-board (what is wired to what on this board) ───────────────────────────┤
 ├────────── spv5048-hal + spv5048-pac (clocks, interrupts, UART, I2C, SPI flash, I2S/DMA, │
 │           a MUSB driver for embassy-usb)                                               │
 └────────── kumi-boot (stage0 in SPV@ format, A/B slots, ed25519, rollback) ─────────────┘
```

Each layer is usable alone: the chip layer serves any device built on the SPV5048, the
chip-independent crates serve any firmware, and the product layer is a complete reference.

## Crates

| Crate | Purpose | State |
|---|---|---|
| `kumi-icd` | protocol: endpoints, topics, types, validation | done |
| `kumi-dsp` | parametric EQ (peak, shelves, low/high pass), auto preamp, saturation | done |
| `kumi-keymap` | layers and remapping at HID report level, consumer keys | done |
| `kumi-hid` | HID report descriptor and the boot/report-mode wire encoding of the keyboard and consumer reports | done |
| `kumi-kbdlink` | UART protocol of the keyboard MCU, stock-identical replies | done |
| `kumi-layout` | flash and RAM maps, the single flash write policy (`region_for_write`) including the scratch window, Kumi image header, CRC32 | done |
| `kumi-chip` | boot ROM flash routines behind one adapter (sessions, page splitting, read-back, sector and 64 KiB block erase, write policy), the flash identity check, the scratch-window flash test and its no-op patterns, the reset sequence, chip registers; used by stage0 and the runtime | done |
| `kumi-boot-core` | boot journal, slot policy, SHA-256 and ed25519 verification, the whole stage0 decision, the boot ROM loop breaker and the hashed load | done |
| `kumi-diag` | boot breadcrumbs and crash records in RAM, the crash log in flash | done |
| `kumi-runtime-core` | the runtime's storage: journal updates, health point, settings, crash log, updates of the inactive slot | done |
| `kumi-settings` | power-cut-safe A/B settings store over the settings region, reusing the protocol types | done |
| `kumi-control` | the validated control model behind the settings endpoints (output, EQ slots, mic, keymap, reset); live apply with no commit step and an `AutoSave` throttle that persists on its own | done |
| `kumi-service` | request dispatcher: routes a decoded endpoint key to `kumi-control` or a firmware `Provider`, with postcard | done |
| `kumi-install` | boot ROM model, ELF reader, stage0 and image packer with signing (`kumi-pack`), install plans from the live head that require gate evidence, restore plans, executor | done |
| `kumi-buxx` | boot ROM service protocol with guarded flash writes, boot ROM model | done |
| `kumi-audio` | UAC2/CS43198 audio: PLL calibration, PCM/DoP/Native-DSD profiles, CS43198 programs (400 kHz Soft-Ramp, Class-H, HPLOAD), I2C0, I2S/DMA, flow/feedback, UAC2 descriptors and class requests over `Registers` and `I2cBus` traits ([Audio](AUDIO.md)) | hardware- and host-tested (v1.3.0 HPLOAD/Sound Engine emulator-verified, live pass pending) |
| `kumi-stage0` (`firmware/stage0`) | stage0 binary: 360 MHz DC-DC + 90 MHz Quad-SPI XIP load, Ed25519 A/B slots, `min_generation` anti-rollback, crash-only recovery escalation, `BootState` handoff | hardware- and emulator-verified |
| `kumi-fw` (`firmware/runtime`) | main firmware: Embassy MUSB High Speed, HID + QMK + HOLD, vendor `postcard-rpc` (OPSP-1), UAC2 + Sound Engine DSP, UART relay, DVFS + WFI, double-buffered settings v9 | hardware- and emulator-verified (v1.3.0 features awaiting live hardware pass) |
| `kumi-client` | the SDK ([SDK](SDK.md)): typed calls and errors over a frame transport, direct `libusb`, adb bridge, events, A/B update upload, in-process virtual case | done |
| `kumi-jni` | the Android app's bridge: boot ROM install, backup and restore plans (typed in `installer`, JSON in `api`), client calls, EQ response and auto preamp from `kumi-dsp`, simulated case | done |
| `kumi-cli` (`kumi`) | command line client for direct desktop USB (`--usb`), Android `adb`, and the host emulator (`tools/emulator_server.py`), plus AutoEQ, `doctor`, and shell completions | done |

## Settings

Changes take effect the moment they arrive. A control endpoint updates the one in-RAM copy of the
settings that the audio engine and keyboard read live, so a new EQ, volume or key is heard or typed
at once; there is no commit step and nothing for a client to show as a save button. The stock
firmware keeps settings in RAM too, but loses them when the case sleeps.

Persistence is separate and automatic. Each change marks the model dirty; the runtime's main loop
turns that into two signals, a key map rebuild and a pending save in `kumi-control::AutoSave`. The
throttle is not a timer reset, so a burst of changes is written once, 2 seconds after the first of them
(counted in USB frames), and a USB suspend, a bus reset or a reboot request flushes immediately so
nothing in flight is lost. The write lands in the power-cut-safe A/B store in `kumi-settings`. The
`SaveSettings` endpoint stays as an explicit "flush now" for a client that wants it, but the case never
needs it to keep a setting. A runtime loaded into RAM by a host has no storage and keeps settings in
RAM only.

## Stack

The shipping runtime targets `riscv32imcf` (`riscv32imc-unknown-none-elf` with `+f` enabled for
RV32F DSP) over a High Speed MUSB driver under `firmware/runtime`. The main loop services USB
(UAC2 + HID + vendor `postcard-rpc`), UART keyboard relay, OPSP-1 authorization, hardware WDT,
and power-cut-safe `AutoSave` while entering WFI idle sleep (>99.5% idle WFI when audio is quiet).
Started by `stage0` from a signed slot, it receives `BootState` in `a0`, copies the record into
DLM, confirms trials after USB enumeration health checks, records crash breadcrumbs, and installs
signed A/B updates into the inactive slot with read-back verification. Loaded into RAM by a host,
it runs without a flash slot (writing only the scratch window during an unlocked `dev/flash/test`).

- Rust `no_std`, `riscv32imc` + `+f` single-precision FPU (`RV32IMCF`, no `A` atomics or `D` FPU).
- Custom MUSB High Speed driver (`embassy-usb`), `postcard-rpc` on the vendor bulk interface,
  Ed25519 (`ed25519-dalek`) for firmware images and OPSP-1 host pairing.
- Audio runs on I2S0 + DMA channel 2 + CS43198 over I2C0 with real-time RV32F DSP (10-band
  trapezoidal state-variable EQ, Sound Engine DSP, 24-band FFT spectrum, EBU R128 LUFS/True-Peak).
- Code and hot data execute from ILM/DLM (`64 KiB` ILM / `256 KiB` DLM + `256 KiB` RT40 SRAM),
  so flash erases and programming never stall execution or audio DMA.

## DSP

The EQ uses trapezoidal-integrated state-variable sections (Simper/Zavalishin), designed in f64 and
run in f32. The first version used direct-form biquads, and its own test showed them unstable in
f32 for a 20 Hz band at 768 kHz: `1 − cos ω` falls below f32 precision. The state-variable form
keeps band gain within 1 % at 20, 31 and 62 Hz at 768 kHz and tolerates parameter changes while
running. With every band flat and no preamp the processing is skipped, so the path stays bit-perfect.

## USB device

High Speed, VID `0x1209` from pid.codes, a test PID until one is assigned.

| Interface | Class | Purpose |
|---|---|---|
| Audio control and streaming OUT, plus IN for a headset | UAC2, asynchronous with feedback | audio; present only while headphones are plugged in, as on the stock firmware, so that Android does not route all audio into the case |
| Keyboard and consumer keys | HID with boot protocol | typing anywhere, including boot loaders and iOS |
| Control | vendor `FF/4B/01`, bulk | `postcard-rpc`, logs, firmware update; MS OS 2.0 and WebUSB descriptors |

The keyboard interface carries two reports, keyboard as report ID 1 and consumer control as report
ID 2 (`kumi-hid`). In report protocol both reports are prefixed with their ID; when the host selects
boot protocol, the keyboard sends the plain 8-byte boot report with no ID, so boot loaders and iOS
work unchanged. A host-side walk of the report descriptor checks that the declared report sizes match
the bytes the firmware actually sends.

## Flash map (4 MiB)

| Offset | Size | Region | Written by |
|---|---|---|---|
| `0x000000` | 64 KiB | stage0, the image the boot ROM starts | installer; stage0 only zeroes its own magic to disarm itself |
| `0x010000` | 8 KiB | boot journal | stage0 and firmware through the journal |
| `0x040000` | 1 MiB | slot A | firmware update |
| `0x140000` | 1 MiB | slot B | firmware update |
| `0x240000` | 64 KiB | crash log | firmware |
| `0x300000` | 256 KiB | copy of the stock image, for returning to stock | installer only |
| `0x3E0000` | 128 KiB | settings | firmware |

`kumi-layout::region_for_write` enforces the last column in code, through the boot ROM flash adapter
in `kumi-chip` that stage0 and the runtime share: stage0 may write the journal and, to disarm itself,
the four bytes of its own `SPV@` magic at offset 4; the runtime may write the journal, the inactive
slot, the crash log and the settings. The installer works from service mode through the boot ROM
protocol and its own plan checks.

A third writer, `Writer::Scratch`, reaches exactly `0x3F0000..0x400000` (`kumi-layout::SCRATCH`), the
64 KiB block that gates G6 and G7 used, and nothing else. It lies inside the settings region, so only
code that cannot be running from an installed Kumi uses it: a runtime loaded into RAM by a host, for
`dev/flash/test`, and stage0's G2b entry, called from service mode. Neither writes unless the area it
uses reads erased, and both leave it erased.

## RAM map

| Range | Use |
|---|---|
| `0x0000_0000..0x0001_0000` | ILM window for image code (size to be confirmed by the probe) |
| `0x0010_0000..0x0010_2000` | boot ROM data, never loaded into |
| `0x0010_2000..0x0012_8000` | DLM window for image data |
| `0x0012_8000..0x0013_7D00` | stage0 code, data and stack. It stays resident after the jump: the runtime calls stage0's verify entry at `0x128008` (marker `KSV1` at `0x12800C`) to check an update with the key built into stage0, so the firmware must not use this range, and it is never a load destination. Service mode calls the dry run at `0x128004` and the G2b session at `0x128010` |
| `0x0013_7D00` | last crash, copied by stage0 (256 bytes) |
| `0x0013_7E00` | `BootInfo` from stage0 to the firmware (256 bytes) |
| `0x0013_7F00` | crash record of the current boot (256 bytes) |
| `0x0013_8000..0x0014_0000` | boot ROM stack in service mode, never touched |
