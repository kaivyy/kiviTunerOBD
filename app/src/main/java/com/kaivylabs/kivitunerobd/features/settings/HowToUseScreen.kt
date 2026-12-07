package com.kaivylabs.kivitunerobd.features.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaivylabs.kivitunerobd.core.model.AppLanguage
import com.kaivylabs.kivitunerobd.design.components.KiviPrimaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSecondaryButton
import com.kaivylabs.kivitunerobd.design.components.KiviSubpageScaffold
import com.kaivylabs.kivitunerobd.design.i18n.LocalAppLanguage
import com.kaivylabs.kivitunerobd.design.i18n.kiviText
import com.kaivylabs.kivitunerobd.design.i18n.localizedText
import com.kaivylabs.kivitunerobd.design.icons.KiviIcons
import com.kaivylabs.kivitunerobd.design.theme.KiviShapes
import com.kaivylabs.kivitunerobd.design.theme.KiviTheme
import com.kaivylabs.kivitunerobd.design.theme.KiviTypography
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class HowToIllustrationKind {
    OBD_PORT,
    IGNITION_ON,
    ADAPTER_CONNECT,
    MULTI_PROTOCOL_ADAPTERS,
    LIVE_DASHBOARD,
    DTC_DIAGNOSTICS,
    RECORD_EXPORT
}

internal data class HowToStepSpec(
    val number: String,
    val title: String,
    val summary: String,
    val bullets: List<String>,
    val tip: String,
    val illustration: HowToIllustrationKind
)

internal data class TroubleshootingGuideItem(
    val id: String,
    val title: String,
    val solution: String
)

internal data class FeatureGuideItem(
    val id: String,
    val title: String,
    val badge: String,
    val description: String
)

internal data class VehicleSupportGuideItem(
    val id: String,
    val title: String,
    val protocolBadge: String,
    val adapterRequired: String,
    val summary: String
)

internal fun howToUseVehicleGuides(language: AppLanguage): List<VehicleSupportGuideItem> = listOf(
    VehicleSupportGuideItem(
        id = "obd2_standard",
        title = localizedText(language, "Passenger Cars (OBD-II / EOBD)", "Mobil Umum (OBD-II / EOBD)"),
        protocolBadge = "CAN / ISO 9141 / KWP / J1850",
        adapterRequired = "ELM327 (BT / BLE / USB / Wi-Fi)",
        summary = localizedText(
            language,
            "Most ~2001+ European/US/modern Asian vehicles. Works out-of-the-box using Standard OBD-II Auto (Modes 01-0A).",
            "Umum pada mobil ~2001+ dan mobil modern. Langsung terbaca dengan profil Standar OBD-II Otomatis (Mode 01-0A)."
        )
    ),
    VehicleSupportGuideItem(
        id = "jobd_japan",
        title = localizedText(language, "JOBD Japanese Cars (~2000-2013)", "JOBD Mobil Jepang (~2000-2013)"),
        protocolBadge = "K-Line KWP2000 / Mode 21",
        adapterRequired = "ELM327 v1.5 (PIC18F25K80)",
        summary = localizedText(
            language,
            "Older JDM / Indonesian Toyota (Avanza/Innova/Vios), Daihatsu (Xenia/Terios), Suzuki, Honda & Nissan. Pick a JOBD profile to apply ATIB/ATIIA/ATSH init and Mode 21xx polling.",
            "Untuk Toyota/Daihatsu, Suzuki, Honda, dan Nissan pra-OBD2 penuh di Indonesia. Pilih profil JOBD untuk init ATIB/ATIIA/ATSH otomatis & polling Mode 21xx."
        )
    ),
    VehicleSupportGuideItem(
        id = "gm_aldl_blazer",
        title = localizedText(language, "Opel Blazer & GM OBD-I", "Opel Blazer & GM OBD-I (Pra-OBD2)"),
        protocolBadge = "GM ALDL 8192 baud + .ADX",
        adapterRequired = localizedText(language, "USB FTDI ALDL Cable (No ELM327)", "Kabel USB FTDI ALDL (Bukan ELM327)"),
        summary = localizedText(
            language,
            "Opel Blazer SOHC/DOHC 2.2L GM Delco ECMs do not use ELM327. Select 'Opel Blazer / GM ALDL 8192' + Raw FTDI USB mode, optionally import a TunerPro .adx file.",
            "Opel Blazer SOHC/DOHC memakai ECM GM Delco 8192 baud. Pilih profil 'Opel Blazer / GM ALDL 8192', aktifkan mode Raw FTDI di USB OTG, dan opsional impor file .adx."
        )
    ),
    VehicleSupportGuideItem(
        id = "uds_ev",
        title = localizedText(language, "Modern UDS, Hybrid & EV", "Mobil Modern, Hybrid & Listrik (EV)"),
        protocolBadge = "ISO 14229 UDS / J1979-2/3 / OBDb",
        adapterRequired = "CAN ELM327 / USB / BLE + OBDb JSON",
        summary = localizedText(
            language,
            "Reads 3-byte UDS DTCs (0x19), extended DIDs (0x22) for HV Battery SoC, SoH, Pack Voltage, Current, Cell Min/Max, plus imported OBDb signalsets/v3 JSON profiles.",
            "Membaca DTC UDS 3-byte (0x19), DID (0x22) baterai HV EV (SoC, SoH, Tegangan, Arus, Suhu, Sel Min/Maks), serta mendukung impor profil JSON komunitas OBDb."
        )
    ),
    VehicleSupportGuideItem(
        id = "motorcycles",
        title = localizedText(language, "Motorcycles (Euro 5+ & K-Line)", "Sepeda Motor (Euro 5+ & Injeksi Lama)"),
        protocolBadge = "ISO 19689 6-Pin / KWP2000",
        adapterRequired = localizedText(language, "3/4/6-Pin Breakout + ELM327 / USB KKL", "Kabel Soket Motor 3/4/6-Pin + ELM327 / USB KKL"),
        summary = localizedText(
            language,
            "Euro 5+ bikes (Honda, Yamaha, Suzuki, Kawasaki, KTM) connect cleanly via 6-pin ISO 19689 -> ELM327; older K-Line bikes use Direct USB KKL (10400 baud fast-init).",
            "Motor Euro 5+ terhubung memakai kabel 6-pin ISO 19689 -> ELM327; motor K-Line lebih tua memakai mode USB K-Line Langsung (10400 baud fast-init)."
        )
    ),
    VehicleSupportGuideItem(
        id = "j1939_doip",
        title = localizedText(language, "Heavy-Duty Trucks & DoIP Ethernet", "Truk/Diesel Berat (J1939) & DoIP Modern"),
        protocolBadge = "SAE J1939-73 / ISO 13400 DoIP",
        adapterRequired = "ELM327 (J1939) or LAN / USB Ethernet (DoIP)",
        summary = localizedText(
            language,
            "Commercial diesels decode J1939 PGN telemetry (RPM, Oil/Boost Pressure, 24V) & DM1/DM2 SPN/FMI faults. 2020+ DoIP vehicles connect over Wi-Fi/ENET UDP/TCP port 13400.",
            "Truk/bus komersial membaca PGN J1939 (RPM, Oli, Turbo, 24V) & kode DM1/DM2 SPN/FMI. Mobil DoIP 2020+ terhubung lewat Wi-Fi/ENET port 13400."
        )
    )
)

