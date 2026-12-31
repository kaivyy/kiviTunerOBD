# Changelog

## [0.2.10] - 2026-12-31 (Safe Single-PID Default, Crash-Proof Opt-In CAN Multi-PID & Reconnect Cleanup)

### Changed
- **Safe single-PID default (`ConnectionState`, `UserPreferencesStore`, `SettingsScreen`, `HowToUseScreen`)**: Changed `UserPreferences.multiPidBatchingEnabled` default to `false` (opt-in under `Settings -> Live Polling Rate`) for universal compatibility across all vehicles and ELM327 adapters, and updated bilingual Settings and Troubleshooting descriptions.

### Fixed
- **Opt-in CAN multi-PID fallback & recovery hardening (`LivePollingEngine`)**:
  - Removed `ATWS`/`ATPC` recovery calls when a multi-PID batch returns `AdapterError` (latches off + `80 ms` settle + immediate single-PID fallback via `pollSingleAndAccount`).
  - Added `onMultiPidRejected` invoked before `onLinkLost` on multi-PID `TransportFailure` and unresynced `Timeout`.
  - Hardened `recoverAdapterWarmStart()` (`350 ms` settle and tolerant of clones returning `?` to `ATWS`), and broadened `restoreProtocolSelection()` `ATDPN` fallback to accept auto-prefixed codes (`A6` matching `ISO_15765_4_CAN_11BIT_500K`).
- **Reconnect-persisted rejection & lifecycle cleanup (`AppContainer`, `ConnectionCoordinator`)**:
  - Persisted `multiPidRejectedTarget` across automatic reconnects for the active adapter target (resetting on manual connect, disconnect, or user re-enable).
  - Replaced `collectLatest` with sequential `collect`, managed `discoveryJob`, and `activeSession === session` guards so `stopPollingAndReset()` is never cancelled mid-transition.
  - Added `ConnectionCoordinator.refreshCommandTraces()` before automatic reconnects so `Recent Command Trace` retains failing commands.

### Verified
- Expanded `LivePollingEngineTest` (+2 new tests, `206` total across `37` suites) covering `multiPidBatchingEnabled == false` default, multi-PID `AdapterError` (`?`, `DATA ERROR`, `BUFFER FULL`, `CAN ERROR`) without `ATWS`/`ATPC`, `onMultiPidRejected` ordering before `onLinkLost` on `TransportFailure` / unresynced `Timeout`, and single-PID `BUS ERROR` / `DATA ERROR` recovery with `ATDPN = A6` and `?` on `ATWS`.
- Local Gradle verification passed with `37` test suites (`206` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 12`, `versionName = "0.2.10"`).

## [0.2.9] - 2026-12-27 (Universal CAN Multi-PID Fallback & Latch, CAN Framing Broadening, Discovery Link-Loss Guard & Honest Connection Banner)

### Fixed
- **CAN multi-PID fallback, per-session latch & single-ECU `ATST` timing (`LivePollingEngine`)**:
  - Added per-session `multiPidRejectedByVehicle` latch preserved across `UserPreferences` emissions in `updatePollingConfig()`.
  - Triggered immediate single-PID fallback (`pollSingleAndAccount`) when a multi-PID batch returns `AdapterError` (handling fatal `handleTransientAdapterError()` return values cleanly), `NoData`, undecoded/partial replies, or a resynced `Timeout`.
  - Removed aggressive `ATST18` tuning on CAN (leaving native `ATAT1` active while keeping `ATST28` only on single-ECU `LEGACY`/`UNKNOWN`), and fixed `ATST28 -> ATST62` revert on consecutive misses including unread advertised PIDs.
- **Zero-padded 11-bit CAN IDs & headed colon-indexed multi-frame parsing (`IsoTpReassembler`, `ElmResponseNormalizer`)**:
  - Normalized zero-padded 4-digit 11-bit CAN IDs (`07E8 ...`) to `7E8` and added per-ECU headed colon-indexed CAN multi-frame (`7E8 0:...`, `7E8 1:...`, optional `7E8 008` length line) reassembly while keeping `<DATA ERROR` classified strictly as `AdapterError`.
- **`ATDP` description fallback, continuation-only `0100` bitmap & discovery link-loss propagation (`ObdProtocol`, `Elm327Initializer`, `PidDiscoveryService`)**:
  - Added `ObdProtocol.fromAtdpDescription()` fallback when `ATDPN` returns `?` (keeping `fromAtdpn()` unchanged).
  - Merged probed core Mode `01` PIDs when `0100` returns a continuation-only `{0x20}` bitmap (preserving `0x20` so `0120` is still queried).
  - Propagated `linkLostReason` out of `PidDiscoveryService.discoverMode01()` and added `PidDiscoveryService.probeCorePids()` for empty Mode `01` discovery results.
- **Reconnect cleanup, CAN timeout headroom, reconnect-storm ceiling & transitional banners (`AppContainer`, `ConnectionCoordinator`, `MetricCards`)**:
  - Stopped active polling and cleared stale telemetry immediately when entering `ConnectionState.Connecting`.
  - Raised CAN `enginePollTimeoutMs` from `1,500 ms` to `2,500 ms`, handled discovery `linkLostReason`, and invoked `probeCorePids()` when Mode `01` discovery yields zero pollable sensor PIDs.
  - Added a rapid-reconnect storm guard in `ConnectionCoordinator` (`>3` rapid drops within `30s` transitions to `ConnectionState.Error`).
  - Updated `ConnectionStatusBanner` to show honest transitional status text and `View Connection` / `Lihat Koneksi` for `Connecting`, `AdapterConnected`, and `AdapterInitialized`.

### Verified
- Added 8 JVM regression tests across `LivePollingEngineTest`, `IsoTpReassemblerTest`, `PidDiscoveryServiceTest`, `Elm327SessionAndSimulatorTest`, and `ConnectionCoordinatorTest`.
- Local Gradle verification passed with `37` test suites (`204` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 11`, `versionName = "0.2.9"`).

## [0.2.8] - 2026-12-24 (Physical-Header K-Line & CAN UDS DTC Fallbacks, ISO 14230-3 Mode 13/17/18 Expansion & Legacy Frame Parsing)

