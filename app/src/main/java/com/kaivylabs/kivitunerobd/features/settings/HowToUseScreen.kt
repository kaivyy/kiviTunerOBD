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
        title = localizedText(language, "Settings & Preferences", "Pengaturan & Preferensi"),
        badge = "DB Saved",
        description = localizedText(
            language,
            "Configure Bluetooth Classic, BLE, USB OTG, Wi-Fi adapters, preferred ELM327 protocol (ATSPx), Live Polling Rate & multi-PID CAN batching, Language (EN/ID saved permanently in SQLite), accent color, units, and CSV storage.",
            "Mengatur adaptor Bluetooth Classic, BLE, USB OTG, Wi-Fi, protokol ELM327 (ATSPx), kecepatan polling & multi-PID CAN, Bahasa (EN/ID tersimpan permanen di SQLite), warna aksen, satuan, dan penyimpanan CSV."
        )
    ),
    FeatureGuideItem(
        id = "connection_diag",
        title = localizedText(language, "Connection Diagnostics & Simulator", "Diagnostik Koneksi & Simulator"),
        badge = "ATQQ / Demo",
        description = localizedText(
            language,
            "Adapter Check verifies firmware, Pin-16 battery voltage, responding ECUs, AT command latency trace, and ATQQ clone detection. Protocol Simulator provides 5 offline modes: CAN 11-bit Live Drive (demo), CAN 29-bit (Honda/Euro), Legacy ISO 9141-2 (K-Line/Mode 05), Low Voltage (<9V test), and Fake-OK Clone test.",
            "Cek Adaptor menampilkan firmware, tegangan Pin-16, ECU aktif, jejak latensi AT, dan deteksi kloningan ATQQ. Simulator Protokol menyediakan 5 mode uji offline: Simulasi Berkendara CAN 11-bit (demo utama), CAN 29-bit (Honda/Eropa), Legacy ISO 9141-2 (K-Line/Mode 05), Tegangan <9V (uji drop aki), dan Kloningan Fake-OK."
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
            "Connect Your ELM327 Adapter",
            "Hubungkan Adaptor ELM327"
        ),
        summary = localizedText(
            language,
            "Choose Bluetooth Classic, BLE, USB OTG, or Wi-Fi in Settings -> Connections.",
            "Pilih jenis koneksi Bluetooth Classic, BLE, USB OTG, atau Wi-Fi melalui menu Pengaturan."
        ),
        bullets = if (language == AppLanguage.INDONESIAN) {
            listOf(
                "Bluetooth Classic: pasangkan dongle (umumnya PIN 1234 atau 0000) di pengaturan Android lalu pilih perangkat.",
                "BLE / USB OTG: pindai perangkat GATT atau sambungkan kabel USB host dan izinkan akses.",
                "Wi-Fi: sambungkan HP ke Wi-Fi adaptor lalu hubungkan TCP 192.168.0.10:35000."
            )
        } else {
            listOf(
                "Bluetooth Classic: pair the dongle in Android settings (usually PIN 1234 or 0000), then pick it.",
                "BLE / USB OTG: scan GATT devices directly or attach a USB host adapter and grant USB permission.",
                "Wi-Fi: join the adapter's Wi-Fi AP first, then connect to TCP 192.168.0.10:35000."
            )
        },
        tip = localizedText(
            language,
            "Check the top status badge: Connected (green) means the vehicle bus is ready.",
            "Periksa lencana status di atas: Terhubung (hijau) menandakan jalur ECU siap digunakan."
        ),
        illustration = HowToIllustrationKind.ADAPTER_CONNECT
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
            "Adapter connected, but ECU returns NO DATA",
            "Adaptor terhubung, tetapi ECU menampilkan NO DATA"
        ),
        solution = localizedText(
            language,
            "Ensure ignition is fully in ON (not ACC). For older cars (pre-2008 / K-Line ISO 9141 or KWP2000), try selecting protocol 3, 4, or 5 in Settings -> ELM327 Protocol, or use Auto (0).",
            "Pastikan kunci kontak penuh di posisi ON (bukan ACC). Untuk mobil lama (pra-2008 / K-Line ISO 9141 atau KWP2000), coba pilih protokol 3, 4, atau 5 di Pengaturan -> Protokol ELM327, atau gunakan Auto (0)."
        )
    ),
    TroubleshootingGuideItem(
        id = "clone_adapter",
        title = localizedText(
            language,
            "Connection drops or adapter acts slow",
            "Koneksi sering putus atau adaptor terasa lambat"
        ),
        solution = localizedText(
            language,
            "Some budget ELM327 v2.1 clones fail multi-PID CAN requests. Open Settings -> Live Polling Rate, switch to Balanced or Battery Saver, or turn CAN Multi-PID Batching OFF, and inspect Connection Diagnostics.",
            "Sebagian adaptor kloningan ELM327 v2.1 tidak stabil saat batch multi-PID. Buka Pengaturan -> Kecepatan Polling Live, pilih Seimbang atau Hemat Baterai, atau matikan Multi-PID CAN Batching lalu cek Diagnostik Koneksi."
        )
    ),
    TroubleshootingGuideItem(
        id = "safety",
        title = localizedText(
            language,
            "Safe driving & Mode 04 reset notice",
            "Keselamatan berkendara & efek reset Mode 04"
        ),
        solution = localizedText(
            language,
            "Always mount your phone securely and let a passenger interact with diagnostic controls while driving. Clearing DTCs (Mode 04) also resets Freeze Frame and emission readiness counters.",
            "Selalu pasang ponsel di dudukan yang aman dan hindari mengoperasikan layar saat mengemudi. Menghapus DTC (Mode 04) juga menghapus Freeze Frame dan mengulang status monitor kesiapan emisi."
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
                listOf("BT Classic", "BLE", "USB OTG", "Wi-Fi", "Simulator").forEach { tag ->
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
