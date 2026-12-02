# Kumi Changelog

## 1.3.0

### Companion App, AMOLED Black Theme, Hi-Fi Player & Keyboard Auto-Switch
- **AMOLED Black + warm gold theme:** pure `#000000` OLED canvas with hairline card borders and warm gold accents across the companion app and Kumi Strip IME (with a Settings toggle to switch back to system Material colors).
- **Automatic keyboard switching with the case:** switches Android input to **Kumi Strip** when the Snap case attaches and restores the previous keyboard when detached. Works both ways automatically once `WRITE_SECURE_SETTINGS` is granted via ADB (persists across reboots); without that permission, detaching the case still restores the user's previous on-screen keyboard automatically. Debounces brief USB resets and firmware updates, never overrides manual keyboard switches made while the case stays attached, and ignores demo mode.
- **Hi-Fi player screen & playback ergonomics:** adds a dedicated pure-black Now Playing screen driven by Android `NotificationListenerService` with Hi-Res format badge, album/track controls, live 24-band post-DSP RTA with LUFS/dBTP, buffered scrubbing, quick Class-H / LV 1 V / HV 2 V / Line-Out and EQ toggles, optional auto-open when headphones are plugged in, and opt-in playback auto-resume if plugging a USB-C charger into the case briefly resets the USB link.
- **Clean background USB handoff & IME locale fixes:** releases the USB vendor interface when the app leaves the foreground (outside active firmware flashes) and reconnects cleanly on resume; fixes Turkish (`tr`) locale-aware casing (`i`/`İ`, `ı`/`I`) across layout translation, suggestions, and personal dictionary learning.

### Firmware, Cold Boot & Security Hardening
- **Faster cold boot & charger-plug stability:** speeds up `stage0` boot with a 4-word unrolled XIP copy under L1 I-cache, 32-bit RAM segment writes, 1 KiB flash verification chunks, `BootState` handoff to runtime, Turbo360 boot init, and lazy crash-log loading (cached without SPI flash scans while audio is streaming). Treats `Jack::Unknown` as audio-present on cold boot so plugging a charger into the case no longer triggers a second USB re-enumeration.
- **OPSP-1 session lock, throttling & WinUSB:** adds the `auth/lock` endpoint to clear RAM host authorization without a USB reset, throttles failed `auth/verify` attempts (`500 ms` backoff, blocked while audio streams on unpaired sessions) and explicit flash saves (`2 s` cooldown, blocked while streaming), clamps test tones to the configured `volume_limit`, and publishes the WinUSB `DeviceInterfaceGUIDs` MSOS descriptor for driverless Windows access.

### Desktop CLI & AutoEQ
- **AutoEQ parametric EQ support & signed bundle updates:** adds AutoEQ text profile parsing and formatting in `kumi` CLI alongside direct verified `.kumi` bundle flashing in `kumi update`.
- **Cross-platform release archives:** builds and checksums standalone `kumi` CLI binaries for Linux (`x86_64`, `aarch64`), macOS (`arm64`), and Windows (`x86_64`, native `BCryptGenRandom`).

## 1.2.0