### Fixed
- **Physical-header K-Line & CAN UDS DTC fallbacks (`AppContainer`, `DiagnosticService`)**:
  - Passed `protocol` and `respondingEcus` into `DiagnosticService` so header-switching fallbacks know both the active ECU addresses and the default functional header to restore.
  - Added physical-header K-Line DTC fallback (`ATSH81<ecu>F1` and 4-byte `ATSH80<ecu>F1` from functional `C133F1`/`8133F1`/`686AF1`/default headers, plus 3-byte <-> 4-byte twin retry on physical Suzuki/JOBD headers) with `NonCancellable` `restoreDefaultElmHeader` support for `ATSHC133F1`, `ATSH686AF1`, and `ATSH616AF1`.
  - Enabled read-only KWP DTC fallback on `OBD2_AUTO` K-Line sessions even when `0101` reports `MIL OFF / 0`.
  - Added physical ECM CAN UDS `19 02` fallback (`7DF` -> `ATSH7E0` / 29-bit `ATCP18` + `ATSHDAxxF1`) and broader status mask retries (`19020F`, plus `19022F`/`1902FF` when MIL is active) with `NonCancellable` header restore.
- **ISO 14230-3 Mode `13`/`17`/`18` expansion & legacy frame parsing (`DiagnosticService`, `JobdMode21Engine`, `IsoTpReassembler`)**:
  - Expanded KWP DTC commands with `13FF00`, `130000`, `13FFFF`, `1801FF00`, `1800FFFF`, `1801FFFF`, and Service `0x17` (`17FF00` -> positive SID `0x57`), keeping fast-skip on NRC `0x11` or once `13` confirms.
  - Added `IsoTpReassembler` support for checksum-verified length-less 3-byte KWP2000 `80`/`C0` headers, 1-byte no-address KWP replies (`01 53 54`), and clone checksum-omitted ISO 9141-2 / J1850 3-byte frames (`4..10` bytes, while continuing to reject corrupted 11-byte frames).

### Verified
- Added 4 JVM regression tests across `DiagnosticServiceTest`, `SuzukiAndKlineCompatibilityTest`, and `IsoTpReassemblerTest` covering physical K-Line `ATSH8110F1` (`13FF00`/`17FF00`) and CAN `ATSH7E0` (`19020F`) fallbacks with `MIL OFF`, Suzuki 4-byte `ATSH8012F1` twin retry for Mode `18`, and length-less KWP `80` / 1-byte no-address / checksum-less ISO 9141-2 parsing.
- Local Gradle verification passed with `37` test suites (`196` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 10`, `versionName = "0.2.8"`).

## [0.2.7] - 2026-12-23 (K-Line DTC Fallbacks, Multi-Line/2-Byte KWP Decoding & Suzuki Pin 7 Fast-Skip / 4-Byte Header Upgrade)

### Fixed
- **Universal K-Line DTC scanning for `OBD2_AUTO`, ISO 9141-2 & JOBD ECUs (`AppContainer`, `DiagnosticService`, `DtcDecoder`, `JobdMode21Engine`, `IsoTpReassembler`)**:
  - Enabled `supportsKwpServices` in `AppContainer.launchDiagnostic` for `LEGACY`, `UNKNOWN` (ELM327 clones returning `ATDPN = AUTO`), `JOBD_JAPAN`, and `RAW_KLINE_DIRECT` sessions, and forwarded `customInitCommands` into `DiagnosticService`.
  - Allowed read-only KWP DTC fallbacks (`13`, `1300`, `1800FF00`, `1802FF00`, `18000000`, `18020000`, `1802FFFF`, skipping redundant commands immediately on NRC `0x11`) on `OBD2_AUTO` K-Line sessions when Mode `03` fails (`NO DATA` / `7F 03 11`) or returns empty while `0101` is unavailable (`milOn == null`) or MIL is active, plus Mode `07` pending-only fallback when Mode `03` and KWP `13`/`18` return `NO DATA`.
  - Enabled `14FF00` (and `140000` strictly on explicit NRC `0x31`) clear fallback on `LEGACY` sessions when Mode `04` is explicitly rejected (`7F 04 11/12` or `?`).
  - Added per-ECU multi-line validation and decoding for split K-Line `LEGACY_HEADER` Mode `03`/`07`/`0A` (`DtcDecoder.hasCompleteMultiFrameGroup`), split KWP Mode `13` (`53`) & Mode `18` (`58`), and older Denso K-Line 2-byte status-less `58 <count> <hi> <lo>` frames while keeping CAN ISO-TP truncation checks strict.
  - Lowered clone checksum-omitted KWP2000 payload minimum length in `IsoTpReassembler` from `2` to `1` byte so valid 1-byte replies (`81 F1 13 53`, `80 F1 10 01 44`, `81 F1 11 7E`) decode cleanly.
- **Suzuki Pin 7 KWP2000 initialization speed, 4-byte header upgrade & 5-baud reachability (`Elm327Initializer`)**:
  - Issued `ATPC` right before `ATFI` and fast-skipped dead KWP candidates immediately on explicit `BUS INIT: ERROR`, `UNABLE TO CONNECT`, or `FB ERROR` (without breaking `?` or `NO DATA` clone/scripted behavior), capping per-candidate probe timeout to `<= 6,000 ms` so scans reliably reach 5-baud `ATSP4` and `ATSP3` well within the connection timeout.
  - Added automatic 4-byte KWP2000 length-header upgrade (`ATSH80xxF1` after `ATFI` on `ATSH81xxF1`) when `2101`/`2100` return empty without an NRC, restoring `ATSH81xxF1` on miss.
  - Expanded Suzuki K-Line fallback candidates with `ATSP5` `ATSH8101F1` and `ATSP4` 5-baud `ATIIA12` (`8112F1`) and `ATIIA10` (`8110F1`).

### Verified
- Added 6 JVM regression tests in `DiagnosticServiceTest` and `SuzukiAndKlineCompatibilityTest` covering `OBD2_AUTO` K-Line `1300`/`18000000`/Mode `07` fallbacks, multi-line & 2-byte status-less `58`, multi-line `LEGACY_HEADER` Mode `03`, 1-byte checksum-less clone KWP replies, fast-skip on `BUS INIT: ERROR` reaching 5-baud `ATIIA12`, and `ATSH8012F1`/`ATSH8001F1` 4-byte header upgrades.
- Local Gradle verification passed with `37` test suites (`192` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 9`, `versionName = "0.2.7"`).

## [0.2.6] - 2026-12-23 (FTDI Raw K-Line Live Data Fix, Full PID Discovery & GM ALDL Echo Protection)

