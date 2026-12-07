package com.kaivylabs.kivitunerobd.diagnostic.obd

import com.kaivylabs.kivitunerobd.core.model.UnitPreferences
import com.kaivylabs.kivitunerobd.core.model.VehicleProfile
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcRecord
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcStatus
import com.kaivylabs.kivitunerobd.diagnostic.dtc.DtcSystem
import com.kaivylabs.kivitunerobd.diagnostic.freeze_frame.FreezeFrameSnapshot
import com.kaivylabs.kivitunerobd.diagnostic.pid.DecodedPidReading
import com.kaivylabs.kivitunerobd.diagnostic.pid.UnitKind
import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.diagnostic.readiness.IgnitionType
import com.kaivylabs.kivitunerobd.diagnostic.readiness.MonitorState
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessMonitorItem
import com.kaivylabs.kivitunerobd.diagnostic.readiness.ReadinessReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticReportFormatterTest {

    @Test
    fun `formatter includes vehicle identity dtcs readiness and simulated notice`() {
        val vehicle = VehicleProfile(
            id = "v1",
            manufacturer = "Toyota",
            model = "Yaris",
            modelYear = 2018,
            engineInfo = "1NZ-FE",
            vin = "JTDKN3DU5A0123456",
            protocol = "ISO 15765-4 (CAN 11/500)"
        )
        val dtcScan = DtcScanResult(
            stored = listOf(
                DtcRecord(
                    code = "P0300",
                    status = DtcStatus.STORED,
                    ecuAddress = "7E8",
                    timestampMs = 1_000L,
                    system = DtcSystem.POWERTRAIN,
                    isGeneric = true,
                    subsystem = "Ignition / Misfire",
                    description = "Random/Multiple Cylinder Misfire Detected"
                )
            ),
            pending = emptyList(),
            permanent = emptyList(),
            milOn = true,
            ecuReportedDtcCount = 1,
            modeNotes = emptyList(),
            scannedAtMs = 1_000L
        )
        val readiness = ReadinessReport(
            ecuAddress = "7E8",
            milOn = true,
            confirmedDtcCount = 1,
            ignitionType = IgnitionType.SPARK,
            monitors = listOf(
                ReadinessMonitorItem("Misfire", isContinuous = true, state = MonitorState.READY),
                ReadinessMonitorItem("Catalyst", isContinuous = false, state = MonitorState.INCOMPLETE)
            ),
            isThisDriveCycle = false
        )
        val freezeFrame = FreezeFrameSnapshot(
            frameIndex = 0,
            triggerDtc = "P0300",
            ecuAddress = "7E8",
            readings = listOf(
                DecodedPidReading(0x0C, "7E8", 1726.0, UnitKind.RPM, 1_000L)
            )
        )

        val simReport = DiagnosticReportFormatter.format(
            vehicle = vehicle,
            protocolName = vehicle.protocol,
            isSimulated = true,
            dtcResult = dtcScan,
            readiness = readiness,
            freezeFrame = freezeFrame,
            vehicleInfo = null,
            mode06 = null,
            mode05 = null,
            unitPreferences = UnitPreferences(),
            generatedAtMs = 1_700_000_000_000L
        )

        assertTrue(simReport.contains("SIMULATED SESSION"))
        assertTrue(simReport.contains("Toyota Yaris 2018"))
        assertTrue(simReport.contains("JTDKN3DU5A0123456"))
        assertTrue(simReport.contains("P0300 [7E8]"))
        assertTrue(simReport.contains("1/2 ready"))
        assertTrue(simReport.contains("Trigger DTC: P0300"))
        assertFalse(simReport.contains("\u2014"))

        val realReport = DiagnosticReportFormatter.format(
            vehicle = vehicle,
            protocolName = vehicle.protocol,
            isSimulated = false,
            dtcResult = dtcScan,
            readiness = null,
            freezeFrame = null,
            vehicleInfo = null,
            mode06 = null,
            mode05 = null,
            unitPreferences = UnitPreferences(),
            generatedAtMs = 1_700_000_000_000L
        )
        assertFalse(realReport.contains("SIMULATED SESSION"))
        assertTrue(realReport.contains("Stored (Mode 03)"))

        val udsReport = DiagnosticReportFormatter.format(
            vehicle = vehicle,
            protocolName = "ISO 14229 UDS",
            isSimulated = false,
            dtcResult = dtcScan,
            readiness = null,
            freezeFrame = null,
            vehicleInfo = null,
            mode06 = null,
            mode05 = null,
            unitPreferences = UnitPreferences(),
            generatedAtMs = 1_700_000_000_000L,
            vehicleProfile = VehicleProtocolProfile.UDS_EV_ZEVON_UDS
        )
        assertTrue(udsReport.contains("Confirmed / Active (UDS 0x19)"))

        val j1939Report = DiagnosticReportFormatter.format(
            vehicle = vehicle,
            protocolName = "SAE J1939",
            isSimulated = false,
            dtcResult = dtcScan,
            readiness = null,
            freezeFrame = null,
            vehicleInfo = null,
            mode06 = null,
            mode05 = null,
            unitPreferences = UnitPreferences(),
            generatedAtMs = 1_700_000_000_000L,
            vehicleProfile = VehicleProtocolProfile.SAE_J1939_HEAVY_DUTY
        )
        assertTrue(j1939Report.contains("Active (J1939 DM1)"))
    }
}