### OPSP-1 Security Architecture & Zero-Friction Host Pairing
- **Tier-1 Cryptographic Host Pairing (Ed25519 challenge-response):** pair up to 4 trusted hosts (phones and computers) once via the physical `LShift + Backspace` (2 s) chord. Paired phones authenticate silently on every USB connect with 0 extra steps, while untrusted apps, foreign PCs, and browser tabs are blocked (`PresenceRequired`) from `EventMask::KEYS`, keymap/macro/combo/media mutations, hearing-safety overrides (`volume_limit` raises, 2 Vrms `Line-Out`, `dsd_direct`), `settings/reset`, and OTA `update/begin`. Routine Tier-0 audio controls (EQ, Tone, Crossfeed, Auto-Level, DAC filter, meters) remain open everywhere.
- **Case Security UI, Onboarding & Android Keystore wrapping:** stores the host Ed25519 seed wrapped in Android Keystore AES-256-GCM (excluded from cloud backup and device transfer), with one-tap phone pairing, a dismissible Home pairing banner for unpaired cases, post-install / post-update pairing prompts on the setup completion card, per-host revocation, Tier-2 unpair-all, and interactive `Shift + Backspace` presence prompts for unpaired OTA updates and factory restores.
- **Rotatable USB privacy serial (`device/rotate-serial`):** rotate the SipHash-2-4 USB `iSerialNumber` salt on demand from the app or CLI (`kumi serial rotate`) with automatic USB re-enumeration and automatic stock-backup re-tagging.
- **Hardened `stage0` & runtime invariants:** full-range persisted monotonic `min_generation` anti-rollback (surviving `OtherSlot` + `update/begin`), crash-only `CrashStreak` escalation (clean VBUS power-cycles stay in signed Safe Mode while real crashes and hardware watchdog resets reach BootROM recovery), speculative payload load guard, `FORMAT` byte covered in settings CRC (v8 with seamless migration from v6/v7), hearing-safety `Line-Out` vs `volume_limit` clamp, `ota_silence` reset on USB bus reset, dirty-gated flash saves, and full `unsafe` audit + release ELF symbol-strip gate.
- **Open Peripheral Security Profile ([OPSP-1](docs/SECURITY-PROFILE.md)):** documents the four-tier authorization model, honest non-Secure-Boot hardware boundary, and firmware/app compliance matrix.

### Companion App Hardening, Multi-Case Backups & UX Fixes
- **Hardened APK self-updater:** fail-closed certificate verification, strict anti-downgrade (`versionCode > installed`), GitHub asset SHA-256 verification, immutable read-only APK staging with automatic cleanup, and canonical-repository restriction for app self-updates.
- **IME privacy, Accessibility lockscreen & pinned dictionaries:** Kumi Strip honors `IME_FLAG_NO_PERSONALIZED_LEARNING` (incognito) and password fields, prunes expired unpinned clipboard entries on read, pins immutable commit SHAs and SHA-256 digests for all 20 downloadable dictionaries (with redirects disabled, 16 MiB cap, and 64-bit binary parser bounds), and guards media double-taps, quick-search, and password fields on the lockscreen.
- **Per-case stock backups:** binds stored stock flash backups to each case's serial (up to 8 cases on one phone) with legacy backup migration, so restoring one case never flashes another case's backup.
- **Audio, latency & 36-key polish:** eliminates Backspace double-delay when hardware media gestures are enabled and stops Accessibility interception inside Kumi (`0 ms` in-app Back), adds configurable Hardware Media Gestures tap windows (`180 / 240 / 320 ms`), moves `SnapLiveMirror` persistence off the main thread, yields 33 ms meter polling during active mutations, fixes `poll()` EQ-toggle race flicker and launcher-bridge EQ-off state, caches firmware EQ/Base-EQ biquad design across unrelated setting changes, gates background SPI NOR auto-saves on a 250 ms quiet window while accelerating USB re-enumeration controls by 2 s, eliminates audible stop clicks during UAC2 rate/stream switches (`192 -> 48 kHz`) via pre-I2S-stop CS43198 soft-ramp mute, replaces nonexistent `↑↓`/`Esc` hints in Instant Search with real 36-key shortcuts (`Alt+G/B`, `Shift+Enter`, `⌫`) across all 13 UI locales, and fixes Turkish `Shift+i -> İ` capitalization in Kumi Strip `TR` mode.

## 1.1.0

### Hi-Fi Audio, Live DSP & True 2 Vrms Line-Out
- **Live 24-band post-DSP RTA spectrum:** 60/96 fps vsync-interpolated spline drawn behind the EQ curve across *Home*, *Presets*, *Bands*, and *Effects*. Computed inside the case DSP via incremental per-stage FFT steps (zero audio glitches on app launch, minimize, or resume), works at up to 384 kHz bit-perfect, needs no `RECORD_AUDIO` permission, and uses 0% CPU in the background.
- **EBU R128 LUFS, True-Peak (`dBTP`) & hardware Auto-Level:** live loudness metering on *Home* and *Sound -> Effects*, plus optional on-case Auto-Level (attenuate-only under Android software volume so it never fights volume buttons, and peak-guarded up to `+4 dB` under UAC2 hardware volume).
- **Two-Layer Parametric EQ:** stack a fixed **Headphone Base (AutoEQ)** curve under all 4 persistent EQ slots, plus a quick **5-band Tone layer**, **Subsonic high-pass**, and **Mono-Bass** crossover.
- **True 2 Vrms Line-Out mode:** locks the CS43198 into fixed `2 Vrms` (`FixedHv`) + `0 dB` output and sets full `0 dBFS` Android media output on confirm (restoring your previous headphone volume when turned off).
- **Upgraded metering & graphs:** 30 Hz polled / 60–96 fps vsync-rendered asymmetric PPM stereo VU meters and taller zero-scroll EQ graphs.

