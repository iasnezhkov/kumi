<!-- SPDX-FileCopyrightText: 2026 Ilia Snezhkov -->
<!-- SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0 -->

# Kumi: Companion Android App

Companion Android app (**Kumi**, package `org.mindone.snapcase`) for the iKKO Snap keyboard and
CS43198 DAC case on the iKKO MindOne. Runs on **stock Android 15 (API 35)** and **LineageOS 23/24
(Android 16/17)** without root. Built with Kotlin, Jetpack Compose, and Material 3.

The app talks to both **Kumi firmware** (`1209:0001`, vendor interface `FF/4B/01`) and **stock
firmware** (`0661:0881`, read-only legacy view), and handles guided backup, installation, signed
A/B updates, and bit-for-bit return to stock through the immutable boot ROM (`0666:0888`).

## Highlights (`1.3.0`)

- **Pure monochrome AMOLED theme &amp; Sound Mode presets:** Pure `#000000`–`#222222` monochrome dark
  surfaces with warm gold primary accents across the app and Kumi Strip IME (plus a Settings toggle
  for system Material colors). Global Sony-style sound mode presets (`Direct` with one-tap persisted
  previous-state restore, `Hi-Fi NOS`, `Walkman`, `Commute`, and up to 3 user-saved sound snapshots)
  switch DSP and DAC filter state without touching volume, safety limit, Line-Out, or auto-impedance.
- **Guided Stock to Kumi installer &amp; per-case backups:** Runs the Rust `kumi-flasher` and
  `kumi-install` code directly via `libkumi_jni.so`. Verifies Ed25519 `.kumi` bundles before
  opening USB, saves a double-read verified 4 MiB stock backup with `fsync` keyed per case serial
  (up to 8 cases on one phone), writes a power-fail-resumable plan, and pauses Android audio via
  transient AudioFocus during OTA.
- **OPSP-1 host pairing &amp; privacy:** Pairs the phone once via the physical `LShift + Backspace`
  (2 s) chord. The host Ed25519 seed is wrapped in Android Keystore AES-256-GCM (excluded from cloud
  backup and device transfer). Supports Home pairing prompts, per-host revocation, Tier-2 unpair,
  session lock, clean background USB interface release, and on-demand rotation of the SipHash-2-4
  USB serial (with automatic stock-backup re-tagging).
- **Audio, hardware volume &amp; Sound Engine DSP:** 120-step CS43198 hardware volume (`-60..0 dB`,
  `0.5 dB` steps, per-tier memory), HPLOAD auto-impedance with auto-gain (`LowPowerLv` 1 Vrms /
  `AdaptiveHv` / `FixedHv` 2 Vrms), per-tier safety caps, and auto-EQ switching, plus Sound Engine
  DSP (`DC Phase Linearizer`, `Vinyl Processor` + Arm Resonance, `DSEE`, and `2×`/`4×` PCM
  oversampling). Also controls 24-band post-DSP RTA spline (60/96 fps interpolated behind EQ
  curves, no `RECORD_AUDIO` permission), EBU R128 LUFS / True-Peak (`dBTP`) meter and optional
  Auto-Level, two-layer 10-band parametric EQ (Headphone Base / AutoEQ + 4 flash slots + 5-band Tone
  + Subsonic high-pass + Mono-Bass crossover + 16 built-in presets), ISO 226 dynamic loudness,
  spatial crossfeed, soft peak limiter, fixed 2 Vrms Line-Out, DAC digital filters, L/R balance,
  DSD Direct, vertical/horizontal stereo VU meters, opt-in charger-plug playback resume, and
  L/R/Phase test tones. Audio controls stay editable even when the 3.5 mm jack is unplugged.
- **Hardware keys, HOLD &amp; layers:** 4 in-case key layers, tap-hold, one-shot modifiers, Caps Word,
  8 combos, 8 macros, 5 built-in 36-key presets (Clicks / BlackBerry / one-hand / Russian hardware
  layout), hardware HOLD / Pocket Lock (`Shift + Enter`, `TransportOnly` or `FullLock`), instant
  jack-unplug auto-pause, Stay-awake toggle, and configurable firmware Hardware Media Gestures
  (`180 / 240 / 320 ms` tap window).
