# Adapter Connectivity & Compatibility Report

## Implemented Android Transports (Phases 2 & 7)

1. **Bluetooth Classic SPP (`BluetoothClassicTransport`, `BluetoothClassicScanner`)**
   - RFCOMM UUID: `00001101-0000-1000-8000-00805F9B34FB`
   - 3-stage connection fallback: Secure SDP -> Insecure SDP -> Reflection channel `1`
   - Cancels active Bluetooth discovery before opening RFCOMM sockets
   - Forcibly closes sockets on connect timeout because `BluetoothSocket.connect()` and `inputStream.read()` ignore `Thread.interrupt()`
   - Android 12+ (`BLUETOOTH_SCAN` `neverForLocation`, `BLUETOOTH_CONNECT`) and Android <= 11 (`ACCESS_FINE_LOCATION` + `LocationManagerCompat.isLocationEnabled()` check for discovery)

2. **Bluetooth Low Energy GATT (`BleGattTransport`, `BleScanner`, `BleGattProfile`)**
   - Unfiltered low-latency scan (`startScan(null, ...)`) so dongles omitting service UUIDs from advertising frames are still discovered, ranked by OBD name tokens and advertised service UUIDs
   - Priority GATT UART profile matrix:
     - `0000FFF0` (Notify `FFF1`, Write `FFF2`) - Veepeak / generic BLE
     - `0000FFE0` (Notify/Write `FFE1`) - HM-10 / CC254x clones
     - `000018F0` (Notify `2AF0`, Write `2AF1`) - Vgate iCar Pro / VLink
     - `E7810A71-73AE-499D-8C15-FAA9AEF0C3F2` (`BEF8D6C9-...`) - ISSC / OBDLink MX+ Transparent UART
     - `6E400001-...` (Notify `6E400003-...`, Write `6E400002-...`) - Nordic UART Service
     - `49535343-...` (Notify `...1E4D...`, Write `...8841...`) - Microchip IS187x
     - `0000FEFB-...` (Notify `00000002-...`, Write `00000001-...`) - Telit TIO
     - Generic non-standard service fallback (excludes GAP `1800`, GATT `1801`, Device Info `180A`, Battery `180F`)
   - GATT 133 connect retry (2 attempts, 600ms backoff, 15s timeout), awaits CCCD `0x2902` `onDescriptorWrite`, 20-byte write chunking, serialized `onCharacteristicWrite` acks

3. **USB OTG Serial (`UsbSerialTransport`, `UsbOtgScanner`, `UsbSerialChip`, `UsbAutoBaudProber`)**
   - Supports FTDI (`0x0403`), Silicon Labs CP210x (`0x10C4`), Qinheng CH34x/CH9102 (`0x1A86`), Prolific PL2303 (`0x067B`), and standard USB CDC-ACM adapters (`res/xml/usb_device_filter.xml`)
   - Explicit package `PendingIntent` + `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)` for `ACTION_USB_PERMISSION` and `ACTION_USB_DEVICE_DETACHED`
   - Strips 2-byte FTDI modem-status headers from every USB bulk packet boundary (`stripFtdiModemStatus`) and lowers FTDI latency timer to `2 ms` (`REQ_OUT_VENDOR 0x09`) for responsive K-Line turnaround.
   - Probes `[38400, 115200, 500000, 9600, 57600, 230400]` using non-resetting `ATI\r` validation (`UsbAutoBaudProber`) in `ELM327 USB` mode, or locks directly to the cable profile baud (`8192` ALDL / `10400` K-Line, including when Baud is set to `Auto`) when `Raw FTDI` is enabled.
   - `RawSerialProtocolBridge` (`Direct USB K-Line`) probes fast-init stages universally across ISO-14230 functional `0x33`, Honda PGM-FI Keihin (`70ms/120ms` break wake, `0x71` live tables, `0x74`/`0x73` blink DTCs), and ISO-14230 physical `0x11`/`0x10`/`0x12`, with core Mode `01` / JOBD Mode `21` / KWP DTC fallbacks; adapters that reject break control or 5-baud-only ECUs remain scoped to `ELM327 v1.5` (`PIC18F25K80`).

