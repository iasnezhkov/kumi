# Kumi Changelog

## 1.3.3

### Kumi Strip IME & Language Switching
- **Stop the on-screen keyboard's language-switch key from trapping you on Kumi Strip when the case is detached:** when auto-switch is enabled and neither the Snap-In Case nor another hardware keyboard is connected, activating `SnapStripImeService` on an editable field suppresses the empty strip and immediately advances to the next enabled non-auxiliary language subtype of your active on-screen keyboard (`switchInputMethod(id, subtype)`), preserving two-way language cycling (`EN <-> RU <-> JA`) instead of closing the virtual keyboard.
- **Hardened detached pass-through safety:** preserves attached-case stability across transient HID dropouts (`anyCaseUsb` and detach-debounce guards), uses a tri-state mirrored auto-switch setting with safe strip reveal (`requestShowSelf`) on cancel/failure, avoids intra-Kumi subtype churn on input restarts, and enforces a sliding-window loop guard when Kumi is the only enabled keyboard.

## 1.3.2

### Audio Resume Reliability & Jitter Resilience
- **Fix silent playback after 1–5 minute pause / USB suspend:** exits `embassy-usb`'s suspend wait cleanly on peripheral-driven remote wakeup and SOF-only resume so EP0 control transfers (`SET_INTERFACE`, UAC2 volume/rate) never deadlock, runs suspend/resume transitions ahead of audio polling so streams never start at 30 MHz or lose their CPU clock profile, fixes the startup cycle-counter underflow on `launch()`, runs initial CS43198 unmute at 100 kHz with a 15 ms I2C budget plus verified readback retries (falling back to 100 kHz instead of permanently giving up muted), flushes ISO endpoints across suspend/resume, and disambiguates combined `INTRUSB` suspend/resume flags via `POWER_SUSPENDM`.
- **Smooth out brief audio stutters on screen unlock and UI bursts:** replaces the fixed 8 ms host-pause cutoff with a rate-aware window tied to the ring buffer fill level (with a 4–10 ms floor at 192/384 kHz), letting the PCM ring buffer absorb short USB scheduling stalls without wiping queued frames or inserting silence.
- **Prevent upward volume jump when turning Line-Out off:** stores the active `STREAM_MUSIC` step maximum alongside the saved pre-Line-Out volume, scales proportionally across ROM step-count changes (`15` / `25` / `60` steps), refreshes stale snapshots, and clamps restored volume downward (`min(saved, current)`) so disabling Line-Out can never raise playback volume above the current level.

### Typing, Media Gestures & Companion App Polish
- **Screen-off & lockscreen hardware media gestures:** adds an **Always / Screen off & lock** scope option in Hardware Media Gestures so double-tap `Shift` / `Backspace` / `Space` track controls work while the screen is off and remain active on the lockscreen (when a double-tap wakes the display) until unlocked (with zero typing defer once unlocked). Firmware accepts hardware media double-taps in volatile `TransportOnly` hold mode even when normal-typing media gestures are disabled, and the companion app keeps RAM-only `TransportOnly` across screen-off and lockscreen states with zero SPI flash wear while preserving manual Hold locks.
- **Fix Kumi Strip disappearing after app switching or lock/unlock:** replaces stale `Dialog.isShowing()` checks with real IME window visibility tracking, guards `onWindowHidden` against async self-hide/app-switch/lock races so `userDismissed` is never latched falsely, clears dismiss state across `SCREEN_OFF`/`USER_PRESENT`, and retries strip display when an in-flight hide races with typing.
- **Stop media gestures from triggering while typing:** restores `TYPE_WINDOWS_CHANGED` and adds `TYPE_VIEW_TEXT_SELECTION_CHANGED` plus a bounded focused-editable node scan in `RemapAccessibilityService` (so single-Activity apps such as Telegram remain detected across app switches), detects active hardware-keyboard IME strips (`>= 28 dp`), enforces a 1.8 s recent-typing guard across Backspace/Space edits, persists hardware media-gesture state across reboots, and gates firmware `LShift` double-tap on typing idle.
- **Fix wake/rollover symbol glitches and physical keycap map:** replaces the blocking 10 ms USB remote-wakeup wait with non-blocking scheduling so UART0 RX never overruns on wake, clears consumed one-shot modifiers on rollover, adds a 350 ms hold guard on `ALT_SYMBOL` long-press repeat, and aligns `F` (`-`), `H` (`_`), `Z` (`*`), and `N` (`!`) with the physical 36-key legends.
- **Zero touch-navigation overhead, inline presence prompts & cached releases:** enables `FLAG_RETRIEVE_INTERACTIVE_WINDOWS` only while a hardware keyboard is attached and shortcuts need window tracking, adds inline `Shift + Backspace` presence waiting during firmware updates, gates stock sysfs cleanly, and caches GitHub release lookups with ETag/304 handling.

