# Research Synthesis: Open-Source OBD-II Reference Audit

This document synthesizes verified findings from inspecting 9 open-source OBD-II reference implementations for architectural and protocol research in `kiviTunerOBD`. All implementation in `kiviTunerOBD` is an original clean-room Kotlin codebase built against public OBD-II (SAE J1979 / ISO 15765-2 / SAE J2012) and ELM327 specifications.

---

## 1. License & Legal Compliance Audit

| Repository | Platform / Language | License | Third-Party Libraries / Assets | Legal Implication for `kiviTunerOBD` |
|---|---|---|---|---|
| `AndrOBD` | Android (Java) | **GPL-3.0** (`LICENSE`, `strings.xml`); file headers GPLv2-or-later | `usb-serial-for-android:3.9.0` (LGPL-2.1/MIT), `achartengine-1.2.0.jar` (Apache-2.0), `speedviewlib:1.6.1` (Apache-2.0), AndroidX | Strong copyleft. Study protocol/driver behavior only; zero code reuse. |
| `OpenOBD` | Android (Kotlin/Compose) | **GPL-3.0** (`LICENSE`) | Zero non-AndroidX/JetBrains runtime deps (`core-ktx`, `activity-compose`, `compose-bom`, `coroutines-android`) | Strong copyleft. Study architecture/protocol behavior only; zero code reuse. |
| `obdium` | Desktop (Rust + Tauri + JS) | **GPL-3.0** (`LICENSE`) | `serialport:4.7.1`, `sqlite:0.37.0`, `evalexpr:12.0.2`, `tokio`, `tauri:2`, `rmcp`, `axum`, `vpic.sqlite.xz` (NHTSA vPIC) | Strong copyleft. Study protocol/ISO-TP/test design only; zero code/DB reuse. |
| `OBDvis` | Android (Kotlin/Compose) | **Apache-2.0** (`LICENSE`) + `THIRD_PARTY_NOTICES.txt` | AndroidX, `androidx.car.app:app:1.7.0`, `kotlinx-coroutines-android:1.9.0`, `MPAndroidChart:v3.1.0` (Apache-2.0) | Permissive, but `kiviTunerOBD` uses independent original implementation + attribution policy. |
| `obd-scanner-android` | Android (Kotlin/Compose) | **Apache-2.0** (`LICENSE`, template placeholder copyright) | Hilt `2.59.2`, DataStore `1.2.1`, Navigation Compose `2.9.8`, `kotlin-obd-api:v1.4.1` (Apache-2.0), `detekt`, `ktlint`, MockK, Turbine | Permissive. Reference for permissions, CI linting, and cooperative polling pause. |
| `Free_OBD` | Android (Kotlin/Compose) | **Apache-2.0** (`LICENSE`) | Koin `3.5.6`, Room `2.7.0`, Gson `2.11.0`, `kotlin-obd-api:1.4.1` (unused dead dep), `assets/dtc_codes.db` (9,415 rows, undocumented provenance) | **Warning**: Do NOT copy `assets/dtc_codes.db` or `pid_definitions.json` because provenance/licensing of bundled assets is undocumented. |
| `OBD2_iOS` (`OBDMVP`) | iOS/macOS (Swift/SwiftUI) | **Unlicensed / All Rights Reserved** (no `LICENSE`) | Apple system frameworks only; notes selective adaptation from `SwiftOBD2` (MIT) and RE of `NDSIII Lite` / `EconTool` | Strictly reference only; zero code reuse. |
| `DriveIQDev` (`DriveIQ`) | iOS (Swift/SwiftUI) | **Unlicensed / All Rights Reserved** (no `LICENSE`) | Apple system frameworks only | Strictly reference only; zero code reuse. |
| `obdiag` (`OBDiag`) | iOS (Swift/SwiftUI) | **Unlicensed / All Rights Reserved** (no `LICENSE`) | `firebase-ios-sdk` (Apache-2.0), `purchases-ios` (MIT), NHTSA vPIC API | Strictly reference only; zero code reuse. |

**Clean-Room Mandate**: `kiviTunerOBD` will NOT copy source files, modules, or undocumented asset databases from any of the 9 repositories. Any third-party library adopted (e.g., `usb-serial-for-android` if selected for USB OTG, or pure AndroidX/JetBrains packages) must have its license evaluated, recorded in `THIRD_PARTY_NOTICES` / About screen, and checked for APK size impact.

---

## 2. Architecture, Build & Dependency Comparison