4. **Wi-Fi TCP (`WifiTcpTransport`, `WifiEndpointValidator`)**
   - Default host/port presets `192.168.0.10:35000` and `192.168.4.1:35000` with strict input validation
   - Queries `ConnectivityManager` for active `TRANSPORT_WIFI` `Network` without requiring `NET_CAPABILITY_INTERNET` or `NET_CAPABILITY_VALIDATED`, creating sockets via `wifiNetwork.socketFactory.createSocket()` so Android does not route local no-internet OBD Wi-Fi AP traffic over cellular data

## Verification Status

- **Automated JVM Verification (Passed)**:
  - `BleGattProfileTest`: verified all profile polarities, fallback filtering, and 20-byte chunking.
  - `ObdDeviceRankerTest`: verified OBD name heuristics and RSSI/paired sorting.
  - `ConnectionCoordinatorTest`: verified lifecycle states, intentional disconnect blocking unintended reconnect, transient failure recovery, rapid-reconnect storm guard (`>3` rapid drops within `30s` halts into `ConnectionState.Error`), capability verification (`ATQQ` fake-OK clone detection), and explicit `isSimulatedSession` isolation.
  - `UsbSerialChipAndAutoBaudTest`: verified VID/PID classification, FTDI/CH34x/CDC baud/line-coding math, FTDI 2-byte status stripping across multi-packet transfers, and `ATI\r` auto-baud probing rejecting binary noise.
  - `WifiEndpointAndTcpTransportTest`: verified endpoint validation rules and live localhost TCP socket exchange with simulated ELM327 `AT`/`0100` framing.
  - `DtcDecoderTest`, `IsoTpReassemblerTest`, `DiagnosticServiceTest`: verified count-prefixed & multi-line K-Line `LEGACY_HEADER` Mode `03`/`07`/`0A`, length-less KWP `80`, 1-byte no-address (`01 53 54`), checksum-less ISO 9141-2 (`4..10` bytes, rejecting corrupted 11-byte frames), zero-padded 4-digit CAN 11-bit (`07E8`) & headed colon-indexed CAN multi-frame (`7E8 0:...`), Mode `13`/`1300`/`13FF00` (`53`), Service `0x17` (`17FF00` -> `57`), 2-byte status-less & multi-line KWP Mode `18` (`58`, including `1801FF00`/`1800FFFF`), count-less / PCI-stripped / spaceless / 1-byte checksum-less clone responses, baseline `ATST` restoration inside `Elm327Session.withPollingSuspended`, and physical-header K-Line (`ATSH81xxF1`/`ATSH80xxF1`) & CAN (`ATSH7E0`) UDS `19 02` (`19020F`/`2F`/`FF`) fallbacks even when `0101` reports `MIL OFF`.
  - `LivePollingEngineTest`, `PidDiscoveryServiceTest`, `Elm327SessionAndSimulatorTest`: verified safe single-PID default (`multiPidBatchingEnabled == false`), opt-in latched CAN multi-PID single-PID fallback (on `?`, `DATA ERROR`, `BUFFER FULL`, `CAN ERROR`, partial replies, and resynced timeouts surviving `updatePollingConfig`, with zero `ATWS`/`ATPC` calls), `onMultiPidRejected` invoked before `onLinkLost` on `TransportFailure` and unresynced `Timeout`, single-PID `BUS ERROR`/`DATA ERROR` recovery with `ATDPN = A6` and clones returning `?` to `ATWS`, no `ATST18` emitted on CAN, K-Line `ATST28 -> ATST62` revert on consecutive unread PID misses, discovery `linkLostReason` propagation & `probeCorePids()`, `ObdProtocol.fromAtdpDescription()` fallback when `ATDPN` returns `?`, and continuation-only `0100` (`{0x20}`) core-PID merging.