### Companion App Case-Color Themes
- **Match accent colors to Snap-In Case finishes:** adds a 2x3 accent swatch picker in Appearance Settings covering all five Snap-In Case colors (`Yellow` keeping the existing warm gold AMOLED default byte-for-byte, plus `Black`, `White`, `Pink`, `Blue`) and `Dynamic` (Material You), with tuned dark OLED and light M3 palettes wired across the app, Kumi Strip IME, Instant Search, and DAP views in all 13 locales.

### 36-Key Keyboard Layout & HOLD Defaults
- **Real 36-key default HOLD chord (`Shift + Enter`):** changes the default hardware HOLD / Pocket Lock chord from the non-existent `LAlt + Enter` to `Shift + Enter` (1 s hold, wire-compatible with v9 `HoldChord`), hides unpressable `Alt+↵`/`Alt+⌫` options in the companion app Hold Lock card, and documents the exact 36-key physical layout in `docs/HARDWARE.md`.
- **Fix Android OS & One-Hand hardware keymap presets:** removes non-existent `0xE2` (`Left Alt`) triggers from `clicks_android_os` (now hold `.` Period for Layer 3) and `one_hand_sticky` (sticky `Shift` + hold `Space`), updates all 13 app locales, and pins a unit-test allowlist of physical 36-key HID sources in `KumiKeymapPresetsTest`.

### Firmware USB Deep Suspend (Phase 1)
- **Lower SPV5048 power draw during USB Suspend:** enables `MUSB_POWER_ENSUSPEND` and clears `USB_PHY_CTRL0` bit 7 after Bus Reset (preserving `ENSUSPEND` across remote wakeup and clearing it on `start`/`disable`), prioritizes `INTRUSB` Resume before Suspend so combined flags never trap the controller in suspend, and restores active state immediately on self-driven Mentor MUSB remote wakeup even without a host Resume IRQ.
- **Slower wake timer & paused LRADC0 in suspend:** stops Timer3 cleanly before reloading `LOAD`, slows periodic WFI ticks from 20 ms to 250 ms during suspend (keeping a 33x margin below the 8.30 s watchdog), defers suspend power-down cleanly until any active audio finishes, and pauses LRADC0 ch0 conversions during suspend (preserving `AON_PMU_LRADC_BIAS` / AVCC and discarding the first post-resume sample).

## 1.3.1

### Firmware Standby & Battery Life
- **Fix overnight standby drain while attached to the phone:** stops resetting the 180-second `GPIO5` keep-awake timer on bare USB bus resume (for example, brief phone wakeups for Wi-Fi or notifications), switches idle-timer tracking from SOF-coupled uptime to the hardware monotonic clock so suspended periods count cleanly, and still wakes the timer on real key presses, audio playback, RPC activity, or headphone jack events.

### Companion App & Kumi Strip IME
- **Restore reliable automatic keyboard switching on case detach:** re-enables zero-permission detach restoration by default (with the optional `WRITE_SECURE_SETTINGS` ADB setup collapsed behind an expandable row in Settings), fixes the async `switchInputMethod` + 20-subtype trap so Android switches back to the user's real on-screen keyboard instead of cycling back into Kumi Strip or a voice-typing auxiliary IME, suppresses the strip UI flash while detaching, and adds `USB_DETACHED` / `SCREEN_ON` / `USER_PRESENT` wake-sync guards with monotonic debounce.

## 1.3.0

