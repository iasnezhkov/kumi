<!-- SPDX-FileCopyrightText: 2026 Ilia Snezhkov -->
<!-- SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0 -->

# Roadmap

Each milestone runs entirely from RAM first; the flash is written only after the gates in
[Flashing](FLASHING.md) are passed.

| Milestone | Result | Acceptance |
|---|---|---|
| M0 | workspace, protocol, DSP, keymap, keyboard link, image format, A/B journal, diagnostics, installer, boot ROM protocol | host tests and RV32 builds (done) |
| M1 | start-up in RAM: CPU clock, ILM/DLM sizes, FPU, timer, interrupts, keyboard UART frames | the probe report; frames captured while typing |
| M2 | USB High Speed on `embassy-usb`: HID keyboard, vendor interface, `postcard-rpc`; client and CLI | the phone types through the case; the CLI and an unprivileged app read `device/info` |
| M3 | layers and remapping in the case, the keyboard MCU commands | the key tester shows remapped keys through `keys/events` |
| M4 | DACs over I2C, I2S and DMA, UAC2 at 44.1–192 kHz, volume in the DAC, audio presence following the jack | playback with zero underruns |
| M5 | EQ, 384 and 768 kHz, DoP and native DSD, headset microphone | measured frequency response matches the design |
| M6 | flash driver, settings storage (the store is written and host-tested in `kumi-settings`), stage0 protection | a power cut during a settings write loses nothing |
| M7 | stage0 binary, signed A/B updates, rollback, install and return to stock from the app and CLI | a broken slot falls back; both broken reach the boot ROM |
| M8 | research: charger and battery, keyboard MCU protocol (LEDs, sleep), hardware EQ block | a report with measurements |

## Feature state (Kumi 1.3.0)

**hardware**: works on the real case booted from flash (`stage0` 360 MHz + 90 MHz Quad-SPI XIP + signed A/B slots); **code**: written
and host-, model- or emulator-tested, not yet accepted on the case; **missing**: not written. The last
column says whether the open part can be finished without the case.