- **Field Hardware Feedback & Physical Limits**:
  - **Daihatsu Gran Max 1.3 (2023 non-VVTi)**: Field-tested over Bluetooth Classic ELM327 (`K-Line`), connecting and streaming sensor telemetry (`v0.2.3` added single-ECU `ATST28` fast polling + `20 ms` Balanced cycle delays; `v0.2.7` expanded `OBD2_AUTO`/ISO-9141 K-Line DTC scanning with `1300`, `18000000`/`18020000`, 2-byte status-less & multi-line `58`, multi-line `LEGACY_HEADER` Mode `03`, and Mode `07` pending fallback; `v0.2.8` added physical-header `ATSH81xxF1`/`ATSH80xxF1` K-Line & `ATSH7E0` CAN UDS `19020F` fallbacks even when `MIL OFF`, plus `13FF00`, `17FF00`, and `1801FF00`/`1800FFFF`).
  - **Suzuki APV / Mega Carry (2018 G15A)**: Standard ELM327 adapters communicate over OBD-II Pin 7 K-Line / CAN / J1850 and Pin 16 (`ATRV` voltage). Units exposing KWP2000 / Mode `21` on Pin 7 target `JOBD Suzuki K-Line (Mode 21)` (`v0.2.7` added `ATPC` before `ATFI`, fast-skip on explicit `BUS INIT: ERROR`, automatic 4-byte `ATSH80xxF1` header upgrade, `8101F1`, and 5-baud `ATIIA12`/`ATIIA10` reachability; `v0.2.8` added 3-byte <-> 4-byte `ATSH81xxF1`/`ATSH80xxF1` twin retry for Mode `13`/`17`/`18` DTCs with `NonCancellable` restore, verified by `SuzukiAndKlineCompatibilityTest`), whereas domestic units wired strictly to legacy **Pin 9 SDL** (`5V` Suzuki Data Link, `7812`/`15625` baud) cannot be reached by ELM327 hardware natively.
  - `MultiVehicleProtocolTest`: verified scripted end-to-end `RAW_KLINE_DIRECT` fallback probing across Honda PGM-FI Keihin (`Beat FI K81` live table `0x17`, Mode `01` PID mapping, `H07-2` blink DTCs, `0x60` clear), universal physical ISO-14230 `0x12` + `0100` NRC fallback to JOBD Mode `21` live polling, end-to-end `PidDiscoveryService` + `LivePollingEngine` live streaming (`0100`/`0120`/`0140` Honda PGM-FI, ISO-14230 Mode `01`, functional `0x33` -> physical Mode `21` with `3E` paused keepalive), and `GM_ALDL_OPEL_BLAZER` chatter+echo rejection plus live Mode 1 streaming.
  - Direct bench testing with physical BLE, USB OTG (FTDI/CH34x), and Wi-Fi dongles in the headless build environment remains pending; compatibility claims remain scoped to verified reports and deterministic JVM transport suites.
  - **Kingbolen & ThinkDiag Hardware Boundary**:
    - Generic **Kingbolen ELM327 v1.5 (`PIC18F25K80`)** interfaces support standard OBD-II & JOBD Pin 7 K-Line / CAN diagnostics.
    - Proprietary encrypted dongles (**Kingbolen Ediag / Ediag Mini / ThinkDiag / ThinkDiag 2**) and standalone handhelds (**Kingbolen YA/S-series**) use vendor firmware without an ELM327 `AT` command interface and are incompatible with third-party ELM327 apps.
    - True **OBD-1** connectors lacking OBD-II Pin 7 K-Line (`GM ALDL 8192` 12-pin, Honda 4-pin Keihin) require a **USB FTDI** (`Raw FTDI`) cable with the vehicle-specific breakout.
