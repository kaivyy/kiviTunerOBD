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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.style.TextAlign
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

internal enum class HowToSectionTab {
    QUICK_START,
    GLOSSARY,
    MENUS,
    VEHICLES,
    TROUBLESHOOTING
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

internal data class DtcPrefixGuideItem(
    val prefix: String,
    val name: String,
    val plainMeaning: String
)

internal data class NormalRangeGuideItem(
    val id: String,
    val label: String,
    val normalRange: String,
    val watchOut: String
)

internal data class GlossaryTermItem(
    val id: String,
    val term: String,
    val meaning: String
)

internal fun howToUseDtcPrefixes(language: AppLanguage): List<DtcPrefixGuideItem> = listOf(
    DtcPrefixGuideItem(
        prefix = "P",
        name = localizedText(language, "Powertrain (Engine & Gearbox)", "Mesin & Transmisi (Powertrain)"),
        plainMeaning = localizedText(
            language,
            "Most common codes (for example P0300 or P0171). Covers engine misfires, sensors, fuel mixture, emissions, and automatic transmission.",
            "Kode paling sering muncul (misal P0300, P0171). Mencakup mesin pincang, sensor oksigen, campuran BBM, emisi, dan transmisi otomatis."
        )
    ),
    DtcPrefixGuideItem(
        prefix = "C",
        name = localizedText(language, "Chassis (ABS & Steering)", "Rangka, Rem ABS & Kemudi (Chassis)"),
        plainMeaning = localizedText(
            language,
            "Relates to wheel speed sensors, ABS braking, traction control, and electric power steering modules.",
            "Berkaitan dengan sensor kecepatan roda, sistem rem ABS, kontrol traksi, atau power steering elektrik."
        )
    ),
    DtcPrefixGuideItem(
        prefix = "B",
        name = localizedText(language, "Body (Cabin & Airbags)", "Bodi, Kabin & Airbag (Body)"),
        plainMeaning = localizedText(
            language,
            "Covers airbags (SRS), climate control AC, central door locks, instrument cluster, and interior electronics.",
            "Mencakup airbag (SRS), sistem AC kabin, pengunci pintu sentral, panel instrumen, dan kelistrikan bodi."
        )
    ),
    DtcPrefixGuideItem(
        prefix = "U",
        name = localizedText(language, "Network (CAN Bus Wiring)", "Jaringan Kabel & Komunikasi (Network)"),
        plainMeaning = localizedText(
            language,
            "Indicates two control modules lost communication (for example lost link to ABS or TCM), often due to weak battery or loose connectors.",
            "Menandakan komunikasi antar komputer mobil terputus (sering dipicu aki lemah, sekring putus, atau soket kabel kendor)."
        )
    )
)

internal fun howToUseNormalRanges(language: AppLanguage): List<NormalRangeGuideItem> = listOf(
    NormalRangeGuideItem(
        id = "rpm",
        label = localizedText(language, "Engine Idle Speed (RPM)", "Putaran Mesin Langsam (RPM)"),
        normalRange = "650 - 950 RPM",
        watchOut = localizedText(
            language,
            "Higher during cold start (1,200+ RPM) for the first minute. Unstable hunting while warm suggests dirty throttle body or vacuum leak.",
            "Wajar lebih tinggi saat mesin dingin baru menyala. Jika naik-turun tidak stabil saat mesin hangat, cek throttle body atau kebocoran selang hisap."
        )
    ),
    NormalRangeGuideItem(
        id = "ect",
        label = localizedText(language, "Coolant Temp (ECT)", "Suhu Air Radiator (ECT)"),
        normalRange = "82 - 98 C",
        watchOut = localizedText(
            language,
            "Should climb smoothly after starting and hold steady near 90 C. Reading above 105 C indicates cooling system trouble.",
            "Harus naik bertahap setelah mesin menyala lalu stabil di kisaran 90 C. Di atas 105 C menandakan gejala overheat, segera cek kipas dan radiator."
        )
    ),
    NormalRangeGuideItem(
        id = "voltage",
        label = localizedText(language, "Battery & Charging (Volt)", "Tegangan Aki & Alternator"),
        normalRange = "13.5 - 14.6 V",
        watchOut = localizedText(
            language,
            "Engine off (key ON) normally reads 12.2 - 12.6 V. With engine running it should stay between 13.5 - 14.6 V; lower means weak alternator charging.",
            "Saat kontak ON (mesin mati) normalnya 12.2 - 12.6 V. Saat mesin hidup harus 13.5 - 14.6 V; di bawah itu pengisian dinamo amper lemah."
        )
    ),
    NormalRangeGuideItem(
        id = "fuel_trim",
        label = localizedText(language, "Fuel Trim (STFT / LTFT)", "Koreksi BBM (STFT & LTFT)"),
        normalRange = "-10% s/d +10%",
        watchOut = localizedText(
            language,
            "Near 0% is ideal. Consistently above +12% means ECU is adding fuel (vacuum leak or weak fuel pump); below -12% means overly rich mixture.",
            "Idealnya mendekati 0%. Jika terus di atas +12% (boros koreksi) berarti campuran terlalu kurus; di bawah -12% berarti terlalu kaya BBM."
        )
    ),
    NormalRangeGuideItem(
        id = "tps",
        label = localizedText(language, "Throttle Position (TPS)", "Bukaan Gas (TPS)"),
        normalRange = "0 - 100%",
        watchOut = localizedText(
            language,
            "Usually sits around 10 - 15% at idle (relative TPS varies by car) and rises smoothly without dead spots when pressing the pedal.",
            "Saat langsam umumnya terbaca sekitar 10 - 15% (tergantung tipe mobil) dan harus naik mulus tanpa tersendat saat pedal gas diinjak."
        )
    ),
    NormalRangeGuideItem(
        id = "map_maf",
        label = localizedText(language, "Intake Air (MAP / MAF)", "Tekanan / Aliran Udara (MAP / MAF)"),
        normalRange = "25 - 42 kPa idle",
        watchOut = localizedText(
            language,
            "At warm idle, MAP normally stays around 25 - 42 kPa and rises toward atmospheric ~100 kPa under full throttle (non-turbo gasoline).",
            "Saat langsam mesin bensin non-turbo, MAP stabil di 25 - 42 kPa lalu naik mendekati 100 kPa saat gas penuh."
        )
    ),
    NormalRangeGuideItem(
        id = "afr_lambda",
        label = localizedText(language, "Air-Fuel Ratio (AFR / Lambda)", "Campuran Udara & BBM (AFR / Lambda)"),
        normalRange = "14.5 - 14.8 AFR (1.00 lambda)",
        watchOut = localizedText(
            language,
            "Shown on supported ECUs with wideband O2 (0124) or commanded equivalence ratio (0144). Enriching below 13.0 AFR under heavy load is normal; lean spikes above 15.5 AFR on petrol point to vacuum leaks or low fuel pressure. Switch AFR / lambda in Settings -> Air / Fuel.",
            "Muncul otomatis pada ECU yang mendukung sensor O2 wideband (0124) atau rasio campuran perintah (0144). Di bawah 13.0 AFR saat gas penuh masih wajar; di atas 15.5 AFR pada mesin bensin bisa menandakan kebocoran hisap atau tekanan pompa BBM lemah. Ubah satuan AFR / lambda di Pengaturan -> Udara / BBM."
        )
    )
)

internal fun howToUseGlossary(language: AppLanguage): List<GlossaryTermItem> = listOf(
    GlossaryTermItem(
        id = "ecu",
        term = localizedText(language, "ECU / ECM (Engine Computer)", "ECU / ECM (Komputer Mesin)"),
        meaning = localizedText(
            language,
            "The main engine control module that manages spark timing, fuel injection, idle speed, and emission checks.",
            "Komputer utama yang mengatur pengapian, semprotan injektor BBM, putaran langsam, dan memantau sensor mesin."
        )
    ),
    GlossaryTermItem(
        id = "tcm",
        term = localizedText(language, "TCM (Transmission Module)", "TCM (Komputer Transmisi Matic)"),
        meaning = localizedText(
            language,
            "A dedicated control unit on many automatic/CVT/DCT vehicles that controls gear shifts and hydraulic pressure. Some cars merge it inside the ECM.",
            "Modul terpisah pada banyak mobil matic/CVT yang mengatur perpindahan gigi dan tekanan oli transmisi. Pada sebagian mobil, fungsinya menyatu di ECM."
        )
    ),
    GlossaryTermItem(
        id = "pid",
        term = localizedText(language, "PID (Live Sensor Channel)", "PID (Saluran Data Sensor)"),
        meaning = localizedText(
            language,
            "Standardized ID codes (like 010C for RPM or 0105 for Coolant Temp) that let kiviTunerOBD request live values from the vehicle.",
            "Nomor alamat data sensor (misalnya 010C untuk RPM atau 0105 untuk suhu radiator) agar aplikasi bisa membaca nilai langsung dari ECU."
        )
    ),
    GlossaryTermItem(
        id = "dtc_types",
        term = localizedText(language, "Stored / Pending / Permanent DTC", "DTC Tersimpan / Tertunda / Permanen"),
        meaning = localizedText(
            language,
            "Pending means a fault appeared once (no Check Engine light yet). Stored turns on the warning light. Permanent stays locked by the ECU until the repair passes self-tests.",
            "Tertunda artinya gejala baru terdeteksi sekali (lampu mesin belum menyala). Tersimpan sudah menyalakan lampu indikator. Permanen baru hilang otomatis setelah kerusakan benar-benar sembuh."
        )
    ),
    GlossaryTermItem(
        id = "freeze_frame",
        term = localizedText(language, "Freeze Frame Snapshot", "Freeze Frame (Rekaman Momen Error)"),
        meaning = localizedText(
            language,
            "A snapshot saved by the ECU at the exact second a fault triggered (RPM, speed, coolant temp, and fuel trims) so mechanics know what the car was doing.",
            "Foto kondisi mesin tepat di detik kode kerusakan muncul (berapa RPM, kecepatan, dan suhunya saat mogok/nyendat) untuk membantu analisa bengkel."
        )
    ),
    GlossaryTermItem(
        id = "readiness",
        term = localizedText(language, "Readiness Monitors (Self-Test)", "Monitor Kesiapan (Uji Mandiri ECU)"),
        meaning = localizedText(
            language,
            "Built-in self-checks (oxygen sensor, catalyst, EVAP) that turn 'Ready' after normal driving. Required for emission testing and useful after clearing codes.",
            "Pengecekan otomatis oleh ECU (sensor O2, katalis, penguapan BBM) setelah mobil dipakai jalan. Berguna memastikan perbaikan berhasil dan siap uji emisi."
        )
    ),
    GlossaryTermItem(
        id = "simulator",
        term = localizedText(language, "Built-In Offline Simulator", "Simulator Offline Bawaan"),
        meaning = localizedText(
            language,
            "Test mode inside Settings -> Connection Diagnostics that plays realistic live car, JOBD, EV, and fault profiles without plugging into a real vehicle.",
            "Mode latihan di Pengaturan -> Diagnostik Koneksi untuk mencoba Dashboard, Grafik, dan Scan DTC memakai data tiruan tanpa perlu alat adaptor."
        )
    )
)

internal fun howToUseVehicleGuides(language: AppLanguage): List<VehicleSupportGuideItem> = listOf(
    VehicleSupportGuideItem(
        id = "obd2_standard",
        title = localizedText(language, "Passenger Cars (2001+ / Modern)", "Mobil Penumpang Umum (2001+ / Modern)"),
        protocolBadge = "CAN / ISO 9141 / KWP / J1850",
        adapterRequired = "ELM327 BT / BLE / USB / Wi-Fi",
        summary = localizedText(
            language,
            "Covers most petrol/diesel cars built from ~2001 onward (European, US, Korean, modern Japanese). Leave Vehicle Profile on 'Standard OBD-II Auto'.",
            "Mencakup mayoritas mobil bensin/diesel tahun ~2001 ke atas (Toyota/Honda modern, Eropa, Amerika, Korea). Cukup pakai profil bawaan 'Standar OBD-II Otomatis'."
        )
    ),
    VehicleSupportGuideItem(
        id = "jobd_japan",
        title = localizedText(language, "Indonesian / JDM Japanese Cars (~2000-2013)", "Mobil Jepang Pra-OBD2 (~2000-2013 / JOBD)"),
        protocolBadge = "K-Line KWP2000 / Mode 21",
        adapterRequired = localizedText(language, "ELM327 v1.5 (PIC18F25K80 chip required)", "ELM327 v1.5 (Wajib chip PIC18F25K80 asli)"),
        summary = localizedText(
            language,
            "Gran Max, Avanza, Xenia, Innova, Vios, and Terios use 'JOBD Toyota / Daihatsu K-Line'. For Suzuki APV, Mega Carry, Carry, and Swift with Pin 7 K-Line, select 'JOBD Suzuki K-Line (Mode 21)'.",
            "Gran Max, Avanza, Xenia, Innova, Vios, dan Terios memakai 'JOBD Toyota / Daihatsu K-Line'. Untuk Suzuki APV, Mega Carry, Carry, dan Swift dengan jalur Pin 7 K-Line, pilih 'JOBD Suzuki K-Line (Mode 21)'."
        )
    ),
    VehicleSupportGuideItem(
        id = "gm_aldl_blazer",
        title = localizedText(language, "Opel Blazer & GM OBD-I (12-Pin)", "Opel Blazer & GM OBD-I (Soket 12-Pin)"),
        protocolBadge = "GM ALDL 8192 baud + .ADX",
        adapterRequired = localizedText(language, "USB FTDI ALDL Cable (No Bluetooth ELM327)", "Kabel USB FTDI ALDL (Tidak bisa pakai ELM327)"),
        summary = localizedText(
            language,
            "Opel Blazer SOHC/DOHC 2.2L GM Delco ECMs do not speak ELM327. Select 'Opel Blazer / GM ALDL 8192' + Raw FTDI USB mode, optionally import a TunerPro .adx file.",
            "Opel Blazer memakai komputer Delco 8192 baud. Gunakan kabel khusus USB FTDI ALDL lewat OTG, pilih profil Opel Blazer, aktifkan Raw FTDI di USB OTG, lalu opsional impor file .adx."
        )
    ),
    VehicleSupportGuideItem(
        id = "uds_ev",
        title = localizedText(language, "Modern UDS, Hybrid & Electric (EV)", "Mobil Modern, Hybrid & Listrik (EV)"),
        protocolBadge = "ISO 14229 UDS / ZEVonUDS / OBDb JSON",
        adapterRequired = "CAN ELM327 / USB / BLE + Optional OBDb",
        summary = localizedText(
            language,
            "Reads 3-byte UDS DTCs and EV HV Battery DIDs (State of Charge, Health, Pack Volts/Current, Cell Min/Max). Supports importing community OBDb JSON files.",
            "Membaca kode error UDS modern serta data baterai mobil listrik EV (SoC, SoH, Tegangan, Arus, Sel Min/Maks) dan mendukung impor file profil komunitas OBDb JSON."
        )
    ),
    VehicleSupportGuideItem(
        id = "motorcycles",
        title = localizedText(language, "Motorcycles (Euro 5+ & Honda PGM-FI K-Line)", "Sepeda Motor Injeksi (Euro 5+ & Honda PGM-FI K-Line)"),
        protocolBadge = "ISO 19689 6-Pin / KWP2000 / Honda K-Line",
        adapterRequired = localizedText(language, "Moto Adapter Cable + ELM327 or USB FTDI KKL", "Kabel Soket Motor + ELM327 / USB FTDI KKL"),
        summary = localizedText(
            language,
            "Euro 5+ motorcycles use a 6-pin ISO 19689 adapter + ELM327. For Honda PGM-FI (Beat FI K81/K25, Vario, Scoopy) and universal K-Line bikes/cars, use a USB FTDI KKL cable under USB OTG -> Raw FTDI -> Direct USB K-Line (Baud Auto uses 10400 bps and auto-probes ISO-14230 0x33, Honda 70ms wake, physical 0x11/0x10/0x12, and Mode 21).",
            "Motor Euro 5+ memakai kabel 6-pin ke ELM327. Untuk Honda PGM-FI (Beat FI K81/K25, Vario, Scoopy) dan kendaraan K-Line universal, pakai kabel USB FTDI KKL via USB OTG -> Raw FTDI -> USB K-Line Langsung (Baud Otomatis memakai 10400 bps dan mendeteksi otomatis ISO-14230 0x33, wake Honda 70ms, ECU fisik 0x11/0x10/0x12, serta fallback Mode 21)."
        )
    ),
    VehicleSupportGuideItem(
        id = "j1939_doip",
        title = localizedText(language, "Heavy-Duty Trucks & DoIP Ethernet", "Truk/Bus Diesel (J1939) & DoIP 2020+"),
        protocolBadge = "SAE J1939-73 / ISO 13400 DoIP",
        adapterRequired = "ELM327 (J1939) or ENET / Wi-Fi DoIP",
        summary = localizedText(
            language,
            "Decodes commercial diesel J1939 PGN telemetry (Oil/Boost pressure, 24V system) and SPN/FMI faults. 2020+ DoIP cars connect over Wi-Fi/ENET port 13400.",
            "Untuk truk/bus komersial J1939 (tekanan oli, turbo, aki 24V, kode SPN/FMI). Mobil terbaru berbasis DoIP (2020+) terhubung lewat jaringan Wi-Fi/kabel ENET port 13400."
        )
    )
)

internal fun howToUseFeatures(language: AppLanguage): List<FeatureGuideItem> = listOf(
    FeatureGuideItem(
        id = "dashboard",
        title = localizedText(language, "Dashboard (Home Screen)", "Dashboard (Layar Utama)"),
        badge = localizedText(language, "At a Glance", "Ringkasan Cepat"),
        description = localizedText(
            language,
            "Shows live engine RPM tachometer, vehicle speed, coolant temp (ECT), intake air temp (IAT), battery voltage, fuel trims (STFT/LTFT), MAP/MAF/TPS trends, AFR / Lambda on supported wideband/0144 ECUs, and quick DTC alerts.",
            "Menampilkan jarum RPM, kecepatan, suhu air radiator (ECT), suhu udara (IAT), voltase aki, koreksi BBM, grafik mini sensor, kartu AFR / Lambda pada ECU yang mendukung, serta pengingat status error DTC."
        )
    ),
    FeatureGuideItem(
        id = "live_data",
        title = "Live Data",
        badge = localizedText(language, "List / Graph / Dial", "Daftar / Grafik / Dial"),
        description = localizedText(
            language,
            "Browse every sensor in List mode (with Min/Avg/Max & sparklines), watch the multi-channel Oscilloscope Graph (Split or Overlay, Smooth or Sharp, 15s/30s/60s/All zoom + drag to inspect), switch to Dial Gauges, or Record drives.",
            "Pantau semua sensor dalam mode Daftar (Min/Rata/Maks), Grafik Osiloskop (Pisah Lajur atau Gabung, Halus atau Lancip, zoom waktu 15d/30d/60d/Semua + geser untuk inspeksi), Dial Bulat/Batang, atau Rekam perjalanan."
        )
    ),
    FeatureGuideItem(
        id = "diagnostics",
        title = localizedText(language, "Diagnostics (Engine & TCM)", "Diagnostik (Mesin & Transmisi TCM)"),
        badge = localizedText(language, "DTC / Readiness", "Error & Kesiapan"),
        description = localizedText(
            language,
            "Scan Stored (03), Pending (07), and Permanent (0A) trouble codes, run Read-Only CAN Transmission (TCM) Scan, inspect Freeze Frame (02), check Readiness (01) and On-Board Mode 06/05 tests, clear codes (04), and share reports.",
            "Pindai kode error Mesin (Tersimpan/Tertunda/Permanen), Pindai Transmisi Otomatis (TCM baca-saja), buka Freeze Frame (02), cek Monitor Kesiapan & Mode 06/05, hapus kode error (04), serta ekspor laporan teks."
        )
    ),
    FeatureGuideItem(
        id = "vehicle",
        title = localizedText(language, "Vehicle Garage & ECU Info", "Garasi Kendaraan & Info ECU"),
        badge = localizedText(language, "VIN / Mode 09", "Profil & Nomor Rangka"),
        description = localizedText(
            language,
            "Save profiles for each car you own, read ECU VIN, Calibration ID, CVN, ECU Name, and automatically decode vehicle model year and manufacturer from the VIN offline.",
            "Simpan daftar mobil/motor Anda, baca nomor rangka (VIN), Calibration ID, CVN, Nama ECU langsung dari mobil, serta terjemahkan tahun pembuatan dan merek VIN secara offline."
        )
    ),
    FeatureGuideItem(
        id = "settings",
        title = localizedText(language, "Settings, Protocol Profiles & App Updates", "Pengaturan, Profil Protokol & Pembaruan Aplikasi"),
        badge = localizedText(language, "Config & Updater", "Setelan & Update"),
        description = localizedText(
            language,
            "Connect Bluetooth/USB/Wi-Fi adapters (including ELM327 USB and Raw FTDI for USB K-Line or GM ALDL), choose Vehicle & Protocol Profiles, import .adx or OBDb JSON custom sensors, set units (°C/km/h/AFR-lambda) & language (EN/ID), compact SQLite storage, and install verified GitHub updates.",
            "Hubungkan adaptor Bluetooth/USB/Wi-Fi (termasuk ELM327 USB dan Raw FTDI untuk USB K-Line Langsung atau Opel Blazer), atur Profil Mobil/Protokol, impor .adx / OBDb JSON, ubah satuan (°C/km/h/AFR-lambda), padatkan SQLite, dan cek update resmi GitHub."
        )
    ),
    FeatureGuideItem(
        id = "connection_diag",
        title = localizedText(language, "Connection Diagnostics & Simulator", "Diagnostik Koneksi & Simulator"),
        badge = localizedText(language, "Test & Demo", "Cek Alat & Latihan"),
        description = localizedText(
            language,
            "Tests whether your ELM327 dongle is genuine or a slow clone, measures command latency, displays Pin-16 battery voltage, and lets beginners practice safely using 10 realistic offline vehicle simulators.",
            "Mengecek keaslian chip ELM327 vs kloningan, melihat voltase soket Pin-16, mengukur kecepatan respons alat, serta menyediakan 10 simulator offline untuk latihan pemula."
        )
    )
)

internal fun howToUseSteps(language: AppLanguage): List<HowToStepSpec> = listOf(
    HowToStepSpec(
        number = "01",
        title = localizedText(
            language,
            "Plug Adapter Into the OBD-II Socket",
            "Colokkan Adaptor ke Soket OBD-II Mobil"
        ),
        summary = localizedText(
            language,
            "Find the 16-pin diagnostic socket under the dashboard on the driver side, then push the adapter in firmly until it seats.",
            "Cari colokan soket 16 lubang berbentuk trapesium di bawah setir/dasbor sisi pengemudi, lalu tancapkan adaptor ELM327 sampai pas."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Biasanya terletak di atas pedal, di bawah tutup sekring bawah setir, atau di dekat konsol tengah.",
                "Periksa lampu indikator daya pada adaptor: jika menyala, soket mobil sudah mengalirkan listrik aki 12V.",
                "Untuk mobil Opel Blazer lawas atau motor, gunakan kabel konverter khusus sesuai panduan di tab Kendaraan."
            )
        } else {
            listOf(
                "Look just above the pedals, inside the lower fuse cover, or near the lower center console.",
                "Check that the adapter LED lights up, confirming Pin 16 has 12V battery power.",
                "For Opel Blazer GM ALDL or motorcycles, use the dedicated adapter cable listed in the Vehicles tab."
            )
        },
        tip = localizedText(
            language,
            "Do not own an adapter yet? Open Settings -> Connection Diagnostics -> Simulator to explore every screen offline.",
            "Belum punya adaptor ELM327? Buka Pengaturan -> Diagnostik Koneksi -> Simulator untuk mencoba seluruh fitur aplikasi tanpa alat."
        ),
        illustration = HowToIllustrationKind.OBD_PORT
    ),
    HowToStepSpec(
        number = "02",
        title = localizedText(
            language,
            "Switch Ignition Key to ON",
            "Putar Kunci Kontak ke Posisi ON"
        ),
        summary = localizedText(
            language,
            "Power up the car's engine computer (ECU) before tapping Connect so the phone can detect the communication bus.",
            "Aktifkan kelistrikan komputer mobil (ECU) terlebih dahulu agar aplikasi bisa mendeteksi sinyal kendaraan."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Kunci putar biasa: putar sampai posisi ON (semua lampu indikator speedometer menyala, bukan sekadar ACC).",
                "Tombol Start/Stop: tekan tombol 2 kali TANPA menginjak pedal rem (mode ON) untuk baca kode error; atau nyalakan mesin untuk lihat RPM & suhu bergerak."
            )
        } else {
            listOf(
                "Traditional key: turn to ON so all dashboard warning lights turn on (ACC alone will not power the ECU).",
                "Push-button Start/Stop: press Start twice WITHOUT stepping on the brake for fault scanning, or start the engine to watch live sensors."
            )
        },
        tip = localizedText(
            language,
            "To clear trouble codes safely, keep ignition ON with the engine turned OFF.",
            "Saat ingin menghapus kode error (Clear DTC), pastikan posisi kunci kontak ON tetapi mesin dalam keadaan mati."
        ),
        illustration = HowToIllustrationKind.IGNITION_ON
    ),
    HowToStepSpec(
        number = "03",
        title = localizedText(
            language,
            "Pair Phone & Connect in Settings",
            "Hubungkan Adaptor ke HP Lewat Pengaturan"
        ),
        summary = localizedText(
            language,
            "Pair your adapter in phone Bluetooth settings (PIN is usually 1234 or 0000), then open Settings in kiviTunerOBD and select Connect.",
            "Jika memakai Bluetooth biasa, pasangkan dulu lewat Bluetooth HP (PIN umum 1234 atau 0000), lalu buka menu Pengaturan di aplikasi untuk menyambungkan."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Mobil modern 2005+: biarkan Profil Kendaraan pada 'Standar OBD-II Otomatis'.",
                "Mobil Jepang 2000-2013 (Avanza/Innova/Xenia/Vios/Swift awal): ubah Profil Protokol ke JOBD yang sesuai.",
                "Kabel USB OTG: pakai 'ELM327 USB' untuk adaptor USB ELM327; pakai 'Raw FTDI' lalu pilih 'USB K-Line Langsung' (motor Honda/K-Line, Baud Otomatis = 10400 bps) atau 'Opel Blazer / GM ALDL' (8192 bps).",
                "Izinkan akses Bluetooth / Perangkat Terdekat / Lokasi atau izin USB saat diminta Android."
            )
        } else {
            listOf(
                "Modern 2005+ cars: leave Vehicle & Protocol Profile on 'Standard OBD-II Auto'.",
                "2000-2013 Japanese JOBD cars: pick the matching JOBD preset under Settings -> Vehicle & Protocol Profile.",
                "USB OTG cables: keep 'ELM327 USB' for ELM327 USB dongles; switch to 'Raw FTDI' and pick 'Direct USB K-Line' (Baud Auto uses 10400 bps) or 'Opel Blazer / GM ALDL' (8192 bps) for dumb FTDI interfaces.",
                "Grant Bluetooth / Nearby Devices or USB permission on Android when prompted."
            )
        },
        tip = localizedText(
            language,
            "Status badge at the top bar turns green ('Connected') as soon as the ECU replies.",
            "Status di bagian atas layar akan berubah hijau ('Terhubung') begitu komputer mobil merespons."
        ),
        illustration = HowToIllustrationKind.ADAPTER_CONNECT
    ),
    HowToStepSpec(
        number = "04",
        title = localizedText(
            language,
            "Monitor Dashboard & Live Data Graph",
            "Pantau Angka Mesin & Grafik Osiloskop"
        ),
        summary = localizedText(
            language,
            "Watch RPM, coolant temp, and charging voltage on Dashboard, or switch to Live Data for full sensor lists, gauges, and smooth charts.",
            "Lihat RPM, suhu air radiator (ECT), dan voltase aki di Dashboard, atau buka tab Live Data untuk melihat semua sensor, dial bulat, dan grafik real-time."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Ketuk 2-4 sensor favorit di mode Daftar (agar tersorot/pin), lalu pindah ke tab Grafik supaya pembacaannya jauh lebih cepat.",
                "Di Grafik Telemetri, pilih 'Pisah Lajur' atau 'Gabung', gaya garis 'Halus' / 'Lancip', dan atur rentang waktu 15d / 30d / 60d / Semua.",
                "Geser jari di atas grafik kapan saja untuk melihat angka asli ECU di detik tertentu."
            )
        } else {
            listOf(
                "Tap 2-4 sensors in List view to pin them, then switch to Graph mode for faster polling updates on those channels.",
                "Inside Telemetry Oscilloscope, pick Split Lanes or Overlay, Smooth or Sharp trace, and 15s / 30s / 60s / All time zoom.",
                "Drag your finger horizontally across any plot to inspect exact raw ECU readings at any past timestamp."
            )
        },
        tip = localizedText(
            language,
            "Tap the 'Reset Live' pill after inspecting to resume following real-time values.",
            "Ketuk grafik atau tombol 'Kembali Live' selesai mengecek untuk kembali mengikuti data terbaru."
        ),
        illustration = HowToIllustrationKind.LIVE_DASHBOARD
    ),
    HowToStepSpec(
        number = "05",
        title = localizedText(
            language,
            "Scan Engine & Transmission (TCM) Faults",
            "Cek Kode Error Mesin & Transmisi (TCM)"
        ),
        summary = localizedText(
            language,
            "Open the Diagnostics tab to scan Check Engine trouble codes, Freeze Frame conditions, and Read-Only CAN Transmission (TCM) faults.",
            "Buka tab Diagnostik untuk mencari penyebab lampu Check Engine menyala, melihat kondisi mesin saat error terjadi, serta memindai modul transmisi matic (TCM)."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Mulai dengan 'Pindai Semua Error' untuk melihat kode Tersimpan, Tertunda, dan Permanen beserta penjelasan bahasa awam.",
                "Gunakan 'Transmisi (TCM)' untuk memeriksa error transmisi CAN secara baca-saja yang aman (jika mobil mendukung modul TCM terpisah).",
                "Catat atau bagikan kode sebelum menekan 'Hapus DTC'. Menghapus kode tidak memperbaiki komponen yang rusak."
            )
        } else {
            listOf(
                "Tap 'Run Full Scan' to inspect Stored, Pending, and Permanent codes with plain fault descriptions.",
                "Tap 'Transmission (TCM)' for a safe read-only CAN probe of separate automatic gearbox faults where supported.",
                "Always save or share fault reports before tapping Clear DTCs. Erasing codes will not fix broken parts."
            )
        },
        tip = localizedText(
            language,
            "Check the Glossary & Ranges tab here to understand P, C, B, U code letters in seconds.",
            "Buka tab Kamus & Normal di halaman ini jika ingin tahu arti huruf awal kode P, C, B, U."
        ),
        illustration = HowToIllustrationKind.DTC_DIAGNOSTICS
    ),
    HowToStepSpec(
        number = "06",
        title = localizedText(
            language,
            "Record Drives, Share Reports & Update App",
            "Rekam Perjalanan, Bagikan & Cek Update"
        ),
        summary = localizedText(
            language,
            "Save driving telemetry to offline SQLite storage, play back recorded trips, export CSV for mechanics, and update kiviTunerOBD directly in Settings.",
            "Simpan data perjalanan ke memori HP secara offline, putar ulang grafiknya kapan saja, ekspor ke CSV/teks untuk mekanik, dan perbarui aplikasi langsung dari Pengaturan."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Buka Live Data -> Rekam untuk menyimpan grafik perjalanan ke database SQLite lokal (anti-bengkak otomatis).",
                "Buka Diagnostik -> Riwayat Scan untuk memutar ulang grafik rekaman atau mengekspor file CSV.",
                "Buka Pengaturan -> Pembaruan Aplikasi untuk mengecek dan memasang versi resmi terbaru dari GitHub."
            )
        } else {
            listOf(
                "Open Live Data -> Record to log multi-sensor trips to local SQLite storage with automatic bloat limits.",
                "Visit Diagnostics -> Scan History to play back past drives or export aligned CSV logs.",
                "Check Settings -> App Updates anytime to download and install verified official GitHub releases."
            )
        },
        tip = localizedText(
            language,
            "If you record many long drives, keep retention at 50 sessions or tap Compact SQLite in Settings -> Storage.",
            "Jika sering merekam perjalanan jauh, gunakan batas simpan 50 sesi atau tekan 'Padatkan SQLite' di Pengaturan -> Penyimpanan."
        ),
        illustration = HowToIllustrationKind.RECORD_EXPORT
    )
)