- **Kumi Strip IME &amp; auto-switch:** Compact 46 dp bottom autocomplete bar for physical keyboard
  typing (works on Android 15–17 without shifting the app viewport). Switches automatically to Kumi
  Strip when the case attaches and restores the previous keyboard on detach (two-way with
  `WRITE_SECURE_SETTINGS`, automatic restore on detach without special permissions), and keeps a
  virtual keyboard switcher reachable in password fields when detached. Built-in layout translator
  for 20 languages (`EN`, `RU`, `UK`, `JA` Mozc Romaji, `KO` 2-beolsik Hangul, `ZH-CN` and `ZH-TW`
  Rime + OpenCC Pinyin bundled offline; `ES`, `DE`, `FR`, `IT`, `PT`, `PL`, `NL`, `TR` with Turkish
  `i`/`İ` casing, `CS`, `SV`, `FI`, `RO`, `HU` as pinned downloadable packs), typing haptics, emoji
  search, RAM-only clipboard history (1 h TTL, pruned on read), text snippets, and strict
  incognito/password field guards (`IME_FLAG_NO_PERSONALIZED_LEARNING`).
- **System Shortcuts &amp; keyboard navigation:** Powered by the `Kumi Keyboard Shortcuts`
  Accessibility service (no root needed): Home screen instant type-to-search app overlay (works on
  any launcher), optional Backspace-as-Back outside text fields (with 4-layer text-field guards,
  excluded-apps list, and `0 ms` in-app Back inside Kumi), Speed Keys, lockscreen guards, and full
  keyboard navigation inside the app (`G / B` scrolling, `Space` EQ A/B, locale-aware screen hotkeys).
- **Hardened updates &amp; channels:** Stable and Developer (RC) channels with in-app changelog
  reader, fail-closed APK certificate verification, strict anti-downgrade (`versionCode`), GitHub
  asset SHA-256 verification, and canonical-repository checks.
- **13 UI languages &amp; demo mode:** English, Russian, Spanish, Japanese, German, French,
  Portuguese, Italian, Ukrainian, Polish, Simplified Chinese, Traditional Chinese, and Korean
  (selectable per app in Android settings; verified by `python3 -I tools/check_l10n.py`). Includes an
  in-process simulated demo case that exercises install, update, audio, EQ, keymap, and restore flows
  without hardware attached.

## Build

```sh
cd app
./gradlew testDebugUnitTest assembleDebug lint
./gradlew assembleSystem
```

- `local.properties` (`sdk.dir`) is local and gitignored.
- The Gradle wrapper checks its distribution digest (`distributionSha256Sum` in
  `gradle/wrapper/gradle-wrapper.properties`).
- Build variants:
  - `debug`: standalone build without `sharedUserId`; installs on any Android 15+ phone (USB Host
    access to Kumi and boot ROM works without root).
  - `release`: standalone signed build when `kumi.keystoreFile` / `KUMI_KEYSTORE_*` is set.
  - `system`: optional ROM build adding `android:sharedUserId="android.uid.system"`
    (`app/src/system/AndroidManifest.xml`), unsigned for platform signing in LineageOS.

| Component | Version |
|---|---|
| Gradle (wrapper) | 9.8.2 |
| Android Gradle Plugin | 9.5.0 |
| Kotlin / Compose compiler | 2.4.21 |
| Compose BOM | 2026.09.00 (Material 3 1.4.0) |
| compileSdk / targetSdk / minSdk | 37.0 / 36 / 35 |
| JDK for Gradle | JDK 21+ (Java 17 bytecode) |

`libkumi_jni.so` (`arm64-v8a`) is compiled automatically by the `cargoBuildKumi` Gradle task from
`crates/kumi-jni` (Rust profile `android`, target `aarch64-linux-android`, Android NDK
`28.2.13676358`).

| Gradle property (`-P…`) | Purpose |
|---|---|
| `kumi.releaseKey` | 64-hex Ed25519 public key used to verify `.kumi` packages; without it, flashing is disabled and demo mode stays available |
| `kumi.packagesDir` | Directory containing signed `.kumi` bundles to embed in `assets/kumi/` (bundles are never committed to Git) |
| `kumi.releasesRepo` | GitHub repository checked for firmware updates (default `iasnezhkov/kumi`, configurable in app settings) |
| `kumi.workspace` | Override path to the Rust Cargo workspace (auto-detected as `..` in the standalone repo or `../kumi` in monorepo layout) |
| `kumi.skipNative` | `true` to run JVM unit tests and lint without building `libkumi_jni.so` |
| `kumi.ndkDir`, `kumi.rustup` | Custom paths to Android NDK and `rustup` |