### Instant Search, Hardware Media Gestures & Physical Keyboard UX
- **Instant Home Type-to-Search:** start typing on any Home screen to open a zero-animation app search overlay and press `Enter` to launch (no root required).
- **Native HID Consumer double-tap media controls in firmware:** `2x Shift` previous, `2x Backspace` next, `2x Space` play/pause — works with the screen off, in Doze, and on Android, macOS, Windows, Linux, and iOS.
- **System Shortcuts screen:** optional **Backspace-as-Back** outside text fields with 4-layer text-field guards and per-app exclusions, plus Speed Keys.
- **Full keyboard navigation inside Kumi:** locale-aware first-letter shortcuts across every screen (with globally reserved `G / B` scrolling), `Enter` tabs, `Space` EQ A/B, and bottom shortcut hints.

### Kumi Strip IME — 20 Typing Languages & 13 UI Languages
- **13 full app UI languages** (`en, de, es, fr, it, ja, ko, pl, pt, ru, uk, zh-CN, zh-TW`) with Android Per-App Language support.
- **20 Kumi Strip typing languages:** bundled English, Russian, Ukrainian, Japanese (Mozc), Korean (2-beolsik Hangul), Simplified & Traditional Chinese (Pinyin) plus 13 downloadable European dictionary packs.
- **Typing haptics & inset fixes:** configurable typing vibration (`Off / Smart / All keys`, `12 / 20 / 40 / 65 ms`) and fixed `WRAP_CONTENT` IME insets.

### Updates, Reliability & Security
- **Streamlined Updates screen & in-app changelog reader:** shows App and Case status side by side above the fold with actionable updates first, collapsible older versions, and formatted release notes with clickable links.
- **Glitch-free OTA & playback:** caches crash-log diagnostics in RAM (zero SPI flash stalls during streaming), eliminates unnecessary bulk-IN topic timeouts on Android MUSB hosts, automatically mutes the CS43198 DAC and pauses Android media playback while flashing case firmware, and fixes OTA trial-boot with headphones plugged in.
- **Stable / Developer (RC) update channels**, fixed 36-key Caps Word presets (`D+F` / `F+J`), and a new orthographic MindOne + Snap-In Case illustration.
- **Hardened release firmware (zero daily friction):** release slots disable lab/debug commands and UART sniffing; Ed25519 signed A/B OTA with monotonic anti-rollback; signature-protected launcher bridge and fail-closed APK signature checks; lockscreen guards, RAM-only clipboard (1 h TTL), opt-in WebUSB BOS, SipHash-2-4 USB serial, and a `Shift + Backspace` (2 s) physical-presence guard for service BootROM entry.

## 1.0.1

### Firmware
- **Fixed false Safe Mode triggers:** confirmed-slot boot health tracks monotonic wall time across USB suspend (10 s) instead of USB SOF frames, and clears `unhealthy_starts` before intentional `auto_uac`/mouse re-enumeration and host-requested normal reboots.

### Companion Android App
- **Guided 2-step Kumi Strip setup:** tracks both Android enablement and active keyboard selection and automatically opens the keyboard picker on return.
- **Direct update navigation:** tapping update banners jumps straight to the **Updates** tab and automatically resumes APK installation after granting "Install unknown apps".

## 1.0.0

- Initial public release of Kumi Rust firmware, open control protocol, CLI, emulator test suite, and companion Android app for the iKKO MindOne Snap-In Case.