| Repository | Build / SDK | Architecture & DI | Persistence | APK Size / R8 Notes |
|---|---|---|---|---|
| `OpenOBD` | AGP 9.4.1, Kotlin 2.4.21, min 23 / target 35 | Single `:app` module, single `Session` + `StateFlow` + `Mutex` in `Elm327`, no DI/Nav library | `SharedPreferences` + temp cache CSV | **~1.6 MB release APK** by avoiding Hilt/Room/charting bloat and `dependenciesInfo { includeInApk = false }`. |
| `OBDvis` | AGP 8.7.2, Kotlin 2.0.21, min 23 / target 35 | Single `MainViewModel` (`ViewModelProvider.Factory`), no DI, no `NavHost` | GZIP custom binary `.obd-drive` + 15s crash checkpoints + `SharedPreferences` | `isMinifyEnabled = false`, `MPAndroidChart` + `androidx.car.app`. |
| `obd-scanner-android` | AGP 9.1.0, Kotlin 2.3.20, min 24 / target 36 | Clean Arch + Hilt `2.59.2` (6 modules, 35 UseCases) + Navigation Compose | DataStore Preferences `1.2.1` + in-memory ring buffers | `isMinifyEnabled = true` + strips `Log.d/v/i`, no `isShrinkResources`. |
| `Free_OBD` | AGP 8.5.2, Kotlin 2.3.0, min 24 / target 34 | Clean Arch + Koin `3.5.6` + Navigation Compose | Room `2.7.0` (`dtc`, `pid_metadata`, unused `vehicle_profiles`) | `isMinifyEnabled = true`, missing ProGuard keep rule for Gson `PidMetadataJson` (breaks in R8!). Also bundles unused `kotlin-obd-api`. |
| `AndrOBD` | AGP 9.3.1 (Groovy), Java 17, min 23 / target 37 | `:library` + `:androbd` + `:plugin`; global `static` singletons + `Handler` | `SharedPreferences` + Java `ObjectOutputStream` `.obd` | `minifyEnabled` + `shrinkResources`, but carries `achartengine`, `speedviewlib`, AppCompat. |
| `obdium` | Rust 2021 (`backend/` crate + Tauri 2 + vanilla JS) | Monolithic `OBD` struct; cleanly decoupled `McpContext` | Read-only SQLite (`4,655` DTCs, `127` Mode 22 PIDs, `1.45 GB` decompressed `vpic.sqlite`) + `requests.json` | Desktop-only; 1.45 GB vPIC DB is unsuitable for mobile bundling. |
| `OBD2_iOS` | XcodeGen + SPM (`OBDCore` + `NissanCore`) | `actor OBDCommandQueue` + `@MainActor OBDService` + transport generation UUID | `UserDefaults` JSON array rewrite every poll cycle (`O(N)`) | Clean `OBDCore` protocol-neutral package separation. |
| `DriveIQDev` | XcodeGen, Swift 6 | `actor Elm327Session` + `ObdService.shared` singleton | JSON files in Documents with `.completeFileProtection` | Broken transport ownership split between View `@State` and Service singleton. |
| `obdiag` | XcodeGen, iOS 26+ | `@MainActor @Observable AppEnvironment` + `OBDSession` + `ELM327Client` + `OBDConnection` | SwiftData/files + NHTSA vPIC API | Cleanest iOS UX and real-world parser resilience. |

**Architectural Decision for `kiviTunerOBD`**:
- Modular monolithic single `:app` Gradle Kotlin DSL project (matching Master Spec Section 5-6) with clean internal package boundaries (`core/`, `diagnostic/`, `transport/`, `data/`, `features/`, `design/`, `navigation/`).
- Manual lightweight dependency container (`AppContainer` / `ViewModelProvider.Factory`) instead of Hilt or Koin initially, keeping startup fast and APK lean (following `OpenOBD` / `OBDvis` footprint lessons and Master Spec Section 4).
- Android native SQLite API (`SQLiteOpenHelper`) with WAL mode and foreign keys behind repository interfaces (per Master Spec Section 13), avoiding Room/SQLDelight overhead.
- Compose Canvas for circular tachometer, linear progress bars, sparklines, and multi-parameter time-series charts, avoiding `MPAndroidChart` / `achartengine` / `speedviewlib` dependency weight.
- Enable `isMinifyEnabled = true` and `isShrinkResources = true` on release builds, keep `kotlin-obd-api` out completely (write our own tested ELM327 + OBD-II engine).

---

## 3. Transport & Hardware Drivers Matrix & Best Practices

None of the Android reference apps support all 4 transports (`AndrOBD` has all 4 but with severe BLE/Wi-Fi/USB bugs; `OpenOBD` only has BT Classic + BLE; `OBDvis`/`obd-scanner-android`/`Free_OBD` only have BT Classic). Combining the verified behaviors across all 9 repos yields the complete transport architecture for `kiviTunerOBD`:

### 3.1 Common Transport Contract (`ObdTransport`)
- Byte-stream interface (`Flow<ByteArray>` / `ReceiveChannel<ByteArray>`, `open()`, `write(ByteArray)`, `close()`, `capabilities`, `connectionState`).
- **Connection Generation Token** (learned from `OBD2_iOS/OBDTransport.swift`): attach a monotonic `Long` or `UUID` generation ID to every opened connection so late async callbacks from a closed socket/GATT session cannot corrupt a newer session.
- **Blocking I/O Cancellation Trap** (verified in `OBDvis/OBDSession.kt` and `Free_OBD/SppTransport.kt`): Android's `BluetoothSocket.inputStream.read()` and `socket.connect()` ignore `Thread.interrupt()` and coroutine `withTimeout`. Timeout handling MUST close the underlying socket/stream to unblock the reader thread cleanly.
- **Explicit Connection Lifecycle States** (Master Spec Section 14 + `obdium` liveness): distinguish `Disconnected`, `Connecting`, `AdapterConnected`, `AdapterInitialized`, `VehicleCommunicating`, and `Error/Reconnecting`.
- **Foreground Service Consideration**: For uninterrupted live recording when screen dims or user switches apps, prepare a `connectedDevice` foreground service on Android 14+ (a gap noted in `OBDvis` and `OpenOBD`), while also supporting `FLAG_KEEP_SCREEN_ON` on active Dashboard/Live Data views.

