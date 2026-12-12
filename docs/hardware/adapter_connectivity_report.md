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
   - Strips 2-byte FTDI modem-status headers from every USB bulk packet boundary (`stripFtdiModemStatus`)
   - Probes `[38400, 115200, 500000, 9600, 57600, 230400]` using non-resetting `ATI\r` validation (`UsbAutoBaudProber`) instead of slow `ATZ` resets
   - Direct K-Line can attempt a native UART break on supported CH340/CH341 variants. Adapters that reject break control or fail the KWP2000 handshake return a connection error. CH34x fast-init timing still requires a bench test.

4. **Wi-Fi TCP (`WifiTcpTransport`, `WifiEndpointValidator`)**
   - Default host/port presets `192.168.0.10:35000` and `192.168.4.1:35000` with strict input validation
   - Queries `ConnectivityManager` for active `TRANSPORT_WIFI` `Network` without requiring `NET_CAPABILITY_INTERNET` or `NET_CAPABILITY_VALIDATED`, creating sockets via `wifiNetwork.socketFactory.createSocket()` so Android does not route local no-internet OBD Wi-Fi AP traffic over cellular data

## Verification Status

- **Automated JVM Verification (Passed)**:
  - `BleGattProfileTest`: verified all profile polarities, fallback filtering, and 20-byte chunking.
  - `ObdDeviceRankerTest`: verified OBD name heuristics and RSSI/paired sorting.
  - `ConnectionCoordinatorTest`: verified lifecycle states, intentional disconnect blocking unintended reconnect, transient failure recovery, capability verification (`ATQQ` fake-OK clone detection), and explicit `isSimulatedSession` isolation.
  - `UsbSerialChipAndAutoBaudTest`: verified VID/PID classification, FTDI/CH34x/CDC baud/line-coding math, FTDI 2-byte status stripping across multi-packet transfers, and `ATI\r` auto-baud probing rejecting binary noise.
  - `WifiEndpointAndTcpTransportTest`: verified endpoint validation rules and live localhost TCP socket exchange with simulated ELM327 `AT`/`0100` framing.
- **Field Hardware Feedback & Physical Limits**:
  - **Daihatsu Gran Max 1.3 (2023 non-VVTi)**: Field-tested over Bluetooth Classic ELM327 (`K-Line`), connecting and streaming sensor telemetry (`v0.2.3` added single-ECU `ATST28` fast polling + `20 ms` Balanced cycle delays to reduce inter-PID latency).
  - **Suzuki APV / Mega Carry (2018 G15A)**: Standard ELM327 adapters only communicate over OBD-II Pin 7 K-Line / CAN / J1850 and Pin 16 (`ATRV` voltage). Units exposing KWP2000 / Mode `21` on Pin 7 target the `JOBD Suzuki K-Line (Mode 21)` profile (scripted tests verified `21 00` block & `ATIB10`/`ATSH8111F1` sequences), whereas domestic units wired strictly to legacy **Pin 9 SDL** (`5V` Suzuki Data Link, `7812`/`15625` baud) cannot be reached by ELM327 hardware natively.
  - Direct bench testing with physical BLE, USB OTG, and Wi-Fi dongles in the headless build environment remains pending; compatibility claims remain scoped to verified reports and deterministic JVM transport suites.