## Architecture

| Package | Responsibility |
|---|---|
| `org.mindone.snapcase.kumi` | `KumiNative` JNI bridge, `KumiClient` typed RPCs, `KumiSession` state machine, `KumiEqPresets`, `KumiKeymapPresets`, `SnapLiveMirror` |
| `org.mindone.snapcase.ime` | `SnapStripImeService`, `ImeKeyProcessor`, `PhysicalLayoutTranslator`, `RomajiKanaConverter`, `HangulComposer`, `PinyinEngine`, `LocaleVariations`, `EmojiCatalog`, `ClipboardStore`, `QuickLauncher`, `QuickSearchActivity`, `QuickSearchOverlayController`, `QuickSearchBridge` |
| `org.mindone.snapcase.ime.dict` | `SnapDictBinary` (EN/RU/UK/KO + pinned downloadable packs), `JapaneseDict` (Mozc `SNAPJA01`), `PinyinDict` (Rime + OpenCC `SNAPPY01`), `SuggestionEngine`, `PersonalDictionary`, `DictionaryPackManager` |
| `org.mindone.snapcase.transport` | Android USB Host transport (`UsbCasePort`, `ServiceMode`), optional stock hidraw transport |
| `org.mindone.snapcase.ui` | Material 3 Compose screens (`KumiHome`, `KumiAudio`, `KumiEq`, `KumiKeys`, `KumiFirmware`, `KumiDeveloper`, `KumiDetailsScreen`, `SystemShortcutsScreen`, `AppSettingsScreen`, `KeyTesterScreen`, `CaseKeyNav`, `MindOneCaseIllustration`, `ImeSettingsScreen`, `SnapStripBar`) |
| `org.mindone.snapcase.remap` | `RemapAccessibilityService` (`Kumi Keyboard Shortcuts`) for Home overlay type-to-search, Backspace-as-Back, Speed Keys, lockscreen guards, and optional Android-side key remapping |

JSON models and enum contracts are pinned against `crates/kumi-bridge/tests/fixtures/contract.json`
and checked in both Rust and JVM unit tests (`ContractTest`).

## Rebuilding offline dictionaries

Bundled dictionaries in `app/src/main/assets/dict/` are reproducible from open corpora:

```sh
python3 tools/build_dict.py en_50k.txt app/src/main/assets/dict/en.snapdict 15000 latin
python3 tools/build_dict.py ru_50k.txt app/src/main/assets/dict/ru.snapdict 15000 cyrillic
python3 tools/build_dict.py uk_50k.txt app/src/main/assets/dict/uk.snapdict 12000 cyrillic
python3 tools/build_dict.py ko_50k.txt app/src/main/assets/dict/ko.snapdict 15000 hangul
python3 tools/build_ja_dict.py /tmp/mozc-cache app/src/main/assets/dict/ja.snapja 35000
python3 tools/build_zh_dict.py /tmp/zh-cache app/src/main/assets/dict/zh_cn.snappy app/src/main/assets/dict/zh_tw.snappy 18000
```

## Network &amp; security boundaries

- Network requests use HTTPS (port 443) only, scoped to GitHub release APIs (`api.github.com`,
  `github.com`, `objects.githubusercontent.com`, `release-assets.githubusercontent.com`) and
  on-demand open dictionary downloads (`raw.githubusercontent.com` pinned by immutable commit SHA
  and SHA-256 digest, with redirects disabled and a 16 MiB cap).
- Downloaded `.kumi` packages undergo strict Ed25519 verification (`verify_strict`) on download and
  again before flashing.
- Flash-writing commands against stock firmware (`SET 0x01`, `0x04`, `0x05`) are never sent; see
  [STOCK-CONTROL.md](STOCK-CONTROL.md).

## License

Licensed under **PolyForm Noncommercial License 1.0.0** ([LICENSE](LICENSE)). Third-party notices
for AOSP keyboard layouts, FrequencyWords, Google Mozc, Rime, Unicode Emoji, and Gradle Wrapper are
listed in [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