### Fixed
- **Direct USB K-Line (`RAW_KLINE_DIRECT`) Live Data deadlock & PID discovery (`VehicleProtocolProfile`, `AppContainer`, `LivePollingEngine`)**:
  - Enabled `supportsMode01Fallback = true` on `RAW_KLINE_DIRECT` so `AppContainer.startDiscoveryAndPolling()` runs `PidDiscoveryService.discoverMode01` across `0100`/`0120`/`0140` (retaining real Honda PGM-FI & ISO-14230 PIDs including `0x0B` MAP, `0x0E` timing, and `0x42` battery voltage without injecting unsupported `0x0D`) and `LivePollingEngine` executes Mode `01` polling instead of skipping both branches after connecting.
  - Prevented injecting the 5 fallback Mode `01` PIDs in `AppContainer` when `RAW_KLINE_DIRECT` is running in Mode `21` fallback mode (`initReport.jobdSupportedPids` non-empty).
  - Scoped `pollExtended` on `RAW_KLINE_DIRECT` strictly to `usesRawKlineMode21 && mode01Candidates.isEmpty()`, and enabled `3E` TesterPresent keepalive (including during `PollingScope.PAUSED`) when `RAW_KLINE_DIRECT` runs in Mode `21`.
- **GM ALDL half-duplex echo false-connect & bridge resilience (`GmAldlProtocol`, `RawSerialProtocolBridge`)**:
  - Updated `GmAldlProtocol.stripEchoAndExtractFrame` and `RawSerialProtocolBridge.handleAldlCommand` to reject frames identical to `sentRequest` (and enforce `minReplySize = 8` for standard Opel Blazer Mode 1 frames / `5` for custom `.adx`) so half-duplex TX echoes preceded by bus chatter bytes cannot trigger false connects or blank Live Data.
  - Stored `isoPhysicalAddress` from ISO-14230 `StartCommunication` replies so enhanced KWP services (`21`/`13`/`18`/`14`) target the ECU physical address even after functional `0x33` wakeup, and increased `RawSerialProtocolBridge` incoming channel capacity from `1` to `16` to prevent drops during timeout resync.

### Verified
- Added 4 end-to-end `LivePollingEngine` FTDI regression tests in `MultiVehicleProtocolTest` (Honda PGM-FI `0100`/`0120`/`0140` + live streaming, ISO-14230 Mode `01` live streaming, functional `0x33` -> physical Mode `21` + `3E` paused keepalive, and GM ALDL chatter+echo rejection + live Mode 1 streaming).
- Local Gradle verification passed with `37` test suites (`186` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 8`, `versionName = "0.2.6"`).

## [0.2.5] - 2026-12-16 (DTC Scan Reliability, ATST Diagnostic Restore, KWP/UDS Fallbacks & Adapter Guide)

### Fixed
- **Baseline `ATST` restoration during suspended diagnostics (`Elm327Session`, `LivePollingEngine`)**: Tracks the active fast-polling `ATST` override (`ATST28`/`ATST18` paired with baseline `ATST62`/`ATST32`), automatically restores baseline `ATST` on top-level `withPollingSuspended` entry so Mode `03`/`07`/`0A`/KWP/UDS DTC queries do not prematurely time out with `NO DATA`, and re-applies fast `ATST` in `NonCancellable` `finally` (clearing state on failure, revert, or stop).
- **KWP2000 count-byte, count-less CAN & clone ELM327 DTC decoding (`DtcDecoder`, `IsoTpReassembler`, `DiagnosticService`)**:
  - Fixed `DtcDecoder` (`dtcStartOffset`, `hasCompleteCodeList`) to decode count-prefixed legacy KWP2000 Mode `03`/`07`/`0A` replies (`43 00`, `43 01 01 13`, `47 01 01 13`) and non-standard CAN frames omitting the count byte (`7E8 03 43 01 13`) while continuing to reject truncated frames.
  - Added `DtcDecoder.hasCompleteBareGroup` (`countByte > 0 && countByte <= totalPairs`) and whole-group evaluation in `DiagnosticService.queryMessages` so multi-line bare clone responses split across lines decode every DTC instead of keeping only one line.
  - Extended `IsoTpReassembler` spaceless 11-bit CAN fallback (`7E80443010113`) to `ProtocolFamily.UNKNOWN` (header starting with `7`) and added a fallback branch in `ingestIsoTpFrame` for PCI-stripped clone CAN frames (`7E8 43 01 01 13`).
- **KWP2000 Mode `13`/`18`, `0101` MIL-ON UDS/KWP fallbacks & mismatch warning (`JobdMode21Engine`, `DiagnosticService`)**:
  - Updated `JobdMode21Engine.parseKwpMode13Or18Dtcs` to handle both ISO 14230-3 count-prefixed (`53 <count> <DTC...>`) and legacy count-less (`53 <DTC...>`) Mode `13` responses.
  - Expanded legacy KWP DTC probing to `13`, `1800FF00`, `1802FF00`, and `1802FFFF`.
  - Queried `0101` (`milOn`, `ecuDtcCount`) before empty-result fallbacks; added Default-Session UDS `19 02` fallback on CAN (when Mode `03` returns an NRC or Modes `03`/`07`/`0A` are empty while `milOn == true || ecuDtcCount > 0`) and KWP fallback when `supportsKwpServices && milOrCountActive`; added an explicit `MIL ON / PID 0101` mismatch note when all scan modes still return `0` codes.

### Improved
- **Fresh DTC auto-rescan, MIL-ON visibility & Adapter Buying Guide (`KiviTunerObdRoot`, `DiagnosticResultSheets`, `DashboardScreen`, `HowToUseScreen`)**:
  - Automatically re-runs the DTC scan when opening `Diagnostics -> DTC` if the cached `dtcScan` is `>= 2,500 ms` old so newly induced faults (such as disconnecting an air-filter/IAT/MAF sensor) appear immediately without stale results.
  - Added a danger `InfoBox` in `DiagnosticResultSheets` whenever `totalCount == 0` while `milOn == true || ecuReportedDtcCount > 0`, and surfaced `"MIL ON"` / `"MIL NYALA"` as the primary status label on `DashboardScreen`.
  - Updated `HowToUseScreen` `Adapter Buying Tips` (EN/ID) to distinguish standard `ELM327 v1.5` (`PIC18F25K80`, Pin 7 K-Line/CAN), proprietary encrypted dongles (`ThinkDiag` / `Kingbolen Ediag` / handheld `YA`/`S`-series that do not speak ELM327 AT commands), and `USB FTDI` cables required for true OBD-1 (`GM ALDL` / Honda 4-pin).

### Verified
- Added regression unit tests in `DtcDecoderTest`, `IsoTpReassemblerTest`, and `DiagnosticServiceTest`.
- Local Gradle verification passed with `37` test suites (`182` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 7`, `versionName = "0.2.5"`).