internal fun howToUseTroubleshooting(language: AppLanguage): List<TroubleshootingGuideItem> = listOf(
    TroubleshootingGuideItem(
        id = "bt_pairing",
        title = localizedText(
            language,
            "Adapter LED is off or Bluetooth won't pair",
            "Lampu adaptor mati atau Bluetooth gagal terhubung ke HP"
        ),
        solution = localizedText(
            language,
            "Push the dongle firmly all the way into the 16-pin socket (a blown cigarette-lighter/OBD fuse can also cut Pin 16 power). Pair first in Android Bluetooth settings using PIN 1234 or 0000, and make sure Nearby Devices / Bluetooth permission is allowed for kiviTunerOBD.",
            "Pastikan adaptor ditancapkan penuh ke soket 16-pin (jika lampu tetap mati total, cek sekring OBD/pemantik rokok mobil yang mungkin putus). Pasangkan dulu di Setelan Bluetooth HP dengan PIN 1234 atau 0000, lalu pastikan izin Perangkat Terdekat / Lokasi untuk aplikasi aktif."
        )
    ),
    TroubleshootingGuideItem(
        id = "no_data",
        title = localizedText(
            language,
            "Adapter connects, but shows NO DATA or only battery voltage",
            "Adaptor tersambung, tetapi muncul NO DATA / hanya terbaca voltase aki"
        ),
        solution = localizedText(
            language,
            "Switch ignition all the way to ON (dashboard lights on, not ACC). Pick the right JOBD preset in Settings -> Vehicle & Protocol Profile ('JOBD Toyota / Daihatsu K-Line' for Gran Max/Avanza/Xenia, 'JOBD Suzuki K-Line (Mode 21)' for Suzuki Pin 7). Note: if your car only wires legacy Pin 9 SDL (5V Suzuki Data Link) without Pin 7 K-Line, standard ELM327 dongles can only read Pin 16 battery voltage and cannot reach the ECU.",
            "Pastikan kunci kontak di posisi ON penuh. Pilih profil JOBD yang sesuai ('JOBD Toyota / Daihatsu K-Line' untuk Gran Max/Avanza/Xenia, atau 'JOBD Suzuki K-Line (Mode 21)' untuk Suzuki jalur Pin 7). Catatan: jika soket mobil hanya memakai Pin 9 SDL 5V tanpa Pin 7 K-Line, dongle ELM327 standar secara fisik hanya bisa membaca tegangan aki Pin 16."
        )
    ),
    TroubleshootingGuideItem(
        id = "tcm_no_response",
        title = localizedText(
            language,
            "Transmission (TCM) scan shows 'No TCM Response'",
            "Mengapa pindai Transmisi (TCM) menampilkan 'Tidak Ada Respons TCM'?"
        ),
        solution = localizedText(
            language,
            "This is normal on many vehicles. Physical TCM scan checks standard CAN addresses (7E1/7E9 or 18DA18F1). Many automatic cars place gearbox fault codes inside the main ECM (7E8), manual cars do not have a TCM, and some manufacturers use non-standard CAN headers, dual-wire MS-CAN, or a Security Gateway (SGW).",
            "Hal ini wajar pada banyak mobil. Pindai TCM fisik memeriksa alamat standar CAN (7E1/7E9 atau 18DA18F1). Banyak mobil matic menggabungkan kode error transmisi ke dalam ECM utama (7E8), mobil manual tidak memiliki modul TCM, atau pabrikan memakai alamat khusus / Security Gateway (SGW)."
        )
    ),
    TroubleshootingGuideItem(
        id = "raw_ftdi_kline",
        title = localizedText(
            language,
            "Raw FTDI USB K-Line setup (Honda Beat FI / Vario / KWP2000)",
            "Cara pakai kabel USB FTDI K-Line (Honda Beat FI / motor & mobil K-Line)"
        ),
        solution = localizedText(
            language,
            "Open Settings -> USB OTG -> switch from ELM327 USB to Raw FTDI -> choose Direct USB K-Line -> keep Baud Rate on Auto (automatically locks 10400 bps; Vehicle Profile can stay on Auto too). On Connect, the app probes ISO-14230 functional 0x33, Honda PGM-FI 70ms wake, physical ECUs (0x11/0x10/0x12), and Mode 21 in order. Important: use ELM327 USB mode if your USB cable has an ELM327 chip, and use an ELM327 v1.5 adapter for strict 5-baud-only ECUs.",
            "Buka Pengaturan -> USB OTG -> ganti ELM327 USB ke Raw FTDI -> pilih USB K-Line Langsung -> biarkan Baud Rate di Otomatis (otomatis memakai 10400 bps; Profil Utama tetap Auto juga aman). Saat disambungkan, aplikasi mencoba berurutan ISO-14230 0x33, Honda PGM-FI 70ms wake, ECU fisik 0x11/0x10/0x12, lalu fallback Mode 21. Catatan: jangan aktifkan Raw FTDI jika kabel USB Anda ber-chip ELM327, dan ECU 5-baud-only murni tetap disarankan memakai ELM327 v1.5."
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
            "Bluetooth or Wi-Fi ELM327 dongles cannot read 8192 baud ALDL. Connect a USB FTDI ALDL 8192 baud cable via USB OTG, open Settings -> Vehicle & Protocol Profile -> Opel Blazer / GM ALDL 8192 (optionally import your .adx file), then open Settings -> USB OTG -> Raw FTDI (ALDL / KKL) and tap Connect.",
            "Dongle ELM327 Bluetooth/Wi-Fi tidak mendukung protokol ALDL 8192 baud. Gunakan kabel USB FTDI ALDL lewat adapter OTG, pilih Profil Opel Blazer / GM ALDL 8192 (opsional impor file .adx), lalu di Pengaturan -> USB OTG pilih mode Raw FTDI (ALDL / KKL) -> 8192 baud dan tekan Hubungkan."
        )
    ),
    TroubleshootingGuideItem(
        id = "clone_adapter",
        title = localizedText(
            language,
            "Slow updates, random drops, or SQLite storage growth",
            "Grafik terasa lambat, koneksi sering putus, atau memori membesar"
        ),
        solution = localizedText(
            language,
            "kiviTunerOBD gives K-Line adapters 3.5s polling headroom, displays the exact disconnect reason banner across Dashboard/Live Data/Diagnostics, and automatically speeds up single-ECU K-Line ATST wait timers with safe fallback. Multi-PID Batching is off by default for maximum compatibility across all vehicles and adapters; keep it off if an adapter or ECU drops. For faster live graphs, use Performance or Balanced polling and pin 2-4 sensors. Use Settings -> Storage -> 'Compact & Optimize SQLite' anytime.",
            "kiviTunerOBD memberi batas tunggu 3,5 detik pada K-Line, menampilkan pesan penyebab error secara jelas saat putus, dan otomatis menala jeda ATST pada 1 ECU K-Line (dengan fallback aman). Multi-PID Batching mati secara default agar kompatibel di semua mobil dan adaptor; biarkan mati jika adaptor atau ECU terputus. Untuk respons paling cepat, gunakan preset Frekuensi Tinggi / Seimbang dan sematkan 2-4 sensor saja."
        )
    ),
    TroubleshootingGuideItem(
        id = "app_update_install",
        title = localizedText(
            language,
            "In-app update downloaded, but Android blocks install",
            "File update sudah diunduh di Pengaturan, tetapi Android menolak memasang"
        ),
        solution = localizedText(
            language,
            "Android requires permission once to install APKs downloaded inside an app. When prompted, tap Settings and turn on 'Allow from this source' for kiviTunerOBD. All downloaded APK files are automatically verified against official SHA-256 checksums before the installer opens.",
            "Android memerlukan izin sekali saja saat memasang pembaruan dari dalam aplikasi. Saat muncul jendela izin, aktifkan 'Izinkan dari sumber ini' untuk kiviTunerOBD lalu kembali ke aplikasi. Keaslian file APK otomatis diperiksa menggunakan checksum SHA-256 sebelum dipasang."
        )
    ),
    TroubleshootingGuideItem(
        id = "safety",
        title = localizedText(
            language,
            "Safe driving & what Clear DTC really does",
            "Keamanan berkendara & apa efek tombol Hapus DTC?"
        ),
        solution = localizedText(
            language,
            "Always mount your phone securely and never run scans or tap Clear DTC while driving. Clearing resets Stored/Pending codes, Freeze Frame, and emission Readiness Monitors, and turns off Check Engine temporarily, though the light will return if the physical fault is not repaired.",
            "Jangan mengoperasikan tombol diagnostik sambil menyetir. Tombol Hapus DTC hanya menghapus catatan error di memori ECU dan mematikan lampu Check Engine sementara (serta mereset Freeze Frame & Monitor Kesiapan). Jika komponen yang rusak belum diperbaiki, lampu akan menyala kembali."
        )
    )
)