internal fun howToUseFeatures(language: AppLanguage): List<FeatureGuideItem> = listOf(
    FeatureGuideItem(
        id = "dashboard",
        title = localizedText(language, "Dashboard (Home)", "Dashboard (Beranda)"),
        badge = "RPM / Sensor",
        description = localizedText(
            language,
            "Displays the glowing 0-8k tachometer needle with speed, coolant temp (ECT), intake air (IAT), battery voltage, short/long fuel trims, MAP, MAF, TPS, and quick vehicle & DTC status cards.",
            "Menampilkan jarum tachometer 0-8 rb RPM beserta kecepatan, suhu air radiator (ECT), udara masuk (IAT), tegangan aki, koreksi BBM (STFT/LTFT), MAP, MAF, TPS, serta ringkasan kendaraan dan DTC."
        )
    ),
    FeatureGuideItem(
        id = "live_data",
        title = "Live Data",
        badge = "List / Graph / Dial",
        description = localizedText(
            language,
            "Shows every PID supported by your ECU in 4 views: List (with Min/Avg/Max and sparklines), multi-line Graph, Arc/Bar Gauges, and SQLite Record. Includes search, category filter, and PID pinning for faster polling.",
            "Menampilkan semua PID yang didukung ECU dalam 4 mode: Daftar (Min/Rata/Maks & grafik mini), Grafik multi-garis, Dial Busur/Batang, dan Rekam SQLite. Dilengkapi cari PID, filter kategori, dan sematkan PID."
        )
    ),
    FeatureGuideItem(
        id = "diagnostics",
        title = localizedText(language, "Diagnostics (Modes 01-0A)", "Diagnostik (Mode 01-0A)"),
        badge = "DTC / Emission",
        description = localizedText(
            language,
            "Read Stored (03), Pending (07), and Permanent (0A) trouble codes, erase codes (04), inspect Freeze Frame (02), Readiness Monitors (0101/0141), CAN On-Board Tests (06), Legacy O2 Tests (05), Share Reports, and browse Scan History.",
            "Membaca DTC Tersimpan (03), Tertunda (07), dan Permanen (0A), hapus DTC (04), melihat Freeze Frame (02), Monitor Kesiapan Emisi (0101/0141), Uji On-Board CAN (06), Uji O2 non-CAN (05), Bagikan Laporan, dan Riwayat Scan."
        )
    ),
    FeatureGuideItem(
        id = "vehicle",
        title = localizedText(language, "Vehicle Garage & ECU Info", "Garasi Kendaraan & Info ECU"),
        badge = "VIN / Mode 09",
        description = localizedText(
            language,
            "Store multiple vehicle profiles offline, read Mode 09 VIN, Calibration ID, CVN, ECU Name, IPT counters, OBD standard (011C), fuel type (0151), and decode ISO 3779 VIN year and manufacturer offline.",
            "Menyimpan profil kendaraan secara offline, membaca Mode 09 VIN, Calibration ID, CVN, Nama ECU, IPT, standar OBD (011C), bahan bakar (0151), serta membaca tahun dan merek dari VIN secara offline."
        )
    ),
    FeatureGuideItem(
        id = "settings",
        title = localizedText(language, "Settings, Anti-Bloat & Protocols", "Pengaturan, Anti-Bloat & Protokol"),
        badge = "SQLite v3",
        description = localizedText(
            language,
            "Select Vehicle & Protocol Profiles (OBD-II, JOBD, UDS/EV, GM ALDL, J1939, DoIP), import .adx or OBDb JSON definitions, tune polling speed, switch Language (EN/ID saved in SQLite), and compact SQLite WAL storage anytime.",
            "Pilih Profil Kendaraan & Protokol (OBD-II, JOBD, UDS/EV, GM ALDL, J1939, DoIP), impor definisi .adx / OBDb JSON, atur polling, ganti Bahasa (EN/ID tersimpan permanen di SQLite), serta padatkan SQLite anti-bloat."
        )
    ),
    FeatureGuideItem(
        id = "connection_diag",
        title = localizedText(language, "Connection Diagnostics & Simulator", "Diagnostik Koneksi & Simulator"),
        badge = "ATQQ / Demo",
        description = localizedText(
            language,
            "Adapter Check verifies firmware, Pin-16 voltage, active ECU protocol, AT command latency, and ATQQ clone detection. Includes 10 offline simulators covering CAN, JOBD K-Line, EV ZEVonUDS, Opel Blazer ALDL, Truck J1939, and DoIP Ethernet.",
            "Cek Adaptor menampilkan firmware, tegangan Pin-16, protokol aktif, jejak latensi AT, dan deteksi kloningan ATQQ. Dilengkapi 10 profil simulator offline termasuk JOBD, Mobil Listrik EV, Opel Blazer ALDL, Truk J1939, dan DoIP."
        )
    )
)