### Audiophile Hardware & DSP Engine
- **120-step CS43198 hardware volume (`-60..0 dB`, `0.5 dB` steps):** direct DAC attenuation composed with host UAC2 volume, per-impedance-tier remembered volume, hold-to-repeat keyboard hotkeys (`case:vol+`/`case:vol-`), optional Consumer Volume intercept, and automatic bypass on Line-Out and DSD Direct.
- **HPLOAD auto-impedance, auto-gain & auto-EQ:** measures headphone load on plug-in, selects the CS43198 Class-H rail (`LowPowerLv` 1 Vrms / `AdaptiveHv` / `FixedHv` 2 Vrms), enforces monotonic per-tier hearing-safety caps (failing closed to the strictest tier while impedance is unknown), and optionally switches EQ slots by impedance tier.
- **Sound Engine DSP (`DC Phase Linearizer`, `Vinyl Processor`, `DSEE`, `2×/4× PCM Oversampling`):** adds 6 bilinear TPT all-pass analog Class A/B phase profiles, a transient-safe 2nd-harmonic Vinyl Processor with 3 Hz DC blocker and optional 12 Hz Arm Resonance, alias-free Classic DSEE upper-treble harmonic exciter (auto-bypass `>= 88.2 kHz` / DSD), and linear-phase half-band polyphase `2×`/`4×` PCM oversampling paired with CS43198 NOS (auto-bypass `>= 176.4 kHz` / DSD).
- **Instant hardware jack-unplug auto-pause:** sends a 24 ms HID Consumer Pause pulse when headphones are unplugged, sequenced ahead of `auto_uac_on_jack` re-enumeration.
- **Hardware HOLD / Pocket Lock:** toggles `TransportOnly` (media/volume only) or `FullLock` via `LAlt + Enter` (1 s configurable chord) or companion app/CLI, blocking pocket keypresses without waking the OLED screen while preserving OPSP-1 emergency passthrough priority.
- **Memory & footprint optimizations:** moves cold USB/RPC/UART helpers out of ILM into `.storage`, uses pure-`f32` biquad design on RV32, sequential settings migration (v9), dense endpoint dispatch table, and 4-byte CRC32 stage0 verification.

### Companion App, Monochrome AMOLED Theme & Keyboard Auto-Switch
- **Pure monochrome AMOLED theme & sound mode presets:** pure `#000000`–`#222222` monochrome dark surfaces with hairline borders and warm gold primary accents across the companion app and Kumi Strip IME (with a Settings toggle to switch back to system Material colors), plus Sony-style global sound modes (`Direct` with one-tap persisted previous-state restore, `Hi-Fi NOS`, `Walkman`, `Commute`) and up to 3 user-saved sound snapshots (never altering volume, safety limit, Line-Out, or auto-impedance).
- **Automatic keyboard switching with the case:** optional (opt-in on fresh installs, so no `WRITE_SECURE_SETTINGS` ADB prompt appears unless enabled) switch to **Kumi Strip** when the Snap case attaches, with automatic restoration of the previous on-screen keyboard on detach even without ADB. Also shows a virtual keyboard switcher in password fields when detached.
- **Post-OTA re-authentication & Tier-1 slot controls:** re-authenticates automatically after an A/B firmware update reboots into the new slot, prompts `LShift + Backspace` when physical presence is required during `update`, `reboot`, or `confirmBoot` (accepting already auto-confirmed slots cleanly), and routes manual `confirmBoot`, `switchSlot`, and `restartCase` commands through silent Tier-1 re-auth and presence prompts.
- **Charger-plug playback resume, clean background USB handoff & IME locale fixes:** adds opt-in playback auto-resume if plugging a USB-C charger into the case briefly resets the USB link; releases the USB vendor interface when the app leaves the foreground (outside active firmware flashes) and reconnects cleanly on resume; fixes Turkish (`tr`) locale-aware casing (`i`/`İ`, `ı`/`I`) across layout translation, suggestions, and personal dictionary learning.