## [0.2.4] - 2026-12-12 (Direct USB K-Line / Honda PGM-FI, Live AFR Monitoring & Raw FTDI Auto Mode)

### Added
- **Honda PGM-FI / Keihin Direct USB K-Line Support (`RawKlineProtocols`, `RawSerialProtocolBridge`, `DiagnosticService`)**: Added clean-room `HondaKeihin` framing (`70ms` low / `120ms` high break pulse, `FE 04 72 8C` wakeup, `72 05 00 F0 99` init, `65ms`-cached live table reads `0x17`/`0x11`/`0x10` mapped to standard Mode `01` PIDs, and Honda blink-code read/clear `0x74`/`0x73`/`0x60`) so Honda Beat FI (K81/K25), Vario, and Scoopy ECUs work over direct FTDI KKL USB cables.
- **Air-Fuel Ratio (`AFR` / `lambda`) Live Telemetry (`ConnectionState`, `UserPreferencesStore`, `PidCatalog`, `UnitConverter`, `LivePollingEngine`, `PriorityPollScheduler`, `DashboardScreen`, `SettingsScreen`, `SimulatedElmTransport`)**: Added persistent `AirFuelUnit` (`AFR` = `lambda * 14.7` and `lambda`), Settings `Air / Fuel` toggle, `PidCatalog.EXT_COMPUTED_AFR` (`0x1009`) prioritizing wideband O2 lambda (`0x24..0x2B`) with commanded lambda (`0x44`) fallback, `DASHBOARD_PIDS` polling for `0x24`/`0x25`/`0x44`, Dashboard extended AFR card with chart hints, and dynamic simulator `0120` (`0x90` bitmap) / `0124` / `0144` telemetry.
- **Synced Bilingual Guide (`HowToUseScreen`)**: Updated `Quick Start` Step `03`, `Normal Ranges` (`afr_lambda`), `App Menus`, `Motorcycles`, `Adapter Buying Tips`, and `Troubleshooting` (`raw_ftdi_kline`) across English and Indonesian without em dashes.

### Improved & Fixed
- **Universal `Raw FTDI` + `Auto` Initialization & Mode `21` Fallback (`RawSerialProtocolBridge`, `Elm327Initializer`, `LivePollingEngine`, `DiagnosticService`, `UsbSerialTransport`, `AdditionalTransportDialogs`, `AppContainer`)**:
  - Dropped FTDI hardware latency timer from `16 ms` to `2 ms` (`REQ_OUT_VENDOR 0x09`) for responsive K-Line packet turnaround.
  - Staged universal `RAW_KLINE_DIRECT` discovery: ISO-14230 functional `0x33` (`25ms/25ms`) -> Honda PGM-FI (`70ms/120ms`) -> ISO-14230 physical `0x11`/`0x10`/`0x12` (`25ms/25ms`), followed by core Mode `01` or JOBD Mode `21` live-polling and KWP DTC (`13`/`1800FF00`/`14FF00`) fallbacks when `0100`/`03`/`04` are unsupported.
  - Preserved universal `Raw FTDI` operation when `Baud Rate` or `Vehicle Profile` is set to `Auto` (`selectedBaud == null` resolves directly to `rawProfileChoice.defaultBaud`, `transportFactory` guards against `OBD2_AUTO` misrouting, and `UsbOtgScreen` shows accurate profile baud hints).

### Verified
- Local Gradle verification passed with `37` test suites (`176` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 6`, `versionName = "0.2.4"`).

## [0.2.3] - 2026-12-12 (K-Line Live Polling Resilience, Fast Single-ECU ATST, Error Visibility & Suzuki KWP2000 Hardening)

### Fixed
- **K-Line / JOBD Live Data disconnect protection (`AppContainer`, `Elm327Session`, `ConnectionCoordinator`, `Elm327Initializer`)**: Prevents slow K-Line / KWP2000 ECU replies from dropping Bluetooth on Live Data transition by raising `pollTimeoutMs` to `3,500 ms` on legacy/unknown protocols (`GM ALDL` and `Direct USB K-Line` included, while CAN remains `1,500 ms`), setting `Elm327Session` `resyncTimeoutMs = 3,500 ms`, and extending `ATFI` fast-init command timeouts to at least `5,000 ms`.
- **Visible disconnect / initialization error banners (`MetricCards`, `DashboardScreen`, `LiveDataScreen`, `DiagnosticsScreen`, `AdditionalTransportDialogs`)**: Added shared `ConnectionStatusBanner` and `TransportErrorNotice` components so `(connectionState as? ConnectionState.Error)?.message` and active protocol profile are clearly shown across Dashboard, Live Data, Diagnostics, and all four Settings transport screens instead of static offline placeholders.
- **Suzuki KWP2000 `21 00` block decoding & protocol hardening (`JobdMode21Engine`, `Elm327Initializer`, `IsoTpReassembler`, `UsbSerialTransport`)**: Added `21 00` Mode 21 block layout decoding, strict positive-reply header validation across Suzuki KWP/ISO-9141 headers (`8111F1`, `8112F1`, `8110F1`, `C133F1`, `8113F1`, `686AF1`), and native CH34x break register support for direct K-Line initialization.

### Improved
- **Faster live sensor refresh & anti-bloat efficiency (`LivePollingEngine`, `LiveTelemetryStore`, `ConnectionState`)**:
  - Reduced `PollingRatePreset` inter-cycle waits to `160 ms` (`ECONOMY`), `20 ms` (`BALANCED`), and `5 ms` (`PERFORMANCE`).
  - Added adaptive single-ECU `ATST` timer tuning (`ATST28` on legacy/K-Line, `ATST18` on CAN) after the first valid ECU response with automatic restoration to baseline `ATST62` / `ATST32` on timeout or repeated misses on previously active PIDs.
  - Extended active `JOBD` Mode `21xx` tester-present intervals (`2,800 ms`) while live reads succeed so redundant `3E` frames do not stall polling cadence, and replaced snapshot allocation checks in the single-PID loop with zero-allocation `LiveTelemetryStore.hasReading(pid)`.
- **Settings & Bilingual Guide updates (`SettingsScreen`, `HowToUseScreen`)**: Updated `Live Polling Settings` with adaptive timing & K-Line stability notes and clarified Pin 7 K-Line vs legacy Pin 9 SDL (`5V` Suzuki Data Link) hardware requirements across vehicle and troubleshooting tabs.

### Verified
- Local Gradle verification passed with `37` test suites (`173` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 5`, `versionName = "0.2.3"`).

