# Privacy Policy & Google Play Data Safety

## Offline-First Commitment

**kiviTunerOBD** is an offline-first OBD-II diagnostic and live monitoring application. It contains no analytics SDKs, no crash telemetry uploaders, no advertising networks, and no remote account or cloud synchronization services. The optional GitHub Releases update checker (toggleable in Settings) queries public GitHub Release metadata only when enabled and online while idle, without sending any personal, device, or vehicle data.

## Local Data Stored on Device

All user-entered and diagnostic data stays strictly in the application's private Android sandbox:

1. **Jetpack DataStore Preferences (`kivitunerobd_preferences`)**
   - Accent theme preset, measurement units (km/h vs mph, C vs F, kPa vs psi, km vs mi), preferred OBD protocol code, live polling rate preset, multi-PID batching toggle, pinned PIDs, and retention policy.
2. **Local SQLite WAL Database (`kivituner_obd.db`)**
   - Vehicle Garage entries (manufacturer, model, year, engine notes, and optional VIN / Calibration ID / CVN read from ECU Mode 09).
   - Paired/used OBD adapter descriptors (transport type, display name, MAC/VID:PID/host, firmware string).
   - Saved diagnostic scan summaries, DTC records (`03`/`07`/`0A`), readiness snapshots, formatted plain-text reports, and recorded live PID telemetry samples.

Cloud backup and device-to-device transfer are explicitly disabled (`android:allowBackup="false"`, `data_extraction_rules.xml`, and `backup_rules.xml` excluding databases, preferences, and files).

## User-Controlled Exports & Deletion

- **Plain-text report sharing** (`Intent.ACTION_SEND`) and **timestamp-aligned CSV export** (Android SAF `CreateDocument`) only run when explicitly triggered by the user to a user-selected target.
- Users can delete individual saved vehicles, delete individual sessions, apply automated retention pruning (`30 days`, `90 days`, or `50 sessions`), or purge all stored diagnostic and telemetry history inside **Settings -> Storage & CSV Export**.
- Simulated sessions always carry explicit `SIMULATED` badges and disclaimers in reports and CSV rows (`simulated=true`) so bench data is never confused with a real vehicle.

## Android Permission Justifications

| Permission | API Scope | Why Requested | When Requested |
| :--- | :--- | :--- | :--- |
| `BLUETOOTH_SCAN` (`neverForLocation`) | Android 12+ (API 31+) | Discover nearby Bluetooth Classic and BLE ELM327 adapters without deriving user location | Only when scanning in Settings |
| `BLUETOOTH_CONNECT` | Android 12+ (API 31+) | List paired adapters and open RFCOMM / BLE GATT connections | Only when opening BT Classic or BLE adapter dialogs |
| `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION` | Android <= 11 (API <= 30) | Required by legacy Android Bluetooth Classic and BLE scan APIs (`maxSdkVersion="30"`) | Only when scanning on Android <= 11 |
| `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE` | All supported APIs | Locate the active `TRANSPORT_WIFI` `Network` to bind local ELM327 TCP sockets without falling back to cellular data | Only when using Wi-Fi TCP adapter mode |
| `INTERNET` | All supported APIs | Open local TCP `Socket` connections to Wi-Fi/DoIP OBD adapters and fetch public GitHub Releases metadata/APKs in **Settings -> App Updates** (toggleable; zero personal or vehicle data sent) | Install-time normal permission; cleartext HTTP traffic disabled |
| `REQUEST_INSTALL_PACKAGES` | Android 8.0+ (API 26+) | Allow Android's system package installer to verify and apply signed GitHub Release APKs downloaded by the user in **Settings -> App Updates** (for direct GitHub distribution; omitted when packaging Google Play flavor builds) | Only when user grants "Allow from this source" to install an update |
| Android USB Host (`usb.host` feature + runtime dialog) | All supported APIs | Access attached USB OTG FTDI/CP210x/CH34x/PL2303/CDC-ACM adapters via `UsbManager.requestPermission` | Only when user connects a USB OTG adapter |

## Google Play Data Safety Form Summary

- **Does your app collect or share any of the required user data types?** **No.** All vehicle identity, diagnostic trouble codes, and telemetry stay locally on the user's device unless exported directly by the user via system share/file picker dialogs.
- **Is all user data collected by your app encrypted in transit?** Not applicable (no developer servers or third-party data collection endpoints exist).
- **Do you provide a way for users to request that their data be deleted?** **Yes.** Users can delete individual items or clear all local history inside the app at any time, or uninstall the app to remove all sandbox storage permanently.