internal fun howToUseSteps(language: AppLanguage): List<HowToStepSpec> = listOf(
    HowToStepSpec(
        number = "01",
        title = localizedText(
            language,
            "Locate & Plug In OBD-II Port",
            "Temukan & Pasang Port OBD-II"
        ),
        summary = localizedText(
            language,
            "Insert your ELM327 adapter firmly into the 16-pin J1962 connector under the driver-side dashboard.",
            "Colokkan adaptor ELM327 secara pas ke konektor OBD-II 16-pin di bawah dasbor sisi pengemudi."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Umumnya berada dekat kolom kemudi, kotak sekring, atau di balik penutup konsol bawah.",
                "Pastikan LED daya pada adaptor menyala (Pin 16 menyuplai daya baterai 12V)."
            )
        } else {
            listOf(
                "Usually found near the steering column, fuse cover, or lower center console.",
                "Verify the adapter power LED turns on (Pin 16 supplies 12V battery power)."
            )
        },
        tip = localizedText(
            language,
            "No physical adapter yet? Try the built-in Protocol Simulator in Connection Diagnostics.",
            "Belum punya adaptor fisik? Gunakan Simulator Protokol bawaan di Diagnostik Koneksi."
        ),
        illustration = HowToIllustrationKind.OBD_PORT
    ),
    HowToStepSpec(
        number = "02",
        title = localizedText(
            language,
            "Turn Ignition to ON (KOEO / Engine Running)",
            "Putar Kunci Kontak ke Posisi ON"
        ),
        summary = localizedText(
            language,
            "Wake up the vehicle ECU bus before connecting so kiviTunerOBD can detect your protocol.",
            "Aktifkan ECU kendaraan terlebih dahulu agar kiviTunerOBD dapat mendeteksi protokol bus mobil."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Posisi ON (kunci kontak aktif / tombol Start tanpa injak rem) sudah cukup untuk membaca kode DTC.",
                "Nyalakan mesin kendaraan jika ingin memantau RPM, aliran udara MAF, dan sensor dinamis."
            )
        } else {
            listOf(
                "Ignition ON (dashboard lights on, engine off) is sufficient for reading trouble codes and readiness.",
                "Start the engine to observe live RPM, MAF airflow, fuel trims, and charging voltage."
            )
        },
        tip = localizedText(
            language,
            "ACC mode alone rarely powers the engine ECU; always switch to ON.",
            "Posisi ACC saja umumnya belum menyalakan ECU mesin; pastikan sudah di posisi ON."
        ),
        illustration = HowToIllustrationKind.IGNITION_ON
    ),
    HowToStepSpec(
        number = "03",
        title = localizedText(
            language,
            "Pick Your Vehicle Protocol & Connect",
            "Pilih Profil Kendaraan & Hubungkan Adaptor"
        ),
        summary = localizedText(
            language,
            "Choose OBD-II, JOBD, UDS/EV, J1939, Opel Blazer ALDL, or DoIP under Settings -> Vehicle & Protocol Profile, then pair Bluetooth, USB OTG, or Wi-Fi/DoIP.",
            "Pilih profil OBD-II, JOBD, UDS/EV, J1939, Opel Blazer ALDL, atau DoIP di Pengaturan -> Profil Kendaraan & Protokol, lalu sambungkan Bluetooth, USB OTG, atau Wi-Fi/DoIP."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "ELM327 BT / BLE / Wi-Fi: cocok untuk mobil OBD-II, JOBD (v1.5 PIC18F25K80), EV/UDS, Motor Euro 5 (6-pin) & Truk J1939.",
                "USB FTDI Raw (ALDL 8192 / KKL): khusus Opel Blazer, mobil pra-OBD2, & motor K-Line (bukan lewat ELM327).",
                "DoIP Ethernet/Wi-Fi: pindai UDP/TCP port 13400 untuk mobil generasi terbaru."
            )
        } else {
            listOf(
                "ELM327 BT / BLE / Wi-Fi: works for OBD-II cars, JOBD (use PIC18F25K80 v1.5), EV/UDS, Euro 5 Bikes & J1939 Trucks.",
                "USB FTDI Raw (ALDL 8192 / KKL): required for Opel Blazer GM ALDL and non-OBD2 K-Line cables.",
                "DoIP Ethernet/Wi-Fi: connects via UDP/TCP port 13400 for modern Ethernet gateways."
            )
        },
        tip = localizedText(
            language,
            "No cable handy? Open Connection Diagnostics to test all 10 vehicle simulators offline.",
            "Belum ada kabel? Buka Diagnostik Koneksi untuk menguji semua 10 simulator kendaraan secara offline."
        ),
        illustration = HowToIllustrationKind.MULTI_PROTOCOL_ADAPTERS
    ),
    HowToStepSpec(
        number = "04",
        title = localizedText(
            language,
            "Monitor Dashboard & Live Data",
            "Pantau Dashboard & Live Data"
        ),
        summary = localizedText(
            language,
            "Watch real-time tachometer RPM, ECT, IAT, voltage, fuel trims, and custom sensor graphs.",
            "Lihat RPM tachometer real-time, suhu ECT, IAT, tegangan aki, koreksi BBM, serta grafik sensor."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Tab Dashboard menampilkan indikator utama dan kartu sensor yang disesuaikan otomatis.",
                "Tab Live Data menyediakan mode Daftar, Grafik, Dial Gauge, dan pencarian cepat PID (ketuk untuk pin)."
            )
        } else {
            listOf(
                "The Dashboard tab displays the tachometer, voltage, fuel trims, and coolant/intake cards.",
                "Live Data supports List, Graph, and Gauge modes with PID search, category filter, and pin focus."
            )
        },
        tip = localizedText(
            language,
            "Pin 2-4 priority sensors in Live Data so polling updates faster for those gauges.",
            "Sematkan (pin) 2-4 sensor prioritas di Live Data agar pembaruan datanya lebih cepat."
        ),
        illustration = HowToIllustrationKind.LIVE_DASHBOARD
    ),
    HowToStepSpec(
        number = "05",
        title = localizedText(
            language,
            "Scan & Clear Trouble Codes (DTC)",
            "Pindai & Hapus Kode Kerusakan (DTC)"
        ),
        summary = localizedText(
            language,
            "Read Stored (Mode 03), Pending (Mode 07), and Permanent (Mode 0A) fault codes across ECUs.",
            "Baca kode kesalahan Tersimpan (Mode 03), Tertunda (Mode 07), dan Permanen (Mode 0A) dari semua ECU."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Gunakan Freeze Frame (Mode 02) untuk melihat kondisi mesin saat kode error tercatat.",
                "Periksa Readiness Monitor (Mode 01) serta Mode 06 / Mode 05 sebelum uji emisi.",
                "Gunakan Hapus DTC (Mode 04) hanya setelah perbaikan selesai dan mesin tidak menyala penuh (KOEO)."
            )
        } else {
            listOf(
                "Open Freeze Frame (Mode 02) to inspect engine conditions captured when the fault appeared.",
                "Check Readiness Monitor (Mode 01), Mode 06, and Mode 05 to confirm emission monitor status.",
                "Run Clear DTCs (Mode 04) with ignition ON and engine off after completing repairs."
            )
        },
        tip = localizedText(
            language,
            "Permanent DTCs (Mode 0A) cannot be erased manually; the ECU clears them after verified drive cycles.",
            "Kode DTC Permanen (Mode 0A) tidak bisa dihapus paksa; ECU menghapusnya otomatis setelah siklus berkendara normal."
        ),
        illustration = HowToIllustrationKind.DTC_DIAGNOSTICS
    ),
    HowToStepSpec(
        number = "06",
        title = localizedText(
            language,
            "Record, Replay & Share Reports",
            "Rekam, Putar Ulang & Bagikan Laporan"
        ),
        summary = localizedText(
            language,
            "Save live telemetry runs to local SQLite storage, replay graphs, or export CSV & text reports.",
            "Simpan rekaman sensor ke SQLite lokal, putar ulang grafik perjalanan, atau ekspor CSV & laporan teks."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Buka Live Data -> Rekam untuk menyimpan log perjalanan lengkap ke database offline.",
                "Buka Diagnostik -> Riwayat Scan untuk meninjau DTC lama, memutar ulang, atau mengekspor CSV."
            )
        } else {
            listOf(
                "Switch to Live Data -> Record to log aligned multi-PID telemetry frames offline.",
                "Visit Diagnostics -> Scan History to review past scans, play back drives, or export CSV files."
            )
        },
        tip = localizedText(
            language,
            "Configure auto-retention (30 days / 90 days / 50 sessions) anytime in Settings -> Storage.",
            "Atur pembersihan otomatis (30 hari / 90 hari / 50 sesi) kapan saja di Pengaturan -> Penyimpanan."
        ),
        illustration = HowToIllustrationKind.RECORD_EXPORT
    )
)