## [0.2.2] - 2026-12-10 (Legacy Suzuki K-Line Connectivity Fixes)

Reported on a Suzuki APV / Mega Carry 1.5 (2018): the app showed "Connected" but only the battery voltage was readable and every other sensor stayed blank.

### Fixed
- `Elm327Initializer` no longer reports a successful session when `0100` returns a negative response (`7F 01 11` / `7F 01 12`), an empty PID bitmap, or `NO DATA`. It now probes core Mode `01` PIDs (`010C`, `010D`, `0105`, `010F`, `0111`, `010B`, `0104`, `0106`, `0107`, `0110`, `0142`) and otherwise returns the ECU negative response with a hint to pick the matching JOBD profile.
- `ObdProtocol.fromAtdpn` parses `ATDPN` strictly (`^A?[0-9A-C]$`), so replies such as `AUTO` no longer map to SAE J1939 (29-bit CAN) by mistake.
- `IsoTpReassembler` decodes more legacy KWP2000 framings: 1-byte and 2-byte no-address headers, tester addresses `F0..F9`, and clone adapters that omit the trailing checksum byte.
- `initializeJobdOrStandard` no longer short-circuits before the Mode `21` fallback, and validates that a `2101` reply is a positive `61 01` response.

### Added
- Automatic protocol scan (`ATTP6/7/5/4/3/8/9`) for `Standard OBD-II` with `Automatic` protocol, bounded to 6 s per attempt.
- `JOBD Suzuki K-Line` auto-probes, in order: `8112F1`, `8111F1`, `8110F1`, functional `C133F1` (KWP fast), `C133F1` (KWP 5-baud), KWP 5-baud `ATIIA13` + `8113F1`, and plain ISO 9141-2 with `686AF1` (the KWP 5-baud and ISO 9141-2 steps run only when the protocol is set to Automatic). The header that worked is stored in `AdapterInitReport.negotiatedInitCommands` and reused by live polling, diagnostics, adapter check, and bus-error recovery.
- `LivePollingEngine` separates pure Mode `21` sessions from Mode `01` sessions on JOBD profiles (`mode01AdvertisedPids`), so Mode `21` sensors are not dropped by the 3-strike rule and Mode `21` polling stops after a full pass of misses when the ECU speaks Mode `01`.
- 10 new regression tests (`SuzukiAndKlineCompatibilityTest`, plus additions to `IsoTpReassemblerTest` and `ElmResponseNormalizerTest`).

### Verified
- Local Gradle verification passed with `36` test suites (`145` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 4`, `versionName = "0.2.2"`).
- No real Suzuki APV / Mega Carry unit was available; the fixes are covered by scripted K-Line transports only. Field confirmation from the reporter is still pending.

## [0.2.1] - 2026-12-07 (In-App GitHub Updater, Read-Only TCM Scan, Oscilloscope Charts & Beginner Guide)

### Added
- Zero-dependency in-app GitHub Releases updater (`AppUpdaterManager`, `GitHubUpdateHttpClient`, `UpdateUrlValidator`, `ApkInstallLauncher`, `AppUpdateScreen`) in `Settings -> App Updates` supporting Android 7-15, toggleable auto-check, strict HTTPS GitHub allowlisting with manual redirect validation, 50 MB download cap, fail-closed `SHA-256` verification against `SHA256SUMS.txt`, Android 11 permission-restart cache recovery, and scoped `FileProvider` APK installs.
- Safe read-only **Direct CAN TCM Scan** (`DiagnosticService.scanTcmDtcs`, Diagnostics -> `Transmission (TCM)`): queries physical CAN transmission addresses (`7E1 -> 7E9` for 11-bit CAN, `18DA18F1 -> 18DAF118` for 29-bit CAN) across Modes `03`/`07`/`0A` and Default-Session UDS `19 02` (with NRC `0x31` fallback), filters non-TCM ECU echoes for cheap clones, never issues clear commands to TCM, and always restores default ECM `ATSH`/`ATCEA` headers inside `NonCancellable`.
- Professional **Telemetry Oscilloscope** (`TelemetryChartMath`, `TelemetryCharts`, `LiveTelemetryStore`): `Split Lanes` / `Overlay` modes, `Smooth` (zero-phase time-aware Gaussian filter + Fritsch-Carlson monotone cubic spline) vs raw `Sharp` traces, synchronized `15s`/`30s`/`60s`/`All` time zoom backed by a 70-second (`1,200`-sample max) timed ring buffer, left-edge boundary interpolation, unit-aware `minSpan`/`floorMin` scaling in `UnitConverter.chartScaleHints`, display bucket downsampling (`<= 110` rendered points), interactive touch crosshair inspecting exact raw ECU readings, and smooth continuous drive-cycle waveforms in `SimulatedElmTransport`.
- Rewritten beginner-friendly 5-tab bilingual **How to Use / Panduan Penggunaan** guide (`Quick Start`, `Glossary & Ranges` with `P/C/B/U` code letters and typical gasoline normal ranges, `App Menus`, `Vehicles`, and 7 interactive `Troubleshooting` FAQs + direct offline simulator launch button).

### Fixed
- Resolved live telemetry chart window shrinking and 1-byte staircase cliffs across `LiveTelemetryStore`, `TelemetryChartMath`, `LiveDataScreen`, `DashboardScreen`, `MetricCards`, `HistoryAndPlaybackDialogs`, and `SimulatedElmTransport`.
- Fixed `AppContainer.resetData()` to cancel any active update download cleanly without resetting `autoCheckUpdatesEnabled`, synced `DiagnosticReportFormatter` sections for TCM scans, and ensured clean session/navigation handling across all 6 audit findings (`TcmScanAndAuditFixesTest`).

### Verified
- Local Gradle verification passed with `35` test suites (`135` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 3`, `versionName = "0.2.1"`).

