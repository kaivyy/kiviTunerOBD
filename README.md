<div align="center">

<img src="docs/assets/hero_banner.png" alt="kiviTunerOBD Banner" width="100%" />

<h3>Independent, Offline-First Android OBD-II Diagnostics & Live Telemetry Monitor</h3>

[![Android API 24+](https://img.shields.io/badge/Android-API%2024%2B%20(Target%2035)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin 2.2.21](https://img.shields.io/badge/Kotlin-2.2.21-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202026.06.01-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Version 0.2.10](https://img.shields.io/badge/Release-v0.2.10-9560F5?style=flat-square)](CHANGELOG.md)
[![Android CI](https://img.shields.io/badge/GitHub%20Actions-CI%20%26%20Release-2088FF?style=flat-square&logo=githubactions&logoColor=white)](.github/workflows/android_release.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)

</div>

---

**kiviTunerOBD** is an offline-first Android multi-vehicle diagnostic suite and live telemetry monitor built in Kotlin and Jetpack Compose for ELM327, USB OTG serial, Wi-Fi TCP, and Ethernet DoIP adapters. It combines clean-room SAE J1979 OBD-II, JOBD, UDS ISO 14229 & EV/BMS, GM ALDL 8192 (Opel Blazer) + TunerPro `.adx`, SAE J1939-73, Direct USB K-Line, and DoIP ISO 13400-2 decoding with native SQLite anti-bloat WAL logging, a bilingual (**English** / **Bahasa Indonesia**) interface, and a built-in 10-profile protocol simulator.

## Screenshots

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/assets/screen_dashboard.png" alt="Dashboard Screen" /><br />
      <b>Dashboard & Tachometer</b>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screen_live_data.png" alt="Live Data Screen" /><br />
      <b>Live Data & Sparklines</b>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screen_diagnostics.png" alt="Trouble Codes Screen" /><br />
      <b>DTC Scan (Mode 03/07/0A)</b>
    </td>
    <td align="center" width="25%">
      <img src="docs/assets/screen_settings_guide.png" alt="Settings & Language Screen" /><br />
      <b>Bilingual Settings & Guide</b>
    </td>
  </tr>
</table>

---

## Key Capabilities

- **4 Hardware Transports + Built-in ECU Simulator**
  - **Bluetooth Classic (SPP / RFCOMM)**: 3-stage socket fallback and connection settling.
  - **BLE GATT**: Unfiltered OBD discovery supporting `FFF0`, `FFE0`, `FF00`, `18F0`, `ISSC`, and Nordic UART profiles with MTU 247 negotiation.
  - **USB OTG Serial**: Native Android USB Host driver for FTDI (`2 ms` hardware latency timer), CP210x, CH340/CH341, PL2303, and CDC-ACM cables with `ATI` auto-baud probing, direct raw serial mode (`Baud = Auto` defaults to the selected cable profile baud), and persisted baud rate & wire mode (`ELM327`, `GM ALDL 8192`, `Direct USB K-Line`) across restarts.
  - **Wi-Fi TCP & DoIP**: Connects to `192.168.0.10:35000` (and persisted custom `host:port` endpoints) explicitly bound to `TRANSPORT_WIFI` so cellular data stays active without breaking OBD sockets, plus DoIP (`ISO 13400-2`) UDP/TCP `13400` transport.
  - **Connection Diagnostics & Simulator**: Inspects adapter firmware, OBD Pin-16 voltage, responding ECUs, ATQQ clone behavior, AT command traces, plus 10 virtual profiles (`CAN 11-bit Live Drive`, `CAN 29-bit`, `Legacy ISO 9141-2`, `Low Pin-16 Voltage`, `Fake-OK Clone`, `JOBD K-Line`, `UDS / EV BMS`, `Opel Blazer GM ALDL 8192`, `Heavy-Duty J1939 Diesel`, `Motorcycle Euro 5 / K-Line`).
  - **Complete Generic OBD-II + Read-Only CAN TCM Diagnostics (Modes 01 to 0A)**
    - Multi-ECU ISO-TP frame reassembly (`CAN 11-bit` including zero-padded 4-digit headers & headed colon-indexed multi-frame replies, `CAN 29-bit`, `ISO 9141-2`, `KWP2000`, `J1850 PWM/VPW`).
    - Mode `03` / `07` / `0A` Trouble Code scanning (count-prefixed & multi-line K-Line KWP2000, length-less KWP `80` / 1-byte no-address / checksum-less ISO 9141-2 & PCI-stripped/1-byte clone decoding, physical ECM CAN `7E0` UDS `19 02` & physical K-Line `ATSH81xxF1`/`ATSH80xxF1` fallbacks including `MIL OFF`, ISO 14230-3 `13`/`1300`/`13FF00`/`130000`/`13FFFF`, `17FF00`, and `18` status/group variants with 2-byte status-less & multi-line `57`/`58`, `NonCancellable` header & baseline `ATST` restore) & confirmed Mode `04` / KWP `14` clearing.
    - Read-only **Direct CAN TCM Scan** (`7E1 -> 7E9`, `18DA18F1 -> 18DAF118`, Mode `03`/`07`/`0A` + Default-Session UDS `19 02` with NRC `0x31` fallback, strict non-TCM filter, and `NonCancellable` ECM header restoration).
    - Mode `02` Freeze Frame snapshot, Mode `01` (`0101` / `0141`) Spark & Compression Readiness, Mode `06` On-Board Monitors, Mode `05` Legacy O2 Tests, and Mode `09` VIN / Calibration ID / CVN / ECU Name / IPT counters.
- **Multi-Vehicle Protocols & Custom Definitions**
- **JDM JOBD & Direct USB K-Line**: **JDM JOBD** (`Mode 21`/`13`/`18`, with `21 00`/`21 01` decoding and automatic Suzuki Pin 7 K-Line probing: `8112F1`, `8111F1`, `8110F1`, `8101F1` with automatic 4-byte `ATSH80xxF1` upgrade and `BUS INIT: ERROR` fast-skip, `C133F1`/`8133F1`, KWP 5-baud `ATIIA12`/`11`/`10`/`13`, ISO 9141-2 `686AF1`), **UDS ISO 14229 & EV/BMS** (`0x10`/`0x22`/`0x19 02`/`0x14`/`0x3E`), **GM ALDL 8192** (Opel Blazer Mode `01` telemetry + fault masks), **SAE J1939-73** (`DM1`/`DM2` SPN/FMI heavy-duty diesel), **Direct USB K-Line (`Raw FTDI`)** (universal staged fast-init probing ISO-14230 functional `0x33`, Honda PGM-FI Keihin `70ms/120ms` live tables `0x17`/`0x11`/`0x10` & blink DTCs `0x74`/`0x73`/`0x60`, ISO-14230 physical `0x11`/`0x10`/`0x12`, plus core Mode `01` & Mode `21` fallbacks), and **DoIP ISO 13400-2**. Note: legacy Pin 9-only SDL (`5V`) vehicles without Pin 7 K-Line are physically unsupported by standard ELM327 transceivers, strict 5-baud-only ECUs remain scoped to `ELM327 v1.5` (`PIC18F25K80`), and proprietary encrypted dongles (`ThinkDiag`, `Kingbolen Ediag`) do not speak standard ELM327 AT commands.
  - Manufacturer-specific capabilities depend on the ECU, model year, connector, and adapter. Suzuki Mode 21 layouts are covered by scripted tests. Vehicle validation is tracked in the [adapter report](docs/hardware/adapter_connectivity_report.md).
  - Import read-only TunerPro `.adx` XML files and `OBDb` JSON signalsets (up to 512 KB), then select the profile to activate it.
- **Oscilloscope Live Telemetry, Adaptive Polling, In-App Updater & Offline Storage**
  - `List` (Min / Avg / Max + smooth sparklines), `Graph` (oscilloscope chart with `Split Lanes` / `Overlay`, zero-phase Gaussian + Fritsch-Carlson `Smooth` / raw `Sharp`, synchronized `15s`/`30s`/`60s`/`All` time zoom backed by a 70s timed ring buffer, unit-aware `minSpan` scaling, display bucket downsampling, and drag-to-inspect crosshair showing exact raw ECU readings), `Gauge` (arc/bar), and `Record` views with live **Air-Fuel Ratio (`AFR` / `lambda`)** (`0x24..0x2B` wideband O2 priority with `0x44` commanded fallback, plus configurable `Air / Fuel` units), priority PID pinning, safe single-PID default with opt-in latched CAN multi-PID batching and reconnect-persisted single-PID fallback, `2.5s` CAN / `3.5s` K-Line poll resilience, single-ECU K-Line `ATST28` fast-timer tuning (`ATAT1` native on CAN) with safe fallback, and honest transitional connection banners.
  - Native Android SQLite WAL database (`kivituner_obd.db`, Schema v3 anti-bloat) with `auto_vacuum = INCREMENTAL`, 4 MB WAL checkpoint cap, 500 ms same-value telemetry dedup, auto-retention pruning, timeline playback (`1x`/`2x`/`4x`), and aligned CSV exports via Android Storage Access Framework (SAF).
  - **GitHub Releases In-App Updater** (`Settings -> App Updates`): toggleable auto-check, strict HTTPS GitHub host allowlist, manual redirect validation, 50 MB cap, fail-closed `SHA-256` verification against `SHA256SUMS.txt`, and scoped `FileProvider` APK installer for Android 7-15.
- **Bilingual UI & Beginner-Friendly In-App Guide**
  - Instant switching between **English** and **Bahasa Indonesia**, persisted durably in SQLite (`app_settings` table) across app restarts.
  - 5-tab **How to Use / Panduan Penggunaan** guide (`Quick Start` with native Compose `Canvas` diagrams, `Glossary & Ranges` covering `P/C/B/U` code letters and 7 typical gasoline sensor ranges including `AFR / Lambda`, `App Menus`, `Vehicles`, updated `Adapter Buying Tips` covering `ELM327 v1.5` `PIC18F25K80` vs proprietary `ThinkDiag`/`Kingbolen Ediag` dongles vs `USB FTDI` for true OBD-1, and 8 interactive `Troubleshooting` FAQs including `Raw FTDI` USB K-Line & GM ALDL setups).

---

## Tech Stack

| Layer | Library / Tool | Version |
|---|---|---|
| Language | Kotlin | `2.2.21` |
| Build Plugin | Android Gradle Plugin (AGP) | `8.10.1` (Gradle `8.11.1`) |
| Android SDK | `compileSdk` / `targetSdk` / `minSdk` | `35` / `35` / `24` |
| UI Toolkit | Jetpack Compose BOM (`material3`, `ui`, `foundation`) | `2026.06.01` |
| Navigation | Navigation Compose | `2.9.8` |
| Lifecycle | AndroidX Lifecycle Runtime & ViewModel Compose | `2.10.0` |
| Core & Activity | AndroidX Core KTX / Activity Compose | `1.16.0` / `1.10.1` |
| Concurrency | Kotlinx Coroutines Android | `1.11.0` |
| Persistence | Native Android SQLite WAL + DataStore Preferences | SQLite v3 / `1.3.0` |
| Testing | JUnit 4 + Kotlinx Coroutines Test + Android Lint | `4.13.2` / `1.11.0` |

---

## Quick Start & Local Build

Requirements:
- **JDK 17** or **JDK 21** (`jvmTarget = JVM_17`)
- **Android SDK** (`platforms;android-35`) with `ANDROID_HOME` configured (or `sdk.dir=...` set in a local, gitignored `local.properties`)

Run source hygiene checks, JVM unit tests, Android Lint, debug APK, compact release APK, and release AAB:

```bash
export ANDROID_HOME=/path/to/android-sdk
./scripts/development/verify_local.sh
```

Or run Gradle targets directly:

```bash
./gradlew testDebugUnitTest lintDebug assembleRelease bundleRelease
```

---

## Automated GitHub Actions Builds & APK Signing

This repository includes preconfigured GitHub Actions workflows so compact R8-shrunk APKs are built automatically with no credentials stored in Git:

- **CI Workflow** ([`.github/workflows/android_ci.yml`](.github/workflows/android_ci.yml)): Runs source hygiene, secret/path leak checks, JVM unit tests, Android Lint, and builds debug + release APKs on every push/PR to `main`.
- **Release Workflow** ([`.github/workflows/android_release.yml`](.github/workflows/android_release.yml)): Triggers automatically on version tags (`v*`, e.g. `v0.2.10`) or manual `workflow_dispatch`. Produces a compact R8-minified APK (`isMinifyEnabled = true`, `isShrinkResources = true`, filtered locales `en`/`id`/`in`), an AAB bundle, and `SHA256SUMS.txt`, attaching them to GitHub Releases.

### Setting Up Release Signing Safely (Optional but Recommended)

Android requires a cryptographic signature to install release APKs directly on devices. Generate your own upload/release keystore **outside** the repository and store it solely in **GitHub Repository Settings -> Secrets and variables -> Actions**:

```bash
keytool -genkeypair -v \
  -keystore kivitunerobd-release.jks \
  -alias kivitunerobd \
  -keyalg RSA -keysize 2048 \
  -validity 10000

base64 -w 0 kivitunerobd-release.jks
```

Configure these 4 GitHub Actions secrets:

| Secret Name | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | Base64 output of `kivitunerobd-release.jks` |
| `KIVITUNEROBD_KEYSTORE_PASSWORD` | Keystore password |
| `KIVITUNEROBD_KEY_ALIAS` | Key alias (e.g. `kivitunerobd`) |
| `KIVITUNEROBD_KEY_PASSWORD` | Key password |

Never commit `.jks`, `.keystore`, `.p12`, `.pem`, `.env`, or `local.properties` files. When these secrets are omitted, GitHub Actions still builds a valid `-unsigned.apk` artifact for verification.

---

## Security & Privacy Highlights

- `android:usesCleartextTraffic="false"` and `android:allowBackup="false"` enforced in `AndroidManifest.xml`.
- Zero analytics SDKs, zero cloud uploads, and zero location tracking; sensor logs stay offline in SQLite WAL, while optional in-app update checks strictly fetch public GitHub release metadata/APKs over HTTPS and verify `SHA-256` checksums before installation.
- Parameterized SQLite statements (`SQLiteStatement` / bound `?` args) and strict ELM327 command/endpoint sanitization.
- Release metadata stripping (`dependenciesInfo { includeInApk = false; includeInBundle = false }`, `vcsInfo { include = false }`).

---

## Documentation

- [Design System & Visual Decisions](docs/design/design_system.md)
- [UI Design Reference (Mobile & Tablet)](docs/designjson.md)
- [ADR 0001: Project Foundation](docs/architecture/adr_0001_project_foundation.md)
- [Open-Source Reference Audit](docs/research/obdmobile_analysis.md)
- [Multi-Vehicle Protocols & Architecture](docs/research/multi_vehicle_protocols.md)
- [Adapter Connectivity & Compatibility Report](docs/hardware/adapter_connectivity_report.md)
- [Signing & Distribution Guide](docs/release/signing_and_distribution.md)
- [Privacy Policy & Play Data Safety](docs/release/privacy_and_data_safety.md)
- [Security & Performance Audit](docs/release/security_and_performance_audit.md)
- [Changelog](CHANGELOG.md)