internal fun howToUseTroubleshooting(language: AppLanguage): List<TroubleshootingGuideItem> = listOf(
    TroubleshootingGuideItem(
        id = "no_data",
        title = localizedText(
            language,
            "JOBD or older car returns NO DATA",
            "Mobil JOBD / mobil tua menampilkan NO DATA"
        ),
        solution = localizedText(
            language,
            "Ensure ignition is fully ON (not ACC). For Japanese JOBD models (Toyota/Daihatsu/Suzuki/Nissan), switch Settings -> Vehicle & Protocol Profile to the matching JOBD preset (uses ATIB96/ATIIA13/ATSH init & Mode 21). Use a genuine PIC18F25K80 ELM327 v1.5 rather than stripped v2.1 clones.",
            "Pastikan kunci kontak ON penuh. Untuk mobil Jepang JOBD (Toyota/Daihatsu/Suzuki/Nissan), pilih preset JOBD di Pengaturan -> Profil Kendaraan & Protokol agar init ATIB/ATIIA/ATSH dan Mode 21 aktif. Disarankan memakai adaptor ELM327 v1.5 chip PIC18F25K80, hindari clone murah v2.1."
        )
    ),
    TroubleshootingGuideItem(
        id = "opel_blazer",
        title = localizedText(
            language,
            "Opel Blazer / GM OBD-I (12-Pin ALDL) setup",
            "Cara pakai di Opel Blazer / GM OBD-I (ALDL 12-Pin)"
        ),
        solution = localizedText(
            language,
            "Generic Bluetooth/Wi-Fi ELM327 dongles cannot speak 8192 baud ALDL. Connect a USB FTDI ALDL 8192 baud cable via USB OTG, open Settings -> Vehicle & Protocol Profile -> Opel Blazer / GM ALDL 8192 (optionally import your .adx file), then open Settings -> USB OTG -> Raw FTDI (ALDL / KKL) and tap Connect.",
            "Dongle ELM327 biasa tidak bisa membaca protokol 8192 baud ALDL. Gunakan kabel USB FTDI ALDL via OTG, pilih Profil Opel Blazer / GM ALDL 8192 (dan opsional impor file .adx), lalu di Pengaturan -> USB OTG pilih mode Raw FTDI (ALDL / KKL) -> 8192 baud dan hubungkan."
        )
    ),
    TroubleshootingGuideItem(
        id = "clone_adapter",
        title = localizedText(
            language,
            "Connection drops or SQLite storage grows over time",
            "Koneksi lambat atau cara menjaga memori SQLite tetap ringan"
        ),
        solution = localizedText(
            language,
            "For unstable clones, switch Polling Rate to Balanced/Battery Saver or disable Multi-PID Batching. To prevent database bloat, kiviTunerOBD defaults to 50-session retention, 500ms sample deduplication, 4 MB WAL cap, and provides a 1-tap 'Compact & Optimize SQLite' button in Settings -> Storage.",
            "Jika adaptor kloningan melambat, atur Kecepatan Polling ke Seimbang/Hemat atau matikan Multi-PID Batching. Untuk mencegah database membengkak, aplikasi otomatis membatasi WAL 4 MB, menghapus sampel kembar 500ms, dan menyediakan tombol Padatkan SQLite di Pengaturan -> Penyimpanan."
        )
    ),
    TroubleshootingGuideItem(
        id = "safety",
        title = localizedText(
            language,
            "Safe driving & fault clear notice",
            "Keselamatan berkendara & efek hapus DTC"
        ),
        solution = localizedText(
            language,
            "Always mount your phone securely and avoid operating diagnostics while driving. Clearing DTCs (Mode 04 / UDS 0x14) resets Freeze Frame and emission readiness counters.",
            "Pasang ponsel dengan aman dan jangan mengoperasikan fitur diagnostik sambil menyetir. Menghapus DTC (Mode 04 / UDS 0x14) juga mereset Freeze Frame dan status monitor kesiapan."
        )
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HowToUseScreen(
    onOpenConnectionDiagnostics: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    val steps = remember(language) { howToUseSteps(language) }
    val vehicleGuides = remember(language) { howToUseVehicleGuides(language) }
    val features = remember(language) { howToUseFeatures(language) }
    val faqItems = remember(language) { howToUseTroubleshooting(language) }
    var expandedFaqId by remember { mutableStateOf<String?>(null) }

    KiviSubpageScaffold(
        title = kiviText("How to Use", "Panduan Penggunaan"),
        subtitle = kiviText("Quick visual guide to kiviTunerOBD", "Panduan visual cepat kiviTunerOBD"),
        onBack = onBack,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Medium)
                .background(colors.surface)
                .border(1.dp, colors.border, KiviShapes.Medium)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = kiviText(
                    "Works with real ELM327 adapters and built-in offline simulator",
                    "Mendukung adaptor ELM327 fisik serta simulator offline bawaan"
                ),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "Follow 6 quick steps below to plug in, connect, monitor live telemetry, scan DTCs, and save logs.",
                    "Ikuti 6 langkah singkat berikut untuk memasang adaptor, menghubungkan ECU, memantau sensor, dan membaca DTC."
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("OBD-II", "JOBD", "UDS / EV", "Opel ALDL", "J1939", "Moto ISO", "DoIP").forEach { tag ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceSecondary)
                            .border(1.dp, colors.border, CircleShape)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = tag,
                            style = KiviTypography.caption,
                            color = colors.accentHighlight,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        steps.forEach { step ->
            HowToStepCard(step = step, language = language)
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = kiviText("Supported Vehicles & Required Adapters", "Kendaraan Didukung & Adaptor Wajib"),
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary
            )
            vehicleGuides.forEach { vg ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Medium)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = vg.title,
                            style = KiviTypography.cardTitle,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.activeCapsule)
                                .border(1.dp, colors.accent.copy(alpha = 0.45f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = vg.adapterRequired,
                                style = KiviTypography.caption.copy(fontSize = 10.sp),
                                color = colors.accentHighlight,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Text(
                        text = vg.protocolBadge,
                        style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.success
                    )
                    Text(
                        text = vg.summary,
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = kiviText("All App Menus & Functions", "Fungsi Setiap Menu & Bagian"),
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary
            )
            features.forEach { feature ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Medium)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = feature.title,
                            style = KiviTypography.cardTitle,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.activeCapsule)
                                .border(1.dp, colors.accent.copy(alpha = 0.5f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = feature.badge,
                                style = KiviTypography.caption.copy(fontSize = 10.sp),
                                color = colors.accentHighlight,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Text(
                        text = feature.description,
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = kiviText("Troubleshooting & Tips", "Tips & Pemecahan Masalah"),
                style = KiviTypography.sectionTitle,
                color = colors.textPrimary
            )
            faqItems.forEach { item ->
                val isExpanded = expandedFaqId == item.id
                val borderColor by animateColorAsState(
                    targetValue = if (isExpanded) colors.accent else colors.border,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    label = "faqBorder_${item.id}"
                )
                val chevronRotation by animateFloatAsState(
                    targetValue = if (isExpanded) 90f else 0f,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    label = "faqChevron_${item.id}"
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Small)
                        .background(colors.surface)
                        .border(1.dp, borderColor, KiviShapes.Small)
                        .clickable(role = Role.Button) {
                            expandedFaqId = if (isExpanded) null else item.id
                        }
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.title,
                            style = KiviTypography.cardTitle,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Icon(
                            imageVector = KiviIcons.ChevronRight,
                            contentDescription = null,
                            tint = if (isExpanded) colors.accentHighlight else colors.textSecondary,
                            modifier = Modifier
                                .size(16.dp)
                                .graphicsLayer { rotationZ = chevronRotation }
                        )
                    }

                    AnimatedVisibility(
                        visible = isExpanded,
                        enter = expandVertically(
                            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                            expandFrom = Alignment.Top
                        ) + fadeIn(animationSpec = tween(durationMillis = 180)),
                        exit = shrinkVertically(
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Top
                        ) + fadeOut(animationSpec = tween(durationMillis = 120))
                    ) {
                        Text(
                            text = item.solution,
                            style = KiviTypography.caption,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            KiviSecondaryButton(
                text = kiviText("Back", "Kembali"),
                onClick = onBack,
                modifier = Modifier.weight(1f)
            )
            KiviPrimaryButton(
                text = kiviText("Connection Diagnostics", "Diagnostik Koneksi"),
                onClick = onOpenConnectionDiagnostics,
                modifier = Modifier.weight(1.4f)
            )
        }
    }
}

@Composable
private fun HowToStepCard(
    step: HowToStepSpec,
    language: AppLanguage
) {
    val colors = KiviTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(KiviShapes.Medium)
            .background(colors.surface)
            .border(1.dp, colors.border, KiviShapes.Medium)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.activeCapsule)
                    .border(1.dp, colors.accent, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = step.number,
                    style = KiviTypography.caption.copy(fontWeight = FontWeight.Bold),
                    color = colors.accentHighlight,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Text(
                text = step.title,
                style = KiviTypography.cardTitle,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        HowToIllustrationFrame(kind = step.illustration, language = language)

        Text(
            text = step.summary,
            style = KiviTypography.body,
            color = colors.textPrimary
        )

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            step.bullets.forEach { line ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(colors.accentHighlight)
                    )
                    Text(
                        text = line,
                        style = KiviTypography.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(KiviShapes.Small)
                .background(colors.surfaceSecondary)
                .border(1.dp, colors.border, KiviShapes.Small)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = step.tip,
                style = KiviTypography.caption,
                color = colors.accentHighlight
            )
        }
    }
}

@Composable
private fun HowToIllustrationFrame(
    kind: HowToIllustrationKind,
    language: AppLanguage
) {
    val colors = KiviTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(136.dp)
            .clip(KiviShapes.Small)
            .background(colors.background)
            .border(1.dp, colors.border, KiviShapes.Small)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val gridStep = 24.dp.toPx()
            var gx = gridStep
            while (gx < w) {
                drawLine(
                    color = colors.border.copy(alpha = 0.22f),
                    start = Offset(gx, 0f),
                    end = Offset(gx, h),
                    strokeWidth = 1f
                )
                gx += gridStep
            }
            var gy = gridStep
            while (gy < h) {
                drawLine(
                    color = colors.border.copy(alpha = 0.22f),
                    start = Offset(0f, gy),
                    end = Offset(w, gy),
                    strokeWidth = 1f
                )
                gy += gridStep
            }

            when (kind) {
                HowToIllustrationKind.OBD_PORT -> drawObdPortDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
                HowToIllustrationKind.IGNITION_ON -> drawIgnitionDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
                HowToIllustrationKind.ADAPTER_CONNECT -> drawAdapterConnectDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
                HowToIllustrationKind.MULTI_PROTOCOL_ADAPTERS -> drawMultiProtocolDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
                HowToIllustrationKind.LIVE_DASHBOARD -> drawDashboardDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    track = colors.trackInactive
                )
                HowToIllustrationKind.DTC_DIAGNOSTICS -> drawDtcDiagram(
                    accent = colors.accent,
                    warning = colors.warning,
                    danger = colors.danger,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
                HowToIllustrationKind.RECORD_EXPORT -> drawRecordExportDiagram(
                    accent = colors.accent,
                    highlight = colors.accentHighlight,
                    success = colors.success,
                    surface = colors.surfaceSecondary,
                    border = colors.controlBorder
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (kind) {
                HowToIllustrationKind.OBD_PORT -> {
                    DiagramChip("J1962 16-Pin", colors.textSecondary)
                    DiagramChip("Pin 16 +12V", colors.success)
                }
                HowToIllustrationKind.IGNITION_ON -> {
                    DiagramChip("LOCK  ACC  ON  START", colors.textSecondary)
                    DiagramChip("ECU ON", colors.accentHighlight)
                }
                HowToIllustrationKind.ADAPTER_CONNECT -> {
                    DiagramChip("ELM327", colors.textSecondary)
                    DiagramChip(localizedText(language, "Paired Link", "Terhubung"), colors.success)
                }
                HowToIllustrationKind.MULTI_PROTOCOL_ADAPTERS -> {
                    DiagramChip("ELM327 / FTDI ALDL / KKL", colors.textSecondary)
                    DiagramChip("CAN / JOBD / DoIP", colors.accentHighlight)
                }
                HowToIllustrationKind.LIVE_DASHBOARD -> {
                    DiagramChip("RPM / ECT / IAT", colors.accentHighlight)
                    DiagramChip("Live PID", colors.success)
                }
                HowToIllustrationKind.DTC_DIAGNOSTICS -> {
                    DiagramChip("Mode 03 / 07 / 0A", colors.warning)
                    DiagramChip("MIL + Freeze", colors.danger)
                }
                HowToIllustrationKind.RECORD_EXPORT -> {
                    DiagramChip("SQLite WAL", colors.accentHighlight)
                    DiagramChip("CSV / Playback", colors.success)
                }
            }
        }
    }
}

@Composable
private fun DiagramChip(text: String, textColor: Color) {
    val colors = KiviTheme.colors
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surface.copy(alpha = 0.9f))
            .border(1.dp, colors.border, CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = KiviTypography.caption.copy(fontSize = 10.sp),
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun DrawScope.drawObdPortDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    border: Color
) {
    val cx = size.width * 0.42f
    val cy = size.height * 0.44f
    val topHalf = 48.dp.toPx()
    val botHalf = 38.dp.toPx()
    val halfH = 22.dp.toPx()

    val trap = Path().apply {
        moveTo(cx - topHalf, cy - halfH)
        lineTo(cx + topHalf, cy - halfH)
        lineTo(cx + botHalf, cy + halfH)
        lineTo(cx - botHalf, cy + halfH)
        close()
    }
    drawPath(trap, color = surface)
    drawPath(trap, color = border, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))

    for (col in 0 until 8) {
        val x = cx - 31.dp.toPx() + col * 8.8.dp.toPx()
        drawCircle(
            color = if (col == 7) success else highlight.copy(alpha = 0.7f),
            radius = 2.1.dp.toPx(),
            center = Offset(x, cy - 8.dp.toPx())
        )
        drawCircle(
            color = if (col == 3 || col == 4) accent else border,
            radius = 2.1.dp.toPx(),
            center = Offset(x, cy + 8.dp.toPx())
        )
    }

    val dongleX = cx + 64.dp.toPx()
    drawLine(
        color = accent,
        start = Offset(dongleX - 18.dp.toPx(), cy),
        end = Offset(cx + 42.dp.toPx(), cy),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round
    )
    drawRoundRect(
        color = surface,
        topLeft = Offset(dongleX - 4.dp.toPx(), cy - 17.dp.toPx()),
        size = Size(44.dp.toPx(), 34.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(dongleX - 4.dp.toPx(), cy - 17.dp.toPx()),
        size = Size(44.dp.toPx(), 34.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.6.dp.toPx())
    )
    drawCircle(color = success, radius = 3.5.dp.toPx(), center = Offset(dongleX + 26.dp.toPx(), cy - 5.dp.toPx()))
}

private fun DrawScope.drawIgnitionDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    border: Color
) {
    val leftCx = size.width * 0.30f
    val cy = size.height * 0.45f
    val r = 28.dp.toPx()
    drawCircle(color = surface, radius = r, center = Offset(leftCx, cy))
    drawCircle(color = border, radius = r, center = Offset(leftCx, cy), style = Stroke(width = 2.dp.toPx()))

    listOf(-150f, -110f, -60f, -20f).forEachIndexed { idx, deg ->
        val rad = deg * (PI / 180.0)
        val dotColor = if (idx == 2) accent else border
        drawCircle(
            color = dotColor,
            radius = if (idx == 2) 3.5.dp.toPx() else 2.2.dp.toPx(),
            center = Offset(
                leftCx + ((r + 7.dp.toPx()) * cos(rad)).toFloat(),
                cy + ((r + 7.dp.toPx()) * sin(rad)).toFloat()
            )
        )
    }

    val keyRad = (-60.0) * (PI / 180.0)
    drawLine(
        color = highlight,
        start = Offset(
            leftCx - (10.dp.toPx() * cos(keyRad)).toFloat(),
            cy - (10.dp.toPx() * sin(keyRad)).toFloat()
        ),
        end = Offset(
            leftCx + (17.dp.toPx() * cos(keyRad)).toFloat(),
            cy + (17.dp.toPx() * sin(keyRad)).toFloat()
        ),
        strokeWidth = 4.dp.toPx(),
        cap = StrokeCap.Round
    )

    val ecuX = size.width * 0.64f
    drawLine(
        color = accent,
        start = Offset(leftCx + r + 10.dp.toPx(), cy),
        end = Offset(ecuX - 8.dp.toPx(), cy),
        strokeWidth = 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
    )
    drawRoundRect(
        color = surface,
        topLeft = Offset(ecuX, cy - 20.dp.toPx()),
        size = Size(54.dp.toPx(), 40.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        color = success,
        topLeft = Offset(ecuX, cy - 20.dp.toPx()),
        size = Size(54.dp.toPx(), 40.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.6.dp.toPx())
    )
    for (p in 0 until 3) {
        val py = cy - 10.dp.toPx() + p * 10.dp.toPx()
        drawLine(color = highlight, start = Offset(ecuX + 54.dp.toPx(), py), end = Offset(ecuX + 62.dp.toPx(), py), strokeWidth = 2.dp.toPx())
    }
}

private fun DrawScope.drawAdapterConnectDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    border: Color
) {
    val cy = size.height * 0.44f
    val phoneX = size.width * 0.24f
    drawRoundRect(
        color = surface,
        topLeft = Offset(phoneX - 18.dp.toPx(), cy - 28.dp.toPx()),
        size = Size(36.dp.toPx(), 56.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        color = border,
        topLeft = Offset(phoneX - 18.dp.toPx(), cy - 28.dp.toPx()),
        size = Size(36.dp.toPx(), 56.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.8.dp.toPx())
    )
    drawCircle(color = highlight, radius = 3.dp.toPx(), center = Offset(phoneX, cy + 18.dp.toPx()))

    val dongleX = size.width * 0.76f
    drawRoundRect(
        color = surface,
        topLeft = Offset(dongleX - 24.dp.toPx(), cy - 18.dp.toPx()),
        size = Size(48.dp.toPx(), 36.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(dongleX - 24.dp.toPx(), cy - 18.dp.toPx()),
        size = Size(48.dp.toPx(), 36.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.8.dp.toPx())
    )
    drawCircle(color = success, radius = 3.5.dp.toPx(), center = Offset(dongleX + 10.dp.toPx(), cy - 6.dp.toPx()))

    val midX = (phoneX + dongleX) / 2f
    drawLine(
        color = highlight.copy(alpha = 0.7f),
        start = Offset(phoneX + 24.dp.toPx(), cy),
        end = Offset(dongleX - 30.dp.toPx(), cy),
        strokeWidth = 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
    )
    drawArc(
        color = accent,
        startAngle = -50f,
        sweepAngle = 100f,
        useCenter = false,
        topLeft = Offset(midX - 14.dp.toPx(), cy - 14.dp.toPx()),
        size = Size(28.dp.toPx(), 28.dp.toPx()),
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    )
}

private fun DrawScope.drawMultiProtocolDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    border: Color
) {
    val cy = size.height * 0.44f
    val cardW = size.width * 0.24f
    val cardH = 44.dp.toPx()
    val xs = listOf(size.width * 0.20f, size.width * 0.50f, size.width * 0.80f)
    val boxColors = listOf(accent, highlight, success)

    xs.forEachIndexed { idx, cx ->
        drawRoundRect(
            color = surface,
            topLeft = Offset(cx - cardW / 2f, cy - cardH / 2f),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(6.dp.toPx())
        )
        drawRoundRect(
            color = boxColors[idx],
            topLeft = Offset(cx - cardW / 2f, cy - cardH / 2f),
            size = Size(cardW, cardH),
            cornerRadius = CornerRadius(6.dp.toPx()),
            style = Stroke(width = 1.6.dp.toPx())
        )
        val dotY = cy - 6.dp.toPx()
        for (p in -2..2) {
            drawCircle(
                color = if (p == 0) boxColors[idx] else border,
                radius = 2.2.dp.toPx(),
                center = Offset(cx + p * 6.dp.toPx(), dotY)
            )
        }
        drawLine(
            color = boxColors[idx].copy(alpha = 0.7f),
            start = Offset(cx - cardW * 0.28f, cy + 9.dp.toPx()),
            end = Offset(cx + cardW * 0.28f, cy + 9.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
    drawLine(
        color = border,
        start = Offset(xs[0] + cardW / 2f, cy),
        end = Offset(xs[1] - cardW / 2f, cy),
        strokeWidth = 1.6.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
    )
    drawLine(
        color = border,
        start = Offset(xs[1] + cardW / 2f, cy),
        end = Offset(xs[2] - cardW / 2f, cy),
        strokeWidth = 1.6.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
    )
}

private fun DrawScope.drawDashboardDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    track: Color
) {
    val cy = size.height * 0.45f
    val dialCx = size.width * 0.28f
    val dialR = 28.dp.toPx()
    drawArc(
        color = track,
        startAngle = 150f,
        sweepAngle = 240f,
        useCenter = false,
        topLeft = Offset(dialCx - dialR, cy - dialR),
        size = Size(dialR * 2f, dialR * 2f),
        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
    )
    drawArc(
        color = accent,
        startAngle = 150f,
        sweepAngle = 165f,
        useCenter = false,
        topLeft = Offset(dialCx - dialR, cy - dialR),
        size = Size(dialR * 2f, dialR * 2f),
        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
    )
    drawLine(
        color = Color.White,
        start = Offset(dialCx, cy),
        end = Offset(dialCx + 15.dp.toPx(), cy - 14.dp.toPx()),
        strokeWidth = 2.2.dp.toPx(),
        cap = StrokeCap.Round
    )

    val boxLeft = size.width * 0.48f
    val boxW = size.width * 0.40f
    drawRoundRect(
        color = surface,
        topLeft = Offset(boxLeft, cy - 26.dp.toPx()),
        size = Size(boxW, 52.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    val pts = listOf(0.75f, 0.55f, 0.62f, 0.30f, 0.42f, 0.22f, 0.34f)
    val wave = Path()
    pts.forEachIndexed { idx, v ->
        val x = boxLeft + 10.dp.toPx() + idx * ((boxW - 20.dp.toPx()) / (pts.size - 1))
        val y = cy - 18.dp.toPx() + v * 36.dp.toPx()
        if (idx == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
    }
    drawPath(wave, color = success, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
    drawCircle(color = highlight, radius = 3.dp.toPx(), center = Offset(boxLeft + boxW - 10.dp.toPx(), cy - 18.dp.toPx() + pts.last() * 36.dp.toPx()))
}

private fun DrawScope.drawDtcDiagram(
    accent: Color,
    warning: Color,
    danger: Color,
    surface: Color,
    border: Color
) {
    val cy = size.height * 0.44f
    val chipX = size.width * 0.25f
    drawRoundRect(
        color = surface,
        topLeft = Offset(chipX - 24.dp.toPx(), cy - 22.dp.toPx()),
        size = Size(48.dp.toPx(), 44.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx())
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(chipX - 24.dp.toPx(), cy - 22.dp.toPx()),
        size = Size(48.dp.toPx(), 44.dp.toPx()),
        cornerRadius = CornerRadius(6.dp.toPx()),
        style = Stroke(width = 1.6.dp.toPx())
    )
    drawCircle(color = warning, radius = 6.dp.toPx(), center = Offset(chipX, cy), style = Stroke(width = 2.dp.toPx()))

    val listLeft = size.width * 0.46f
    val barW = size.width * 0.40f
    listOf(danger, warning, accent).forEachIndexed { idx, rowColor ->
        val y = cy - 22.dp.toPx() + idx * 17.dp.toPx()
        drawRoundRect(
            color = surface,
            topLeft = Offset(listLeft, y),
            size = Size(barW, 12.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = border,
            topLeft = Offset(listLeft, y),
            size = Size(barW, 12.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx()),
            style = Stroke(width = 1.dp.toPx())
        )
        drawCircle(color = rowColor, radius = 3.dp.toPx(), center = Offset(listLeft + 9.dp.toPx(), y + 6.dp.toPx()))
    }
}

private fun DrawScope.drawRecordExportDiagram(
    accent: Color,
    highlight: Color,
    success: Color,
    surface: Color,
    border: Color
) {
    val cy = size.height * 0.44f
    val recX = size.width * 0.24f
    drawCircle(color = surface, radius = 18.dp.toPx(), center = Offset(recX, cy))
    drawCircle(color = border, radius = 18.dp.toPx(), center = Offset(recX, cy), style = Stroke(width = 1.6.dp.toPx()))
    drawCircle(color = accent, radius = 7.dp.toPx(), center = Offset(recX, cy))

    val dbX = size.width * 0.50f
    drawLine(
        color = highlight,
        start = Offset(recX + 20.dp.toPx(), cy),
        end = Offset(dbX - 24.dp.toPx(), cy),
        strokeWidth = 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f), 0f)
    )
    for (ring in 0..2) {
        val ry = cy - 14.dp.toPx() + ring * 11.dp.toPx()
        drawRoundRect(
            color = surface,
            topLeft = Offset(dbX - 20.dp.toPx(), ry),
            size = Size(40.dp.toPx(), 9.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx())
        )
        drawRoundRect(
            color = highlight,
            topLeft = Offset(dbX - 20.dp.toPx(), ry),
            size = Size(40.dp.toPx(), 9.dp.toPx()),
            cornerRadius = CornerRadius(4.dp.toPx()),
            style = Stroke(width = 1.2.dp.toPx())
        )
    }

    val docX = size.width * 0.78f
    drawLine(
        color = success,
        start = Offset(dbX + 24.dp.toPx(), cy),
        end = Offset(docX - 20.dp.toPx(), cy),
        strokeWidth = 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f), 0f)
    )
    drawRoundRect(
        color = surface,
        topLeft = Offset(docX - 16.dp.toPx(), cy - 22.dp.toPx()),
        size = Size(32.dp.toPx(), 44.dp.toPx()),
        cornerRadius = CornerRadius(5.dp.toPx())
    )
    drawRoundRect(
        color = success,
        topLeft = Offset(docX - 16.dp.toPx(), cy - 22.dp.toPx()),
        size = Size(32.dp.toPx(), 44.dp.toPx()),
        cornerRadius = CornerRadius(5.dp.toPx()),
        style = Stroke(width = 1.5.dp.toPx())
    )
}