## [0.2.0] - 2026-12-07 (Multi-Vehicle Protocols, SQLite Anti-Bloat v3 & UI/Concurrency Hardening)

### Added
- Multi-vehicle diagnostic suite covering JDM **JOBD** (Mode `21`/`13`/`18`), **UDS ISO 14229** & EV/BMS telemetry (`0x10`/`0x22`/`0x19 02`/`0x14`/`0x3E`), **GM ALDL 8192** (Opel Blazer Mode `01` telemetry + malfunction masks), **SAE J1939-73** (`DM1`/`DM2` SPN/FMI), **Direct USB K-Line** (`KWP2000`, `KW1281`, `DS2`, `Consult I`), and **DoIP ISO 13400-2**.
- Bounded (512 KB) custom protocol importers for TunerPro `.adx` XML and `OBDb` JSON signalsets persisted in SQLite (`custom_protocol_profiles`, `custom_pid_definitions`) plus a `DoipTcpScreen` transport configuration screen.
- Expanded `SimulatedElmTransport` from 5 to 10 virtual ECU profiles (`JOBD K-Line`, `UDS / EV BMS`, `Opel Blazer GM ALDL 8192`, `Heavy-Duty J1939 Diesel`, `Motorcycle Euro 5 / K-Line`) and updated bilingual *How to Use* diagrams and protocol documentation (`docs/research/multi_vehicle_protocols.md`).
- SQLite Schema v3 anti-bloat hardening: `auto_vacuum = INCREMENTAL`, 4 MB WAL checkpoint cap (`wal_autocheckpoint`), 500 ms identical-value telemetry deduplication, and automated retention cleanup.
- Durable USB OTG (`baudRate`, `wireMode`) and Wi-Fi TCP (`host`, `port`) settings (`TransportSettings.kt` + SQLite `app_settings`) so adapter selections survive navigation and app restarts.

### Fixed
- Stabilized Diagnostics "Share Report" bottom-sheet inset transitions (`stableStatusBarsPadding`, `stableNavigationBarsPadding`, focus/resume-gated blur backdrop) to eliminate top-edge chrome glitches, and unified all Vehicle & Protocol form inputs on `KiviTextField` while tidying `UsbOtgScreen` buttons.
- Hardened protocol framing and polling recovery (`RawSerialProtocolBridge`, `Elm327Session`, `LiveTelemetryStore.replaceDynamicSupportedPids`), startup user-mutation guards in `AppContainer`, serialized recording/session persistence mutexes, atomic `launchDiagnostic` busy gating, and UI clock/selection synchronization across all screens.

### Verified
- Local Gradle verification passed with `32` test suites (`107` JVM unit tests, `0` failures, `0` skipped) and `0` Android Lint errors (`versionCode = 2`, `versionName = "0.2.0"`).

## [0.1.0] - 2026-12-07 (First Public GitHub Release)

### Added
- Bilingual UI (**English** and **Bahasa Indonesia**) persisted across app restarts in SQLite `kivituner_obd.db` (`app_settings` table, schema v2) with a uniform Settings language selector.
- Illustrated offline **How to Use / Panduan Penggunaan** guide with custom Compose `Canvas` vector diagrams, a full breakdown of every app menu and feature, and expandable troubleshooting cards.
- Clear bilingual explanations across **Connection Diagnostics** (adapter check + clone ATQQ detection + AT command trace) and all 5 **Protocol Simulator** profiles.
- Updated Android build stack (`AGP 8.9.3`, `Kotlin 2.2.21`, `Compose BOM 2026.06.01`, `Navigation 2.9.8`, `Lifecycle 2.10.0`, `DataStore 1.3.0`, `Coroutines 1.11.0`) with compact R8-shrunk release packaging (`localeFilters`, `vcsInfo = false`, META-INF exclusions) and automated GitHub Actions release builds.

### Polished
- Hardware backdrop blur (`RenderEffect` + `DstIn` gradient mask on Android 12+) with progressive dark gradient veil behind the floating bottom navigation pill.
- Automotive tachometer `0..8` scale numerals, smooth Gaussian glow + tapered pointer needle, and automatic font-size clamping above `10,000 RPM`.
- Uniform Settings pill sizing across Language, Appearance, and Measurement Units plus centered mobile Dashboard sensor cards.
- Eliminated Trouble Codes rescan layout jump and Scan History expand/collapse flicker with smooth `AnimatedVisibility` and preloaded per-session DTC queries.

## [0.8.4] - 2026-12-06 (Unified Pill Buttons, Smoked Glass Navbar & Glitch-Free Transitions)

### Fixed
- Eliminated the Diagnostics -> sub-page visual jump and "Share Report" top-edge glitch by embedding `KiviTopHeader` inside each top-level tab (`TopLevelTabHost`) instead of toggling it above `NavHost`, setting `exitTransition = ExitTransition.None`, and deferring initial Mode 03/02/01/06/05 queries to `LaunchedEffect(Unit)` inside each sub-page.
- Removed white/grey specular and rim overlays from `KiviBottomNavigation`, replacing them with dense dark glassmorphism (`0xF6141622` -> `0xF20C0E17`, graphite-indigo border `#2B2D40` -> `#1A1C2B`).

### Changed
- Standardized `KiviPrimaryButton`, `KiviSecondaryButton`, `KiviDangerButton`, and new `KiviDangerOutlineButton` defaults to `compact = true` (`38.dp`) and `pill = true` (`CircleShape`), aligning `HonestStatusBanner`, `VehicleProfileCard`, `DiagnosticsScreen`, `SettingsScreen` accent/unit toggles, USB baud chips, and `HistoryChip` badges with Live Data's compact full-rounded style.

## [0.8.3] - 2026-12-06 (Sliding Navbar Capsule, Dashboard Sensor Icons & Branding Alignment)