### 3.2 Bluetooth Classic SPP
- **Permissions** (best pattern from `obd-scanner-android/BluetoothAccess.kt` & `OBDvis/PermissionScreen.kt`):
  - Manifest: declare `BLUETOOTH` & `BLUETOOTH_ADMIN` with `android:maxSdkVersion="30"`, `ACCESS_FINE_LOCATION` (and `ACCESS_COARSE_LOCATION`) with `android:maxSdkVersion="30"`, `BLUETOOTH_SCAN` with `android:usesPermissionFlags="neverForLocation"`, and `BLUETOOTH_CONNECT`. Set `android.hardware.bluetooth` `required="false"`.
  - Runtime: NEVER request install-time `BLUETOOTH`/`BLUETOOTH_ADMIN`. Request `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` on API 31+, and `ACCESS_FINE_LOCATION` on API 23-30 only when running active Classic/BLE discovery (paired-device listing works without Location enabled). Check `LocationManagerCompat.isLocationEnabled()` on API <= 30 before discovery.
  - Receivers: register `ACTION_FOUND`, `ACTION_DISCOVERY_STARTED/FINISHED`, `ACTION_BOND_STATE_CHANGED` with `ContextCompat.registerReceiver(..., ContextCompat.RECEIVER_NOT_EXPORTED)` (`obd-scanner-android`).
- **RFCOMM Connect Sequence**:
  - Always call `adapter.cancelDiscovery()` before connecting (`OpenOBD`, `obd-scanner-android`).
  - 3-stage fallback (`OpenOBD/ClassicTransport.kt`, `Free_OBD/SppTransport.kt`):
    1. `createRfcommSocketToServiceRecord(00001101-0000-1000-8000-00805F9B34FB)` (secure SDP)
    2. `createInsecureRfcommSocketToServiceRecord(SPP_UUID)` (insecure SDP, required by many cheap ELM327 clones)
    3. Reflection fallback `createRfcommSocket(Int)` trying channel `1` (optionally `3, 5, 7, 10` per `Free_OBD`) if SDP fails.
  - Note `AndrOBD` issue `#233`: some BT stacks fail on immediate write after `connect()`; allow a small post-connect settle or clean retry on first AT write.
  - Never busy-wait with `in.available()` + `Thread.sleep(1)` or test `in.read() > 0` (breaks on `0x00` bytes in `AndrOBD/StreamHandler.java`). Use blocking `inputStream.read(buffer)` (`>= 0` check) on `Dispatchers.IO`.