@Composable
fun HowToUseScreen(
    onOpenConnectionDiagnostics: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = KiviTheme.colors
    val language = LocalAppLanguage.current
    var activeTab by rememberSaveable { mutableStateOf(HowToSectionTab.QUICK_START) }
    val steps = remember(language) { howToUseSteps(language) }
    val dtcPrefixes = remember(language) { howToUseDtcPrefixes(language) }
    val normalRanges = remember(language) { howToUseNormalRanges(language) }
    val glossaryItems = remember(language) { howToUseGlossary(language) }
    val vehicleGuides = remember(language) { howToUseVehicleGuides(language) }
    val features = remember(language) { howToUseFeatures(language) }
    val faqItems = remember(language) { howToUseTroubleshooting(language) }
    var expandedFaqId by rememberSaveable { mutableStateOf<String?>(null) }

    KiviSubpageScaffold(
        title = kiviText("How to Use", "Panduan Penggunaan"),
        subtitle = kiviText("Beginner-friendly guide to kiviTunerOBD", "Tutorial lengkap & ramah pemula kiviTunerOBD"),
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = kiviText(
                    "New to OBD-II car scanners?",
                    "Baru pertama kali memakai scanner mobil OBD-II?"
                ),
                style = KiviTypography.cardTitle,
                color = colors.textPrimary
            )
            Text(
                text = kiviText(
                    "Follow the 6 steps below from plugging in the adapter to reading fault codes, or open the built-in Simulator first to practice safely without a car.",
                    "Ikuti 6 langkah singkat di bawah dari mencolokkan alat hingga membaca kode error, atau coba Simulator offline terlebih dahulu untuk berlatih aman tanpa mobil."
                ),
                style = KiviTypography.caption,
                color = colors.textSecondary
            )
            KiviSecondaryButton(
                text = kiviText("Try Built-In Offline Simulator", "Coba Simulator Offline Sekarang"),
                onClick = onOpenConnectionDiagnostics,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val tabSpecs = listOf(
                HowToSectionTab.QUICK_START to kiviText("Quick Start", "Mulai Cepat"),
                HowToSectionTab.GLOSSARY to kiviText("Glossary & Ranges", "Kamus & Normal"),
                HowToSectionTab.MENUS to kiviText("App Menus", "Semua Menu"),
                HowToSectionTab.VEHICLES to kiviText("Vehicles", "Kendaraan"),
                HowToSectionTab.TROUBLESHOOTING to kiviText("Troubleshooting", "Solusi Masalah")
            )
            tabSpecs.forEach { (tab, label) ->
                val selected = activeTab == tab
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(KiviShapes.Pill)
                        .background(if (selected) colors.activeCapsule else colors.surface)
                        .border(
                            width = 1.dp,
                            color = if (selected) colors.accentHighlight else colors.border,
                            shape = KiviShapes.Pill
                        )
                        .clickable(role = Role.Tab) { activeTab = tab }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = KiviTypography.caption.copy(
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (selected) colors.navActiveText else colors.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        when (activeTab) {
            HowToSectionTab.QUICK_START -> {
                steps.forEach { step ->
                    HowToStepCard(step = step, language = language)
                }
                KiviSecondaryButton(
                    text = kiviText("Next: Code Letters & Normal Ranges", "Lanjut: Kamus Istilah & Angka Normal"),
                    onClick = { activeTab = HowToSectionTab.GLOSSARY },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HowToSectionTab.GLOSSARY -> {
                Text(
                    text = kiviText("Fault Code Letters (P / C / B / U)", "Arti Huruf Awal Kode Error (P / C / B / U)"),
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary
                )
                dtcPrefixes.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(KiviShapes.Medium)
                            .background(colors.surface)
                            .border(1.dp, colors.border, KiviShapes.Medium)
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(KiviShapes.Small)
                                .background(colors.activeCapsule)
                                .border(1.dp, colors.accent, KiviShapes.Small),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = item.prefix,
                                style = KiviTypography.sectionTitle,
                                color = colors.accentHighlight
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = item.name,
                                style = KiviTypography.cardTitle,
                                color = colors.textPrimary
                            )
                            Text(
                                text = item.plainMeaning,
                                style = KiviTypography.caption,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = kiviText("Typical Gasoline Sensor Ranges", "Acuan Angka Sensor Normal (Mesin Bensin)"),
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary
                )
                Text(
                    text = kiviText(
                        "General passenger-car guide once warmed up. Always compare with your vehicle repair manual if unsure.",
                        "Patokan umum mesin bensin kondisi hangat. Angka persis dapat sedikit berbeda tiap pabrikan mobil."
                    ),
                    style = KiviTypography.caption,
                    color = colors.textSecondary
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Medium)
                        .background(colors.surface)
                        .border(1.dp, colors.border, KiviShapes.Medium)
                ) {
                    normalRanges.forEachIndexed { idx, row ->
                        if (idx > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(colors.border)
                            )
                        }
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = row.label,
                                    style = KiviTypography.cardTitle,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Text(
                                    text = row.normalRange,
                                    style = KiviTypography.caption.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = colors.success,
                                    textAlign = TextAlign.End
                                )
                            }
                            Text(
                                text = row.watchOut,
                                style = KiviTypography.caption,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = kiviText("Plain-Language Glossary", "Kamus Istilah Penting"),
                    style = KiviTypography.sectionTitle,
                    color = colors.textPrimary
                )
                glossaryItems.forEach { termItem ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(KiviShapes.Small)
                            .background(colors.surface)
                            .border(1.dp, colors.border, KiviShapes.Small)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = termItem.term,
                            style = KiviTypography.cardTitle,
                            color = colors.accentHighlight
                        )
                        Text(
                            text = termItem.meaning,
                            style = KiviTypography.caption,
                            color = colors.textSecondary
                        )
                    }
                }

                KiviSecondaryButton(
                    text = kiviText("Next: All App Menus", "Lanjut: Fungsi Setiap Menu"),
                    onClick = { activeTab = HowToSectionTab.MENUS },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HowToSectionTab.MENUS -> {
                Text(
                    text = kiviText("What Each Menu Does", "Penjelasan Semua Menu Aplikasi"),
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
                        Text(
                            text = feature.title,
                            style = KiviTypography.cardTitle,
                            color = colors.textPrimary
                        )
                        Text(
                            text = feature.badge,
                            style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentHighlight
                        )
                        Text(
                            text = feature.description,
                            style = KiviTypography.caption,
                            color = colors.textSecondary
                        )
                    }
                }
                KiviSecondaryButton(
                    text = kiviText("Next: Vehicles & Adapters", "Lanjut: Daftar Kendaraan & Adaptor"),
                    onClick = { activeTab = HowToSectionTab.VEHICLES },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HowToSectionTab.VEHICLES -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(KiviShapes.Medium)
                        .background(colors.surfaceSecondary)
                        .border(1.dp, colors.border, KiviShapes.Medium)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = kiviText("Tips When Buying an Adapter", "Tips Memilih Adaptor"),
                        style = KiviTypography.cardTitle,
                        color = colors.accentHighlight
                    )
                    Text(
                        text = kiviText(
                            "For reliable readings on CAN and OBD-II/JOBD Pin 7 K-Line cars, choose a standard ELM327 v1.5 adapter with a genuine PIC18F25K80 chip (avoid cheap v2.1 clones that drop multi-frame DTCs). Proprietary Bluetooth scanners such as ThinkDiag or Kingbolen Ediag use encrypted protocols and only work inside their own OEM apps. True OBD-1 / raw serial buses (Opel Blazer 8192 ALDL, Honda 4-pin K-Line) require a USB FTDI cable (ALDL or KKL under Raw FTDI -> Direct USB K-Line).",
                            "Untuk mobil CAN maupun OBD-II/JOBD K-Line Pin 7, gunakan adaptor ELM327 v1.5 chip PIC18F25K80 asli (hindari kloningan v2.1 murah yang sering gagal membaca DTC multi-frame). Scanner Bluetooth berprotokol tertutup seperti ThinkDiag atau Kingbolen Ediag memakai enkripsi khusus dan hanya berjalan di aplikasi resminya. Untuk jalur OBD-1 murni (Opel Blazer 8192 ALDL, motor Honda K-Line 4-pin), wajib memakai kabel USB FTDI (ALDL atau KKL lewat mode Raw FTDI -> USB K-Line Langsung)."
                        ),
                        style = KiviTypography.caption,
                        color = colors.textSecondary
                    )
                }

                Text(
                    text = kiviText("Supported Vehicles & Profiles", "Kendaraan Didukung & Pilihan Profil"),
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
                        Text(
                            text = vg.title,
                            style = KiviTypography.cardTitle,
                            color = colors.textPrimary
                        )
                        Text(
                            text = vg.protocolBadge,
                            style = KiviTypography.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.success
                        )
                        Text(
                            text = kiviText("Adapter: ${vg.adapterRequired}", "Adaptor: ${vg.adapterRequired}"),
                            style = KiviTypography.caption.copy(fontWeight = FontWeight.Medium),
                            color = colors.accentHighlight
                        )
                        Text(
                            text = vg.summary,
                            style = KiviTypography.caption,
                            color = colors.textSecondary
                        )
                    }
                }
                KiviSecondaryButton(
                    text = kiviText("Next: Troubleshooting FAQ", "Lanjut: Tanya Jawab & Solusi Masalah"),
                    onClick = { activeTab = HowToSectionTab.TROUBLESHOOTING },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            HowToSectionTab.TROUBLESHOOTING -> {
                Text(
                    text = kiviText("Common Questions & Fixes", "Masalah Umum & Cara Mengatasi"),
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
                            .defaultMinSize(minHeight = 48.dp)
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
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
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
                    DiagramChip(localizedText(language, "16-Pin Socket", "Soket 16-Pin"), colors.textSecondary)
                    DiagramChip(localizedText(language, "Pin 16 Power 12V", "Daya Aki 12V"), colors.success)
                }
                HowToIllustrationKind.IGNITION_ON -> {
                    DiagramChip("LOCK  ACC  ON  START", colors.textSecondary)
                    DiagramChip(localizedText(language, "Key ON (ECU Active)", "Kontak ON (ECU Aktif)"), colors.accentHighlight)
                }
                HowToIllustrationKind.ADAPTER_CONNECT -> {
                    DiagramChip("BT / USB / Wi-Fi", colors.textSecondary)
                    DiagramChip(localizedText(language, "Paired Link", "Terhubung"), colors.success)
                }
                HowToIllustrationKind.MULTI_PROTOCOL_ADAPTERS -> {
                    DiagramChip("ELM327 / FTDI ALDL / KKL", colors.textSecondary)
                    DiagramChip("CAN / JOBD / DoIP", colors.accentHighlight)
                }
                HowToIllustrationKind.LIVE_DASHBOARD -> {
                    DiagramChip(localizedText(language, "RPM / Graph", "RPM / Grafik"), colors.accentHighlight)
                    DiagramChip(localizedText(language, "Live Sensor", "Sensor Real-Time"), colors.success)
                }
                HowToIllustrationKind.DTC_DIAGNOSTICS -> {
                    DiagramChip(localizedText(language, "Engine & TCM Scan", "Scan Mesin & TCM"), colors.warning)
                    DiagramChip("MIL + Freeze", colors.danger)
                }
                HowToIllustrationKind.RECORD_EXPORT -> {
                    DiagramChip(localizedText(language, "Record & Export", "Rekam & Ekspor"), colors.accentHighlight)
                    DiagramChip(localizedText(language, "Playback / CSV", "Putar Ulang / CSV"), colors.success)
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