### Added
- Replaced Android adaptive launcher icons (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`) and top-header `KiviIcons.BrandK` with the official kiviTuner forged-carbon KT telemetry mark.
- Added minimal automotive sensor stroke icons (`Thermometer`, `Wind`, `Zap`, `Droplet`, `Sliders`, `Filter`) to `KiviIcons` and wired `(icon) ABBR` headers with readings underneath across Dashboard `SensorMetricCard` and `CompactBottomMetricCard`.
- Added `compact: Boolean = false` (`38.dp`) and `pill: Boolean = false` (`CircleShape`) options to `KiviPrimaryButton`, `KiviSecondaryButton`, and `KiviDangerButton`.

### Changed
- Upgraded `KiviBottomNavigation` with a continuous spring-animated sliding active pill capsule indicator (`animateDpAsState` + `animateFloatAsState` + `animateColorAsState`) across tabs.
- Enlarged Dashboard `TachometerGauge` (`296.dp` compact / `304.dp` medium / `348.dp` expanded) with multi-layer OLED arc glow, luminous tip beacon, and `54.sp` glowing center RPM readout.
- Removed redundant top page titles and descriptive clutter across `DiagnosticsScreen`, `LiveDataScreen`, `VehicleScreen`, and `SettingsScreen`.
- Upgraded `LiveDataScreen` controls to full-rounded compact pills slimmer than the bottom navbar (`38.dp` sliding mode pill bar, `38.dp` `CircleShape` `BasicTextField` PID search bar paired with a `38.dp` `CircleShape` `Filter` icon toggle for collapsible `32.dp` category pills, `32.dp` action/gauge-style pills, and `38.dp` full-rounded Record buttons).
- Fixed long text collisions in `VehicleScreen` by weighting profile headers with ellipsis wrapping and stacking `IdentityRow` label/value pairs vertically.

## [0.8.2] - 2026-12-06 (Live Telemetry Race Fix & Navbar Polish)

### Fixed
- Fixed race condition in `ConnectionCoordinator` where `ConnectionState.SessionReady` emitted before `initReport` was published, which caused `AppContainer.startDiscoveryAndPolling()` to return early without starting `LivePollingEngine`.
- Moved adapter connection/disconnection lifecycles in `BluetoothClassicScreen`, `BleAdapterScreen`, `UsbOtgScreen`, `WifiTcpScreen`, and `ConnectionDiagnosticsScreen` onto app-scoped `AppContainer.connectAdapterAsync` / `disconnectAdapter` so navigating back to Dashboard does not cancel an active connect job.
- Enabled PID `0x10` (MAF) and `0x5C` (Engine Oil Temp) bits in `SimulatedElmTransport` CAN 11-bit `0100`/`0140` discovery bitmaps so all Dashboard live gauges populate.
- Eliminated `NavHost` crossfade ghosting on tab switches (`EnterTransition.None` / `ExitTransition.None` with opaque top-level screen backgrounds) and added slide transitions for sub-pages.

### Changed
- Kept `KiviBottomNavigation` persistently visible on all top-level and sub-page routes, reduced its vertical height to a slimmer `56.dp` compact / `60.dp` expanded floating pill bar, increased frosted glass opacity, widened the active tab pill capsule with animated weighting so active labels never truncate, and added matching bottom scroll clearance to `KiviSubpageScaffold`.
- Removed circular card background and border from the `KiviSubpageScaffold` back button.

## [0.8.1] - 2026-12-06 (Mobile UX & Live Simulator Polish)

### Changed
- Redesigned `KiviBottomNavigation` as a transparent-hosted, full-rounded pill floating bottom bar with dark glassmorphism layers and `CircleShape` active capsule styling.
- Converted Diagnostics, Scan History, Session Playback, Vehicle Editor, Storage Management, Adapter Setup (Bluetooth Classic, BLE, USB OTG, Wi-Fi), Protocol Picker, Connection Diagnostics, Live Polling Settings, and Settings Info from nested popups into dedicated full-page sub-screens with `KiviSubpageScaffold` and back navigation (retaining confirmation dialogs only for destructive clears).
- Standardized primary/secondary/danger buttons (`KiviPrimaryButton`, `KiviSecondaryButton`, `KiviDangerButton`) with uniform `48.dp` height, single-line no-wrap labels, and equal-height paired metric/gauge rows (`IntrinsicSize.Max`).
- Added dynamic 28-second drive-cycle live telemetry generation and multi-PID CAN11 ISO-TP responses to `SimulatedElmTransport` plus smooth animated RPM arc sweeps in `TachometerGauge`.

## [0.8.0] - 2026-12-06 (Phase 8: Release & Optimization)

### Added & Hardened
- Enforced `android:usesCleartextTraffic="false"`, `android:allowBackup="false"`, API-scoped `data_extraction_rules.xml` & `backup_rules.xml`, `singleTop` launch mode, adaptive `<monochrome>` launcher icons, and `USB_DEVICE_ATTACHED` filter wiring in `AndroidManifest.xml`.
- Removed unreachable legacy dialog branches and updated release `versionName` to `0.8.0`.
- Expanded `scripts/development/verify_local.sh` with source hygiene checks, JVM unit tests, Android Lint, debug/release APKs, and release AAB bundle verification.
- Published `docs/release/privacy_and_data_safety.md`, `docs/release/security_and_performance_audit.md`, and updated `README.md`.

## [0.7.0] - 2026-12-06 (Phase 7: Additional Transports)

### Added
- Native Android USB OTG serial driver (`UsbSerialTransport`, `UsbOtgScanner`, `UsbSerialChip`, `UsbAutoBaudProber`) supporting FTDI, CP210x, CH340/CH341/CH9102, PL2303, and CDC-ACM adapters with explicit `ACTION_USB_PERMISSION` handling, unplug detection, FTDI 2-byte status stripping, and `ATI` auto-baud probing.
- Added `res/xml/usb_device_filter.xml` covering supported USB-to-OBD chipsets.
- Wi-Fi TCP ELM327 adapter transport (`WifiTcpTransport`, `WifiEndpointValidator`) binding sockets directly to active `TRANSPORT_WIFI` `Network` interfaces (ignoring `NET_CAPABILITY_INTERNET`) so local no-internet OBD access points bypass cellular routing.
- Added `UsbOtgDialog` and `WifiTcpDialog` in `SettingsScreen` and wired `ConnectionTarget.UsbSerial` / `ConnectionTarget.WifiTcp` through `AppContainer`.
- Unit tests (`UsbSerialChipAndAutoBaudTest`, `WifiEndpointAndTcpTransportTest`) and updated `docs/hardware/adapter_connectivity_report.md`.

## [0.6.0] - 2026-12-06 (Phase 6: Advanced Live Monitoring)

### Added
- Configurable live polling rate presets (`PollingRatePreset`: Battery Saver, Balanced, High Frequency) and CAN multi-PID batching toggle persisted in `UserPreferencesStore`.
- Persisted focus-pinned PID selections (`pinnedLivePids`) across app restarts with 1-tap `Clear Pins` control.
- O(1) per-PID session Min / Avg / Max tracking (`PidSessionStats`) and rolling 10-second live throughput readout (`Hz`) in `LiveTelemetryStore` with `Reset Min/Max` action.
- Throttled UI state emissions (~15 Hz ceiling) in `LivePollingEngine` decoupled from 100% immediate sample recording.
- `CompactBarGauge` gauge style alongside `CompactArcGauge`, centered flat-line rendering for constant traces, and up to 6-channel `MultiParameterLineChart` with Min/Max legend ranges.
- Unit tests (`LiveTelemetryStatsAndPerformanceTest`).

## [0.5.0] - 2026-12-06 (Phase 5: Storage & History)

### Added
- Native Android SQLite WAL database (`KiviDatabaseHelper`, schema v1) storing `vehicles`, `adapter_profiles`, `diagnostic_sessions`, `dtc_history`, and `live_data_logs` with foreign-key cascading and indexed queries (`SqliteStorageRepository`).
- Pure-Kotlin batched `TelemetrySessionRecorder` collecting decoded Mode 01 samples asynchronously without blocking polling loops.
- Streaming RFC-4180 timestamp-aligned CSV exporter (`CsvSessionExporter`) using SAF `CreateDocument`, maintaining column alignment on sparse PIDs and converting units dynamically.
- Offline session playback engine (`SessionPlaybackBuilder` + `SessionPlaybackDialog`) with timeline scrub slider, `1x`/`2x`/`4x` speed selector, and multi-parameter charting.
- Scan history explorer (`ScanHistoryDialog`), SQLite storage footprint and retention manager (`StorageManagementDialog` + `DataRetentionPolicy`), and `LiveDataViewMode.RECORD` workflow.
- Unit tests (`CsvSessionExporterTest`, `TelemetrySessionRecorderTest`, `SessionPlaybackAndRetentionTest`).

## [0.4.0] - 2026-12-06 (Phase 4: Core Diagnostics)

### Added
- Cooperative pure-Kotlin `DiagnosticService` (`Mode 01 0101/0141` Readiness, `Mode 02` Freeze Frame, `Mode 03/07/0A` Stored/Pending/Permanent DTCs, `Mode 04` confirmed clear with auto-rescan, `Mode 05` Legacy O2 sensor tests, `Mode 06` CAN On-Board Monitors, and `Mode 09` VIN/CALID/CVN/ECU Names) running inside `Elm327Session.withPollingSuspended`.
- Plain-text shareable diagnostic report builder (`DiagnosticReportFormatter`) with explicit `SIMULATED SESSION` notices.
- `AppContainer` `DiagnosticSnapshot` state management syncing live ECU identity metadata into `VehicleProfile` and displaying 1-second freshness updates on `DashboardScreen`.
- Modal diagnostic result viewers (`DiagnosticResultSheets`), Android `ACTION_SEND` report sharing in `DiagnosticsScreen`, and live Mode 09 reader action in `VehicleScreen`.
- Unit tests (`DiagnosticServiceTest`, `DiagnosticReportFormatterTest`).

## [0.3.0] - 2026-12-06 (Phase 3: Live Data)

### Added
- Mode 01 multi-block supported PID discovery (`PidDiscoveryService`) merging ECU bitmaps across `0100..01C0`.
- Weighted age priority scheduler (`PriorityPollScheduler`) and cooperative `LivePollingEngine` with optional CAN multi-PID batching, automatic single-PID fallback, 3-strike unsupported PID drop, periodic `ATRV` sampling, and bounded 90-sample rolling history (`LiveTelemetryStore`).
- Freshness and stale-data gating (`Available`, `Stale`, `Unsupported`, `Unavailable`) wired live into `DashboardScreen` (with sparklines and pin-16 voltage fallback) and `LiveDataScreen` (`List`, `Graph`, `Gauge`, `Record`, category filters, and PID search).
- Custom Compose `Canvas` `CompactArcGauge`, `InlineSparkline`, and `MultiParameterLineChart`.
- `FLAG_KEEP_SCREEN_ON` wake handling while vehicle sessions are active and timeout/cancellation hardening in `BluetoothClassicTransport` and `BleGattTransport`.
- Unit tests (`PidDiscoveryServiceTest`, `PriorityPollSchedulerTest`, `LivePollingEngineTest`).

## [0.2.0] - 2026-12-06 (Phase 2: Android Connectivity)

### Added
- Bluetooth Classic SPP transport (`BluetoothClassicTransport`) with 3-stage RFCOMM fallback and timeout socket cleanup.
- Bluetooth Classic paired/nearby scanner (`BluetoothClassicScanner`) and Android 12+ / legacy permission helper (`BluetoothPermissions`).
- BLE GATT transport (`BleGattTransport`) and unfiltered ranked scanner (`BleScanner`) supporting FFF0, FFE0, 18F0, ISSC, Nordic UART, Microchip, Telit, and generic fallback profiles with 20-byte chunking and CCCD confirmation.
- Pure-Kotlin `ConnectionCoordinator` with bounded reconnects, capability verification, command traces, and explicit `SIMULATED` session labeling.
- Settings adapter dialogs (`BluetoothClassicDialog`, `BleAdapterDialog`, `ProtocolPickerDialog`, `ConnectionDiagnosticsDialog`) and persisted preferred OBD protocol.
- Grouped legacy multi-frame Mode 09 decoding per ECU in `VehicleInfoDecoder`.
- Unit tests (`BleGattProfileTest`, `ObdDeviceRankerTest`, `ConnectionCoordinatorTest`) and `docs/hardware/adapter_connectivity_report.md`.

## [0.1.0] - 2026-12-06 (Phase 0 & Phase 1)

### Added
- Independent Git repository and Gradle Kotlin DSL Android project (`com.kaivylabs.kivitunerobd`).
- Responsive Jetpack Compose dark-graphite design system supporting Compact, Medium, and Expanded layouts.
- Pure-Kotlin ELM327 session/initializer, unified 5-format ISO-TP reassembler, PID/DTC/Readiness/Freeze Frame/Mode 05/Mode 06/Mode 09 decoders, protocol fixtures, and deterministic byte-stream simulator.