### 3.3 BLE GATT
Synthesizing `OpenOBD/BleTransport.kt` + `obdiag/BLEOBDTransport.swift` + `AndrOBD/BleCommService.java` (fixing `AndrOBD`'s inverted Nordic/TIO UUIDs and missing chunking/CCCD wait):
- **Discovery**:
  - Scan with `filters = null` (`withServices: nil` lesson from `obdiag` and `OpenOBD`): many real OBD BLE dongles do not include their UART service UUID in the advertising packet.
  - Rank likely OBD adapters first using name fragments (`OBD`, `ELM`, `VEEPEAK`, `VGATE`, `ICAR`, `OBDLINK`, `MX+`, `KIWI`, `VLINK`, `V-LINK`, `KONNWEI`, `SCAN`, `AUTOPHIX`, `TOPDON`) and advertised service UUIDs, while still listing other BLE devices in a secondary section.
  - Enforce bounded scan duration (12-15s) and always stop LE scanner in `finally` / `onCleared` (avoid `Free_OBD`'s leaked `bleScanCallback`).
- **Known GATT Profile Priority Table** `(serviceUUID, notifyRxUUID, writeTxUUID)`:
  1. `0000fff0-0000-1000-8000-00805f9b34fb`: Notify `fff1`, Write `fff2` (Veepeak, Nexas, many generic BLE ELM327)
  2. `0000ffe0-0000-1000-8000-00805f9b34fb`: Notify `ffe1`, Write `ffe1` (HM-10 / CC254x clones)
  3. `000018f0-0000-1000-8000-00805f9b34fb`: Notify `2af0`, Write `2af1` (Vgate iCar Pro BLE 4.0 / VLink)
  4. `e7810a71-73ae-499d-8c15-faa9aef0c3f2`: Notify/Write `bef8d6c9-9c21-4c9e-b632-bd58c1009f9f` (ISSC / Microchip Transparent UART, OBDLink MX+ / Kiwi / Vgate)
  5. `6e400001-b5a3-f393-e0a9-e50e24dcca9e`: Notify `6e400003-...`, Write `6e400002-...` (Nordic UART Service, noting `AndrOBD` inverted `0002`/`0003`)
  6. `49535343-fe7d-4ae5-8fa9-9fafd205e455`: Notify `...1e4d...`, Write `...8841...` (Microchip IS187x Transparent UART)
  7. `0000ffe5-0000-1000-8000-00805f9b34fb` / `0000ff00-...` / Telit TIO `0000fefb-...` (Notify `00000002-...`, Write `00000001-...`, noting `AndrOBD` inverted these too)
  8. **Runtime Generic Fallback**: Exclude standard GAP/GATT/Info/Battery (`1800`, `1801`, `180A`, `180F`) and pick the first service containing both a `NOTIFY|INDICATE` characteristic and a `WRITE|WRITE_NO_RESPONSE` characteristic.
- **Connection & GATT Handshake**:
  - Connect with `autoConnect = false` and `BluetoothDevice.TRANSPORT_LE` (avoid `AndrOBD`'s API 33 `getRemoteLeDevice` crash on older Android).
  - Retry transient GATT `133` errors (2 retries with ~600ms backoff and 15s attempt timeout, per `OpenOBD`).
  - Enable notifications AND write CCCD `00002902-0000-1000-8000-00805f9b34fb` (`ENABLE_NOTIFICATION_VALUE` or `ENABLE_INDICATION_VALUE`), supporting both API 33+ and deprecated `BluetoothGattDescriptor` APIs, and **await `onDescriptorWrite` before marking transport ready** (also tolerate rare clones with no 0x2902 descriptor).
  - Implement both API 33+ `onCharacteristicChanged(gatt, char, value)` and legacy `onCharacteristicChanged(gatt, char)` (copying `value` immediately before returning).
  - Writes: inspect characteristic properties (`PROPERTY_WRITE_NO_RESPONSE` vs `PROPERTY_WRITE`), chunk payloads to 20 bytes by default (or negotiated MTU - 3 if `requestMtu` succeeds, falling back safely to 20 bytes on cheap clones), and serialize writes using `onCharacteristicWrite` + retry on busy status rather than firing back-to-back packets (`AndrOBD` bug).

### 3.4 USB OTG
- **Chips & VID/PIDs** (from `AndrOBD/device_filter.xml`):
  - FTDI (`0x0403`: FT232R `0x6001`, FT2232H `0x6010`, FT4232H `0x6011`, FT232H `0x6014`, FT231X `0x6015`)
  - Silicon Labs CP210x (`0x10C4`: CP2102 `0xEA60`, CP2105 `0xEA70`, CP2108 `0xEA71`, CP2110 `0xEA80`)
  - Qinheng CH34x (`0x1A86`: CH341A `0x5523`, CH340 `0x7523`)
  - Prolific PL2303 (`0x067B`: `0x2303`)
  - CDC-ACM (`0x2341`, `0x16C0`, `0x0483`, `0x03EB`, `0x1EAF`, `0x0D28`, plus OBDLink EX / STN2120 FTDI/CDC chips)
- **Driver & Permissions**:
  - Either `usb-serial-for-android` (evaluate LGPL-2.1/MIT license) or a small native Android `UsbManager` + `UsbDeviceConnection` CDC/FTDI/CH340/CP210x driver.
  - Fix `AndrOBD`'s permission bug: register a `PendingIntent` (`FLAG_IMMUTABLE` on API 31+ / explicit receiver with `RECEIVER_NOT_EXPORTED`) and await the `ACTION_USB_PERMISSION` broadcast result instead of checking `hasPermission` synchronously.
  - Configure `8N1`, `DTR = true`, `RTS = true`.
  - **Auto-Baud Probing** (from `obdium/probe_serial_port`): probe `[38400, 115200, 500000, 9600, 57600, 230400]` using `ATI\r` (never `ATZ`, which resets slowly and drops input). Validate reply contains `"ELM"`/`"STN"` or strictly printable ASCII ending in `'>'` to reject wrong-baud binary noise.

### 3.5 Wi-Fi TCP
- **Defaults**: Host `192.168.0.10`, Port `35000` (with editable host/port for custom adapters like `192.168.0.10:35000` or `192.168.4.1:35000`).
- **Android Wi-Fi-Without-Internet Routing Trap** (missed by `AndrOBD`, solved on iOS by `OBD2_iOS`/`DriveIQDev` via `requiredInterfaceType = .wifi`):
  - When a phone connects to a Wi-Fi ELM327 AP that has no internet access, Android routes normal `Socket()` traffic over cellular LTE/5G instead of Wi-Fi, causing `192.168.0.10:35000` to fail or time out.
  - **Solution**: Query `ConnectivityManager` for an active `TRANSPORT_WIFI` `Network` (without requiring `NET_CAPABILITY_INTERNET` or `NET_CAPABILITY_VALIDATED`) and open the TCP socket via `wifiNetwork.socketFactory.createSocket()`, with `connect(endpoint, connectTimeoutMs)`, `soTimeout`, and `tcpNoDelay = true`.

---

## 4. ELM327 Engine, AT Initialization & Clone Compatibility

### 4.1 Recommended Command Queue & Synchronization
Combining `OpenOBD/Elm327.kt` + `obdiag/ELM327Client.swift` + `OBD2_iOS/OBDCommandQueue.swift`:
- **Single-Actor Half-Duplex Queue**: Exactly one command in flight at a time via a `Mutex` or single-consumer priority `Channel`:
  - **High-priority lane**: User-triggered diagnostics (`03`, `07`, `0A`, `04`, `02`, `05`, `06`, `09`), protocol changes, terminal commands.
  - **Low-priority lane**: Live telemetry polling sweeps.
  - **Nestable Polling Suspend** (from `obdiag`): reference-counted `suspendPolling()` / `resumePolling()` so multi-step diagnostic flows (`clearDTCs` -> settle -> `refreshDTCs` -> `readReadiness`) never race with polling or accidentally leave polling stopped.
- **Buffer Drain & Echo/Prompt Framing**:
  - Drain stale bytes before sending `<COMMAND>\r` (US-ASCII).
  - Read until `'>'` prompt, ignoring `0x00` NUL bytes.
  - On timeout, send `"\r"` and wait up to ~1.5-2s for `STOPPED\r\r>` (`OpenOBD/ElmLinkTest` & `obdiag/resync()`) so the adapter does not swallow the next command; if still unresponsive, fail and transition/disconnect safely so late replies cannot corrupt the next command (`OBD2_iOS`).

### 4.2 Optimal AT Initialization Sequence
Fixing order bugs found in `DriveIQDev` and `obdiag` (which sent `ATDP` before `0100`) and missing commands in `obd-scanner-android` (`ATZ` + `ATE0` only):
1. `ATZ` (4-5s timeout; ignore timeout if slow clone resets silently, optionally 200ms post-delay)
2. `ATE0` (echo off; validate `"OK"`, still strip echo defensively for clones that ignore `ATE0`)
3. `ATL0` (linefeeds off)
4. `ATS1` (**spaces ON**: makes CAN 11-bit, CAN 29-bit, and legacy hex tokenization unambiguous, per `OpenOBD` & `obdium`)
5. `ATH1` (**headers ON**: kept ON permanently so multi-ECU & ISO-TP frames never lose ECU source IDs)
6. `ATAT1` (adaptive timing auto-1; non-fatal if clone returns `?`, with optional software timeout fallback)
7. `ATSP0` (auto-protocol, or user-selected `ATSP1`..`ATSPC` / `ATTPx`)
8. **Adapter Identification (optional/non-fatal)**: `ATI` (firmware string), `AT@1` (device description), `STDI` (if STN/OBDLink), `ATRV` (OBD pin-16 voltage)
9. **Vehicle Bus Probe**: `0100` (12-15s timeout to allow `SEARCHING...` and K-line `BUS INIT`)
   - If `0100` fails, check `ATRV` (`< 9.0V` indicates unseated adapter or blown OBD fuse vs `>= 9.0V` indicates ignition OFF or manual protocol needed, per `obdium` & `Free_OBD`).
   - Optionally fall back to stepping `ATTP1`..`ATTP9` (`OpenOBD/scanProtocols`) when user requests manual protocol scan.
10. **Protocol Detection AFTER `0100`**: `ATDPN` (strip leading `'A'` to get negotiated protocol `1..C` -> classify `CAN11`, `CAN29`, `LEGACY`) and `ATDP` (human-readable name).

### 4.3 Error Classification & Clone Quirks
- Distinguish cleanly in a sealed hierarchy (`ObdResult<T>`):
  - `TransportError` (socket closed, BLE disconnected, USB detached, unrecoverable read timeout)
  - `AdapterError` (`CAN ERROR`, `BUS INIT: ...ERROR`, `BUS BUSY`, `BUS ERROR`, `FB ERROR`, `BUFFER FULL`, `DATA ERROR`, `RX ERROR`, `STOPPED`, `LV RESET`, `ACT ALERT`, `?`)
  - `VehicleNoResponse` (`NO DATA`, `UNABLE TO CONNECT`, `NABLETO` truncated clone string)
  - `UdsNegativeResponse(ecuId, serviceId, nrc)` (`7F <sid> <nrc>`: ONLY when `0x7F` is the first payload byte of the frame and matches the requested service, avoiding `Free_OBD`'s sliding-window false positive!)
  - `ParseError` (malformed hex, truncated frame, CF sequence mismatch; never panic/crash like `obdium`)
- **Clone Verification & Quirks**:
  - Adopt `OpenOBD/AdapterCheck` concept: probe read-only/volatile AT commands + a bogus command (`ATQQ`) to detect fake `v1.5`/`v2.1` clones that return `OK` to everything, and display genuine capability diagnostics in Settings.
  - Tolerate verbose `+CONNECTING<<...` BT clone banners (`AndrOBD#61`), truncated `"NABLETO"` (`AndrOBD`), trailing padding bytes (`AA`, `55`, `CC`, `00`), and Yuming `AT+VERSION` `crypt:` detection note (`Free_OBD/AT+SETCRYPT.md`, handled transparently if documented/needed).

---

## 5. OBD-II Protocol, ISO-TP, Multi-ECU & Modes 01–0A

### 5.1 Unified Per-ECU Wire Parser & ISO-TP Reassembler
Synthesizing `obdium/reassemble_iso_tp` + `OpenOBD/parseFrames` + `obdiag/DTCCodec` + `obdiag/VINParser` (and fixing all gaps):
- **Single Unified Parser** across all modes (no separate brittle Mode 01 vs Mode 09 parsers like `obdium` or `OBD2_iOS`).
- Parse line-by-line (never global `replace(ecuId, "")`):
  - **`CAN11` (`ATH1` + `ATS1`)**: 3-hex-char header token (`7E8`, `7E9`, `7EA`, ...) followed by byte tokens.
  - **`CAN29` (`ATH1` + `ATS1`)**: 4 byte tokens starting with `18 DA` (e.g., `18 DA F1 10`) -> ECU ID = `18DAF110` (target `F1`, sender `10`).
  - **`LEGACY` (J1850 PWM/VPW, ISO 9141-2, KWP2000)**: 3-byte header (`41 6B <ecu>`, `48 6B <ecu>`, `8x F1 <ecu>`), sender ECU = `tokens[2]`, trailing 1-byte checksum validated/stripped.
  - **Headerless Fallback** (if clone ignores `ATH1`): handles `014` length line + `0:`..`F:` numbered CAN frames (both spaced and compact `0:490201...` per `obdiag`), plus bare single lines.
- **ISO 15765-2 PCI Reassembly per ECU**:
  - `0N`: Single Frame, length `N = pci and 0x0F`, slice `1 ..< 1 + N`.
  - `1N LL`: First Frame, 12-bit `totalLen = ((pci and 0x0F) shl 8) or data[1]`, start per-ECU buffer.
  - `2S`: Consecutive Frame, **validate sequence nibble `S = pci and 0x0F`** matches `(expectedSeq) and 0x0F` (start at `1`, wrapping `1..15, 0..15`), append bytes, trim final assembled payload to `totalLen` (eliminating `00`/`AA`/`55`/`CC` CAN padding).
  - Preserve `EcuMessage(ecuId: String, payload: ByteArray, framing: Framing, timestampMs: Long)` so every PID, DTC, VIN, CALID, and CVN keeps its ECU provenance.

### 5.2 Supported Modes (Initial Scope: 01, 02, 03, 04, 05, 06, 07, 09, 0A; Mode 08 Excluded)
- **Mode 01 (Current Data)**:
  - Discover supported PIDs per ECU via `0100`, `0120`, `0140`, `0160`, `0180`, `01A0`, `01C0` (continue while bit 0 `0x00000001` is set; merge across all responding ECUs; fall back to probing core PIDs individually only if pre-CAN ECU returns `NO DATA` on `0100` per `obdiag`).
  - Include verified SAE J1979 decoders for all required PIDs (`010C` RPM, `010D` Speed, `0105` ECT, `010F` IAT, `010B` MAP, `0110` MAF, `0111` TPS, `0106`–`0109` STFT/LTFT, `0104` Load, `0142` Control Module Voltage, plus `ATRV` Adapter Pin-16 Voltage kept distinct from `0142`).
  - **Readiness (`0101` & `0141`)**: Decode in a **single** query (`obdium` did 4 queries; `DriveIQDev` & `obdiag` read the wrong byte/inverted bits):
    - Byte A: bit 7 = MIL ON, bits 0–6 = DTC count.
    - Byte B: bit 3 (`0x08`) = `isCompressionIgnition` (diesel vs spark); bits 0–2 = continuous monitor supported (`0=misfire, 1=fuel, 2=components`); bits 4–6 = continuous monitor **incomplete** (`0=complete, 1=incomplete`).
    - Bytes C & D: non-continuous monitor supported (Byte C) & incomplete (Byte D), dynamically selecting spark vs diesel monitor names (`OpenOBD/Monitors.kt`).
- **Mode 02 (Freeze Frame)**:
  - Query `020200` first to read Freeze Frame DTC; if `0000` or `NO DATA`, report no freeze frame stored.
  - Discover supported FF PIDs via `020000` / `022000` / `024000` (fixing `AndrOBD`'s frame-offset overwrite bug), poll supported FF PIDs for frame `00` (and allow frame selection if >0), reuse Mode 01 formulas after stripping echoed `[0x42, pid, frame]`.
- **Modes 03, 07, 0A (DTCs) & Mode 04 (Clear DTCs)**:
  - Always query `03`, `07`, `0A` across **all ECUs** without gating on `0101` DTC count (`obdium` rule: TCM `7E9` codes are often omitted from ECM `7E8` `0101` count).
  - Handle CAN NODI DTC count byte carefully (`obdiag/DTCCodec.nodiCount` + `OpenOBD`'s protocol-family check: CAN `43 <count> ...` vs Legacy `43 <dtc1> ...`), skip `0x0000` padding, retain `ecuId`, `status` (`STORED`/`PENDING`/`PERMANENT`), and timestamp.
  - Provide built-in offline SAE J2012 subsystem/prefix structural classifier + clean, permissively sourced standard DTC descriptions (without copying `Free_OBD`'s undocumented `dtc_codes.db` or `AndrOBD`/`obdium`'s GPL databases).
  - **Clear DTC (`04`)**: Require explicit confirmation explaining readiness monitor reset + permanent code persistence (`DriveIQDev`/`obdiag`/Master Spec). Verify positive response `0x44` (or per-ECU `0x44`) and classify `7F 04 22` ("turn ignition ON with engine OFF"). Never silently auto-retry `04` on timeout (`OBD2_iOS`).
- **Mode 05 (O2 Sensor Monitoring: Legacy / Non-CAN)**:
  - Notice none of the 9 repos properly implemented Mode 05! Implement per SAE J1979 for non-CAN protocols (`050100` supported TIDs or standard TIDs `01`–`0A`, `05<TID><O2Sensor>`), and show cleanly as unavailable/not supported on ISO 15765-4 CAN vehicles (which moved O2 tests to Mode 06 MIDs `01`–`0C`).
- **Mode 06 (On-Board Monitor Tests)**:
  - Implement per `OpenOBD/Monitors.kt` for CAN: discover supported MIDs (`0600`, `0620`, ...), parse 9-byte test records `(MID, TID, UAS, val, min, max)`, decode SAE J1979 UAS unit/scaling table (including signed UAS `>= 0x80`), evaluate pass/fail (`value in min..max`). Show unavailable gracefully if ECU returns `NO DATA` / `7F 06 11`.
- **Mode 09 (Vehicle Information)**:
  - Discover supported InfoTypes (`0900`), read VIN (`0902`), Calibration ID (`0904`, 16-char ASCII records), CVN (`0906`, 4-byte hex records), ECU Name (`090A`, 20-char ASCII) across all responding ECUs, using `obdiag`'s multi-shape VIN normalization (validate 17 chars, no `I`/`O`/`Q`, optional ISO 3779 check digit).

---

## 6. Polling, Storage, Export & Performance

- **Smart Priority + Visibility Polling**:
  - Combine `OBDvis`'s priority-weighted age scoring (`(now - lastPolledAt) * weight`) with `AndrOBD`'s visible-subset filtering (`fixedPids` for active screen) and `obdiag`'s 3-strike unsupported-PID drop.
  - Support **optional CAN Multi-PID Batching** (up to 6 PIDs per `01 XX YY ...` request on ISO 15765-4 CAN when adapter/ECU accepts it, with automatic fallback to single-PID polling if ECU returns `7F 01 12`/`13` or `?`), potentially multiplying live refresh rates 3x–6x!
  - Zero artificial `delay(100)` padding per command (`Free_OBD` bug).
  - Keep raw `Double` precision in domain/storage (`obdium` `stats.rs` rounded prematurely!).
- **Freshness / Stale-Data Gating** (from `OBDvis/SampleStore`):
  - Track per-PID `timestampMs` and `maxAgeMs` by tier (e.g., 2s fast, 10s medium, 30s slow) so disconnected or stalled sensors transition cleanly to `Stale` rather than freezing misleading live numbers.
- **SQLite Storage, Bounded Buffers & Export**:
  - Use Android native `SQLiteOpenHelper` with `PRAGMA foreign_keys=ON` and `enableWriteAheadLogging()`, indexed `session_id` + `timestamp`, prepared statements, and batched inserts (e.g., flush telemetry samples every ~500ms-1s or N rows in a single transaction instead of `Free_OBD`'s `runBlocking` per sample or `OBD2_iOS`'s `UserDefaults` full-array rewrite).
  - Keep live UI chart buffers bounded (e.g., rolling window ring buffer) and avoid allocating new `Map`/`List` snapshots at 50 Hz in ViewModels (`OBDvis` pitfall).
  - Implement true **timestamp-aligned CSV export** via SAF `CreateDocument("text/csv")` (avoiding `AndrOBD`'s column-shift bug and `OBDvis`'s 600-entry truncation bug by streaming directly from the SQLite session log!).
  - Support **Session Recording & Playback** directly from SQLite `live_data_logs` + `diagnostic_sessions`.

---

## 7. Catalog of Verified Bugs & Anti-Patterns to Avoid

These concrete bugs were observed directly in the reference codebases and must be avoided by design and unit tests in `kiviTunerOBD`:

1. **Wrong `0101` Readiness Byte & Inverted Bits** (`obdium` reads Byte A; `DriveIQDev` & `obdiag` read Byte C / invert completeness bits & check bit 7 `0x80` instead of bit 3 `0x08` for diesel; `AndrOBD` omits diesel monitor names).
2. **`obdium` Diesel `unreachable!()` Panic** (`pid/engine.rs:301`: `b & 0x08` equals `8`, not `1`).
3. **Unit & Formula Bugs** (`obdium`: `km->ft` `* 83281`, `°F->°C` `* 1.8`, oil temp querying `0167` coolant, `019D` fuel rate reading 1 byte; `AndrOBD` & `obdium`: `0132` EVAP pressure missing signed two's complement; `AndrOBD`: `014D/4E` minutes treated as seconds, `0161/62/64` torque using `/128` instead of `-125`).
4. **CAN DTC NODI 1-Byte Shift** (`OBD2_iOS`, `DriveIQDev`, `Free_OBD` non-CAN): mis-decoding `43 01 04 56` as `P0104` instead of `P0456`, or eating the first DTC byte on K-line/J1850.
5. **Naive Hex/Substring Parsing** (`AndrOBD` global `replace(ecuName, "")`, `OBDvis` `indexOf("43")` matching DTC payload bytes, `Free_OBD` sliding `0x7F` NRC check matching normal sensor data `0x7F`, `Free_OBD` `findPciToken` matching `'18'` in 29-bit CAN ID `18 DA F1 10`).
6. **BLE GATT Bugs** (`AndrOBD` inverted Nordic `0002`/`0003` & Telit `0001`/`0002`, no 20B chunking, `getRemoteLeDevice` API 33 crash; `DriveIQDev` `BleTransport()` new-instance bug leaving `activePeripheral == nil`; `Free_OBD` stub throwing `UnsupportedOperationException` & leaking BLE scan; `OBD2_iOS` hardcoding `.withResponse` on `.withoutResponse` characteristics & uncancelled timeout timer).
7. **Timeout / Socket Blocking Bugs** (`AndrOBD` has zero host timeout; `Free_OBD` / `OBDvis` wrap blocking `InputStream.read()` in `withTimeout` without closing socket; `DriveIQDev` drops continuation while bytes remain in flight).
8. **Broken Mode 02 Frame Offset** (`AndrOBD` overwrites chars `2..3` with PID, forcing frame `00` silently).
9. **Wrong AT Init Order** (`DriveIQDev` & `obdiag` query `ATDP`/`ATDPN` before `0100`; `obd-scanner-android` sends only `ATZ`+`ATE0`).
10. **Premature Value Rounding & Hot-Path Blocking** (`obdium` rounds floats in polling layer; `Free_OBD` runs `runBlocking` Room queries per PID + 250ms artificial sleeps; `OBD2_iOS` JSON-encodes entire sample array into `UserDefaults` on every poll).
11. **Broken CSV Export** (`AndrOBD` skips delimiters on mismatched timestamps shifting columns; `OBDvis` exports only trailing 600 samples).
12. **Dead Code & R8 Pitfalls** (`Free_OBD` ships unused `kotlin-obd-api`, unguarded Gson model in R8, `<activity>` `configChanges` placed on `<application>`, NUL bytes in source strings).

---

## 8. Testing & Deterministic ELM327 Simulator Strategy

Combining `obdium/dtc_rigorous_tests.rs` + `OpenOBD/DemoTransport.kt` + `obdiag/check-parsers.sh` + `OBD2_iOS/LoopbackELM`:
- **Byte-Stream `SimulatedElmTransport`** (implementing `ObdTransport`, tested in JVM unit tests without hardware or Android framework):
  - Speaks real AT commands (`ATZ`, `ATE0/1`, `ATL0/1`, `ATS0/1`, `ATH0/1`, `ATAT0/1/2`, `ATSPx`/`ATTPx`, `ATDP`/`ATDPN`, `ATI`, `AT@1`, `ATRV`, `ATD`).
  - Simulates multi-ECU CAN 11-bit (`7E8` ECM + `7E9` TCM), CAN 29-bit (`18DAF110`), and legacy KWP/ISO9141 headers.
  - Fault injection profiles: `NO DATA`, `BUS INIT: ...ERROR`, `SEARCHING...`, `STOPPED`, `BUFFER FULL`, `CAN ERROR`, `<DATA ERROR`, `?`, clone ignoring `ATE0`/`ATAL`, missing `>` prompt (testing `\r` resync), byte-by-byte / 20-byte BLE chunk dripping, injected read timeouts, and sudden link drop.
- **Exhaustive & Property-Based Unit Tests**:
  - All 65,536 `(a, b)` J2012 2-byte DTC encodings verified against independent nibble math (`obdium` pattern).
  - Seeded multi-format ISO-TP fuzzing (interleaved ECUs, >15 consecutive frames rollover, CF sequence error detection, padding variants `00`/`AA`/`55`/`CC`, random truncation & error token injection asserting zero panics/exceptions).
  - Real-world fixture files under `fixtures/` (`elm327/`, `obd_responses/`, `pid/`, `dtc/`).
  - Full unit test coverage for every PID formula, `0101` spark & diesel readiness, Mode 02/03/04/05/06/07/09/0A decoders, transport state transitions, and SQLite repositories.

---

## 9. Local Build Environment Requirements

- **JDK**: JDK 17 or 21 (`jvmTarget = JVM_17`)
- **Android SDK**: Platforms `android-35` (Build Tools `34.0.0` / `35.0.0`) with accepted Android SDK licenses.
- Note: Set `ANDROID_HOME` (or configure `sdk.dir` in `local.properties`, which is gitignored) before invoking `./scripts/development/verify_local.sh` or `./gradlew`.