### Firmware, Cold Boot & Security Hardening
- **Faster cold boot & charger-plug stability:** speeds up `stage0` boot with a 4-word unrolled XIP copy under L1 I-cache, 32-bit RAM segment writes, 1 KiB flash verification chunks, `BootState` handoff to runtime, Turbo360 boot init, and lazy crash-log loading (cached without SPI flash scans while audio is streaming). Treats `Jack::Unknown` as audio-present on cold boot so plugging a charger into the case no longer triggers a second USB re-enumeration, and clears stale queued HID reports on USB suspend with clean resume resync.
- **Trial rollback settings preservation (v9 -> v8):** keeps the last pre-v9 settings sector intact until an A/B trial slot is confirmed, so rolling back an unconfirmed `1.3.0` trial to `1.2.0` restores pre-upgrade settings and `paired_hosts` (changes made during the unconfirmed trial are discarded).
- **Bidirectional `1.2.0` <-> `1.3.0` protocol compatibility:** freezes all `v1.2.0` `postcard-rpc` endpoint and topic keys on their original paths while serving extended `AllPass` EQ and `1.3.0` hotkey schemas on `*/v2/*` paths with automatic client fallback and immediate mismatch fast-fail, so updating the companion app or firmware in either order connects cleanly without timeouts.
- **OPSP-1 session lock, Tier-1 audio/HOLD gates & WinUSB:** adds `auth/lock` to drop RAM host authorization without a USB reset, throttles failed `auth/verify` attempts (`500 ms` backoff, blocked while audio streams on unpaired sessions) and explicit flash saves (`2 s` cooldown, blocked while streaming), extends Tier-1 protection to HPLOAD safety-limit raises, attenuated hardware-volume raises, and HOLD mutations, clamps test tones to the configured effective volume limit, and publishes the WinUSB `DeviceInterfaceGUIDs` MSOS descriptor for driverless Windows access.

### Desktop CLI & AutoEQ
- **Full v9 CLI, AutoEQ & diagnostics:** adds `jack`, `volume`, `engine`, `keys hold`, `doctor`, `completions bash|zsh|fish`, AutoEQ `ParametricEQ.txt` import/export, and signed `.kumi` bundle flashing in `kumi update`.
- **Cross-platform release archives:** builds and checksums standalone `kumi` CLI binaries for Linux (`x86_64`, `aarch64`), macOS (`arm64`), and Windows (`x86_64`, native `BCryptGenRandom`).

## 1.2.0

### OPSP-1 Security Architecture & Zero-Friction Host Pairing
- **Tier-1 Cryptographic Host Pairing (Ed25519 challenge-response):** pair up to 4 trusted hosts (phones and computers) once via the physical `LShift + Backspace` (2 s) chord. Paired phones authenticate silently on every USB connect with 0 extra steps, while untrusted apps, foreign PCs, and browser tabs are blocked (`PresenceRequired`) from `EventMask::KEYS`, keymap/macro/combo/media mutations, hearing-safety overrides (`volume_limit` raises, 2 Vrms `Line-Out`, `dsd_direct`), `settings/reset`, and OTA `update/begin`. Routine Tier-0 audio controls (EQ, Tone, Crossfeed, Auto-Level, DAC filter, meters) remain open everywhere.
- **Case Security UI, Onboarding & Android Keystore wrapping:** stores the host Ed25519 seed wrapped in Android Keystore AES-256-GCM (excluded from cloud backup and device transfer), with one-tap phone pairing, a dismissible Home pairing banner for unpaired cases, post-install / post-update pairing prompts on the setup completion card, per-host revocation, Tier-2 unpair-all, and interactive `Shift + Backspace` presence prompts for unpaired OTA updates and factory restores.
- **Rotatable USB privacy serial (`device/rotate-serial`):** rotate the SipHash-2-4 USB `iSerialNumber` salt on demand from the app or CLI (`kumi serial rotate`) with automatic USB re-enumeration and automatic stock-backup re-tagging.
- **Hardened `stage0` & runtime invariants:** full-range persisted monotonic `min_generation` anti-rollback (surviving `OtherSlot` + `update/begin`), crash-only `CrashStreak` escalation (clean VBUS power-cycles stay in signed Safe Mode while real crashes and hardware watchdog resets reach BootROM recovery), speculative payload load guard, `FORMAT` byte covered in settings CRC (v8 with automatic migration from v6/v7), hearing-safety `Line-Out` vs `volume_limit` clamp, `ota_silence` reset on USB bus reset, dirty-gated flash saves, and full `unsafe` audit + release ELF symbol-strip gate.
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
