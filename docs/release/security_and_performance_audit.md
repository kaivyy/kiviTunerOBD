# Security & Performance Audit

## 1. Security Posture Checklist

- **Zero Secrets in Repository**: Release signing is read strictly from CI environment variables (`KIVITUNEROBD_KEYSTORE_PATH`, `KIVITUNEROBD_KEYSTORE_PASSWORD`, `KIVITUNEROBD_KEY_ALIAS`, `KIVITUNEROBD_KEY_PASSWORD`) in `app/build.gradle.kts`. `*.jks`, `*.keystore`, `*.p12`, `*.pem`, `secrets*`, and `signing.properties` are gitignored.
- **No Unintended Cleartext HTTP**: `android:usesCleartextTraffic="false"` is enforced in `AndroidManifest.xml`; Wi-Fi ELM327 communication uses raw local TCP sockets bound to `TRANSPORT_WIFI`.
- **Backup Hardening**: `android:allowBackup="false"`, `res/xml/data_extraction_rules.xml`, and `res/xml/backup_rules.xml` prevent local VIN/diagnostic history extraction via cloud backup or USB ADB backup.
- **Component & Broadcast Scoping**:
  - Single exported launcher activity (`MainActivity`, `launchMode="singleTop"`).
  - Runtime `BroadcastReceiver` registrations (Bluetooth discovery, USB permission, USB detach) use `ContextCompat.RECEIVER_NOT_EXPORTED` and unregister inside `finally`/`close()`.
  - `PendingIntent` instances use explicit package targeting (`setPackage(context.packageName)`) with `FLAG_MUTABLE` only where `UsbManager` must populate extra permission fields.
- **SQL Injection Prevention**: Every SQLite query and statement in `SqliteStorageRepository` uses bound `?` parameters and compiled `SQLiteStatement` bindings; zero raw string concatenation of user or ECU strings into SQL.
- **Input & Protocol Boundary Defenses**:
  - `Elm327Session` sanitizes outgoing commands (non-empty, `<= 128` chars, strips/blocks `\r`/`\n` injection) and serializes header changes and their associated diagnostic commands. Command traces store a bounded preview.
  - `WifiEndpointValidator` validates hostnames/IPv4 strings and rejects ports outside `1..65535` and whitespace/control characters.
  - ISO-TP, Mode 01-0A, and J2012 decoders operate on bounds-checked arrays with explicit negative-outcome types (`ObdOutcome`). Production diagnostics discard incomplete and out-of-sequence ISO-TP messages.
  - Custom definition importers (`OBDb` JSON and TunerPro `.adx` XML) enforce a strict 512 KB size ceiling and disable XML external entities (XXE). Imported requests are restricted to supported read operations and require explicit activation. DTC clearing requires confirmation from the target or a verified change in its DTC state.
  - Read-Only Direct CAN TCM Scan (`DiagnosticService.scanTcmDtcs`) restricts communication to physical CAN diagnostic queries (`7E1`/`18DA18F1`, Modes `03`/`07`/`0A` and Default-Session UDS `19 02`), never issues Mode `04` / UDS `0x14` clears to transmission modules, filters out non-TCM ECU echoes, and restores ECM `ATSH`/`ATCEA` headers inside `NonCancellable`.
- **Hardened GitHub Release Updater**:
  - `UpdateUrlValidator` and `GitHubUpdateHttpClient` restrict requests to strict HTTPS and exact GitHub hosts (`api.github.com`, `github.com`, `objects.githubusercontent.com`, `release-assets.githubusercontent.com`, `github-releases.githubusercontent.com`), validating every HTTP redirect hop manually.
  - APK downloads enforce a 50 MB size ceiling, fail-closed `SHA-256` verification against `SHA256SUMS.txt` before installation, and isolate cached APKs strictly inside `cacheDir/updates/` exposed via scoped `FileProvider`.
- **Hardened Release Packaging**: `dependenciesInfo { includeInApk = false; includeInBundle = false }`, `vcsInfo { include = false }`, `localeFilters` (`en`, `in`, `id`), and `packaging.resources.excludes` strip VCS/dependency metadata and extra locale resources to keep GitHub Release APKs under ~2 MB.

## 2. Performance & Footprint Design

- **R8 & Resource Shrinking**: `isMinifyEnabled = true` and `isShrinkResources = true` enabled on `release` build type, stripping debug `android.util.Log` calls via `proguard-rules.pro`.
- **Low Memory / Bounded Buffers**:
  - `LiveTelemetryStore` bounds per-PID chart history to a 70-second / `1,200`-sample sliding window and updates Min/Avg/Max statistics in O(1) time without full-array scans, while `TelemetryChartMath.downsampleForDisplay` caps rendered canvas paths at `<= 110` points.
  - `LivePollingEngine` decouples raw ECU acquisition from Jetpack Compose rendering via a ~15 Hz (`65 ms`) UI emission throttle while immediately enqueueing 100% of decoded samples for SQLite recording.
  - `TelemetrySessionRecorder` buffers in memory and flushes batches inside single SQLite WAL transactions on `Dispatchers.IO`.
  - `CsvSessionExporter` streams large sessions using keyset SQLite pagination (`id > ? LIMIT 500`) without holding full logs in RAM.