| Feature | Milestone | State | Open part | Without the case |
|---|---|---|---|---|
| start-up from flash (`stage0` early L1 I-cache + 4-word XIP copy + lazy BootROM + 360 MHz + DC-DC + 90 MHz Quad-SPI XIP + `BootState` RAM handoff + lazy crash-log scan), 4-tier workload DVFS (30/90/180/360 MHz), PLIC `wfi` ~99.5% idle sleep, L1 I-cache, RT40 `.storage`, `CMU_CLKEN0` I2S clock gating, SipHash-2-4 rotatable EFUSE USB Serial, `system/telemetry` | M1, M7 | hardware | re-measure 1.3.0 cold-boot ms on hardware | no |
| hardware watchdog (`0x20003020`, `watchdog_armed: true`, kicked in 1-wire verify) | M1 | hardware | — | — |
| USB High Speed, combined HID keyboard + consumer + 3-button mouse/wheel, vendor RPC, MS OS 2.0 (`WINUSB` + `DeviceInterfaceGUIDs`) + opt-in WebUSB URL descriptors, Remote Wakeup | M2 | hardware | — | — |
| CLI over direct host USB (`kumi`, macOS/Linux/Windows `libusb-1.0`), ADB (`--adb`), AutoEQ import/export, `.kumi` bundles, `doctor`, `--format text\|json`, shell completions | M2 | hardware | live Windows WinUSB check | yes |
| SDK `kumi-client` + `kumi-flasher` + `kumi-bridge` + `kumi-jni` + `kumi-wasm` ([SDK](SDK.md)) | M2 | hardware (CLI & Kotlin JNI) + wasm32 (`kumi-wasm`) | live Windows WinUSB check (Python/Swift dropped — no consumers) | yes |
| Android app (`app/`, pure monochrome AMOLED + warm gold Material 3, 13 UI locales, Sony-style Sound Mode presets + 3 user snapshots, GitHub Releases updates, Stock-to-Kumi wizard, **Kumi Strip** 20-language IME with attach/detach auto-switch and Turkish `TR` casing, Speed Keys, background USB release, charger-plug playback resume, Android 15–17 without root) | M2 | hardware | stock Android 15 end-to-end install pass | no |
| web configurator (WebUSB at `nonbiri.dev/mindone/case`) | M2 | code | live Chrome desktop/Android WebUSB check | code yes, acceptance no |
| remapping in the case, key tester (`keys/events`), hold/toggle layers | M3 | hardware | live multi-key layer acceptance on phone | no |
| QMK tap-hold (mod/layer), one-shot mods, Caps Word, 8 key combos, HID mouse keys (CLI/protocol), 8×16 hardware macros, 12 CaseHotkeys (`vol+`/`vol-`/`hold` added in 1.3.0), hardware HOLD / Pocket Lock, instant jack-unplug auto-pause, host LED tracking, timing config | M3 | code | live HOLD, unplug-pause & multi-key acceptance on phone | no |
| keyboard MCU commands (LEDs, sleep) | M3, M8 | hardware (partial) | stock relay + keep-awake (`GPIO5`) live; extended MCU commands undecoded | no |
| hardened release vs lab builds: `dev/*` & `EventMask::UART` disabled (`Unsupported`) in release `"slot"`, monotonic anti-rollback, `FLAG_LAB` isolation, `Shift + Backspace` BootROM guard; timed `dev/unlock`/`peek`/`poke`/`i2c`/bench only in `"slot-lab"` or RAM `"ram"` | M4, M7 | hardware | — | — |
| UAC2 playback 44.1–384 kHz (S16/S24/S32), 120-step CS43198 hardware volume (`-60..0 dB`, `0.5 dB` steps), HPLOAD auto-impedance + auto-gain + auto-EQ, click-free 400 kHz I2C + Soft-Ramp, Class-H + true 1 Vrms LV (`HP_OUT_CTL_1=0x11`) / HPF / De-emphasis / Line-Out / Auto-UAC (`LRADC0`) | M4, M5 | code | live listening & HPLOAD acceptance on phone | no |
| RV32F 10-band EQ + Base/Tone layers + Sound Engine DSP (`DC Phase Linearizer`, `Vinyl Processor` + Arm Resonance, `DSEE`, `2×`/`4×` PCM Oversampling) + ISO 226 Loudness + Crossfeed + Limiter + Mono + Swap + Phase Invert + 24-band RTA + LUFS/True-Peak + Auto-Level + test tones | M5 | code | live listening & 4× oversampling counter check on phone | no |
| DoP64/128 (`176.4`/`352.8 kHz`), `dsd_direct`, Native DSD64/128/256 (`Alt 4 FORMAT_RAW_DATA`) | M5 | hardware | live Linux ALSA `DSD_U32_BE` playback check on Alt 4 (descriptor + emulator verified) | no |
| headset microphone (`audio_in`) | M5 | missing | hardware limitation: mic line not routed to SPV5048 ADC on Snap PCB | no |
| boot ROM flash adapter, settings store (`FORMAT=9` with lossless V1–V8 migration and trial v9 -> v8 rollback sector preservation), live apply, autosave deferred during playback | M6 | hardware | live trial-rollback verification on phone | no |
| `stage0` in flash, signed A/B updates, trial confirmation, rollback, crash records, safe mode | M7 | hardware | CLI/app return-to-stock acceptance on phone | no |
| install, backup, restore and `stage0` update from `kumi --usb brom ...` | M7 | hardware | — | — |
| broker service for other Android apps (`kumi.permission.CONTROL`) | — | out of scope | intentionally omitted to keep Android attack surface minimal while no external consumers exist | — |
| charger and battery telemetry | M8 | missing | hardware limitation: no charger IC connected to SPV5048 I2C0/I2C1 (`battery: false`) | no |

## How Kumi improves on the stock firmware

| Stock | Kumi |
|---|---|
| settings live in RAM and are lost when the case sleeps | changes apply live with no save button, persist on their own, and are restored at every start |
| no remapping in the case | layers and remapping in the case, working on every host |
| EQ coefficient tables for fixed rates | parametric EQ designed for the actual rate, auto preamp, bit-perfect when flat |
| no firmware updates | signed A/B updates with automatic rollback |
| saving settings erases 8 KiB including neighbouring data; a written config block is never applied | journaled, power-fail-safe storage |
| a private protocol that needs system privileges on Android | an open, self-describing protocol usable without privileges |
| no diagnostics | crash records, safe mode, logs |

Audio dropouts seen on the phone were traced to the phone's USB audio path, not to the case, so
they are not listed as a stock firmware defect.