- **Zero-Allocation Hot-Path Polling**: `LivePollingEngine` uses `O(1)` `LiveTelemetryStore.hasReading(pid)` checks, `2.5s` CAN / `3.5s` K-Line headroom, a safe single-PID default with opt-in CAN multi-PID batching (persisted single-PID fallback across reconnects without `ATWS`/`ATPC` churn), and automatic single-ECU K-Line `ATST28` response timer tuning (reverting to baseline `ATST62` on timeouts or consecutive misses including unread advertised PIDs, while leaving `ATAT1` native on CAN) while skipping redundant `3E` tester-present frames during active Mode `21xx` polling. Top-level `Elm327Session.withPollingSuspended` automatically restores baseline `ATST` for DTC/Mode `09`/TCM diagnostics and restores the fast timer inside `NonCancellable` `finally`.
- **SQLite Anti-Bloat (Schema v3)**: `KiviDatabaseHelper` configures `auto_vacuum = INCREMENTAL`, caps WAL growth (`journal_size_limit = 4 MB`, periodic checkpointing), applies 500 ms identical-value telemetry deduplication in `TelemetrySessionRecorder`, and runs `DataRetentionPolicy` pruning cleanly without blocking live polling.

## 3. Verification Posture (`v0.2.10`)

Verified via `./scripts/development/verify_local.sh`:

- **Source Hygiene & Leak Checks**: `0` em dashes, `0` NUL bytes, `0` unresolved `TODO`/`FIXME` placeholders in `app/src`, and `0` local workstation paths, private keys, or secret tokens in tracked files.
- **Unit Tests (`testDebugUnitTest`)**: `37` suites / `206` JVM unit tests covering J2012 DTC, Mode 01-0A, KWP2000 count-prefixed & multi-line K-Line `LEGACY_HEADER` / length-less KWP `80` / 1-byte no-address / checksum-less ISO 9141-2 / bare / PCI-stripped / 1-byte checksum-less clone DTC decoding, zero-padded 4-digit CAN 11-bit (`07E8`) & headed colon-indexed CAN multi-frame (`7E8 0:...`) reassembly, safe single-PID default & opt-in latched CAN multi-PID fallback (no `ATWS`/`ATPC` churn, `onMultiPidRejected` before `onLinkLost`, reconnect target persistence), single-PID `BUS ERROR`/`DATA ERROR` recovery (`ATDPN = A6`, `?` on `ATWS`), rapid-reconnect storm guard, `ATDP` description fallback & continuation-only `0100` core-PID merging, discovery `linkLostReason` propagation & `probeCorePids()`, physical-header K-Line (`ATSH81xxF1`/`ATSH80xxF1`) & CAN (`ATSH7E0`) UDS `19 02` (`19020F`/`2F`/`FF`) / KWP `13`/`13FF00`/`17FF00`/`18` (2-byte status-less & multi-line `57`/`58`) / Mode `07` fallbacks (including `MIL OFF`) with `NonCancellable` header restore, Suzuki Pin 7 K-Line KWP2000 framing, `ATPC` + `ATFI` fast-skip on `BUS INIT: ERROR`, 4-byte `ATSH80xxF1` header upgrade, 5-baud `ATIIA10..13` reachability, single-ECU K-Line `ATST28` fast-timer & `ATST62` unread-PID miss revert / `withPollingSuspended` baseline restore, Honda PGM-FI Keihin (`Raw FTDI` `70ms/120ms`) & universal ISO-14230 / Mode `21` fallback, end-to-end FTDI `RAW_KLINE_DIRECT` / `GM_ALDL_OPEL_BLAZER` live polling & echo-rejection, dynamic `AFR` / `lambda` (`0124`/`0144` on Dashboard & Live Data), Read-Only CAN TCM scan, ISO-TP fuzzer, multi-vehicle protocols (JOBD, UDS/EV, GM ALDL, J1939, Direct K-Line, DoIP, OBDb/.adx), transports, persistent transport settings, SQLite anti-bloat, oscilloscope chart math, in-app GitHub updater, UI typography, and bilingual beginner guide/localization.
- **Android Lint (`lintDebug`)**: `0` errors.
- **Release Optimization**: R8 shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`), locale filtering (`en`, `in`, `id`), and META-INF trimming keep release APKs compact (~1.9 MB).
