package com.kaivylabs.kivitunerobd.diagnostic.pid

import com.kaivylabs.kivitunerobd.diagnostic.obd.EcuMessage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class PidDefinition(
    val pid: Int,
    val name: String,
    val shortName: String,
    val category: PidCategory,
    val unitKind: UnitKind,
    val expectedDataBytes: Int,
    val decimals: Int = 0,
    val minValue: Double = 0.0,
    val maxValue: Double = 100.0,
    val customUnitLabel: String? = null,
    val decode: (ByteArray) -> Double
) {
    val hexCode: String
        get() = if (pid in 0x00..0xFF) {
            "01" + pid.toString(16).uppercase().padStart(2, '0')
        } else {
            "EXT-" + pid.toString(16).uppercase().padStart(4, '0')
        }
}

data class DecodedPidReading(
    val pid: Int,
    val ecuAddress: String,
    val value: Double,
    val unitKind: UnitKind,
    val timestampMs: Long
)

/** Clean-room SAE J1979 Mode 01 PID registry and validated byte-array decoder. */
object PidCatalog {

    val definitions: List<PidDefinition> = listOf(
        PidDefinition(
            pid = 0x04,
            name = "Calculated Engine Load",
            shortName = "LOAD",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = 0.0,
            maxValue = 100.0,
            decode = { b -> u8(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x05,
            name = "Engine Coolant Temperature",
            shortName = "ECT",
            category = PidCategory.TEMPERATURE,
            unitKind = UnitKind.TEMP_C,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -40.0,
            maxValue = 215.0,
            decode = { b -> u8(b, 0) - 40.0 }
        ),
        PidDefinition(
            pid = 0x06,
            name = "Short Term Fuel Trim Bank 1",
            shortName = "STFT B1",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -100.0,
            maxValue = 99.2,
            decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
        ),
        PidDefinition(
            pid = 0x07,
            name = "Long Term Fuel Trim Bank 1",
            shortName = "LTFT B1",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -100.0,
            maxValue = 99.2,
            decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
        ),
        PidDefinition(
            pid = 0x08,
            name = "Short Term Fuel Trim Bank 2",
            shortName = "STFT B2",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -100.0,
            maxValue = 99.2,
            decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
        ),
        PidDefinition(
            pid = 0x09,
            name = "Long Term Fuel Trim Bank 2",
            shortName = "LTFT B2",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -100.0,
            maxValue = 99.2,
            decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
        ),
        PidDefinition(
            pid = 0x0A,
            name = "Fuel Pressure",
            shortName = "FRP",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = 0.0,
            maxValue = 765.0,
            decode = { b -> u8(b, 0) * 3.0 }
        ),
        PidDefinition(
            pid = 0x0B,
            name = "Manifold Absolute Pressure",
            shortName = "MAP",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = 0.0,
            maxValue = 255.0,
            decode = { b -> u8(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x0C,
            name = "Engine RPM",
            shortName = "RPM",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.RPM,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 16383.75,
            decode = { b -> u16(b, 0) / 4.0 }
        ),
        PidDefinition(
            pid = 0x0D,
            name = "Vehicle Speed",
            shortName = "VSS",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.SPEED_KMH,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = 0.0,
            maxValue = 255.0,
            decode = { b -> u8(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x0E,
            name = "Timing Advance",
            shortName = "IGN",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.TIMING_DEG,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -64.0,
            maxValue = 63.5,
            decode = { b -> u8(b, 0) / 2.0 - 64.0 }
        ),
        PidDefinition(
            pid = 0x0F,
            name = "Intake Air Temperature",
            shortName = "IAT",
            category = PidCategory.TEMPERATURE,
            unitKind = UnitKind.TEMP_C,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -40.0,
            maxValue = 215.0,
            decode = { b -> u8(b, 0) - 40.0 }
        ),
        PidDefinition(
            pid = 0x10,
            name = "Mass Air Flow",
            shortName = "MAF",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.MAF_GS,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = 0.0,
            maxValue = 655.35,
            decode = { b -> u16(b, 0) / 100.0 }
        ),
        PidDefinition(
            pid = 0x11,
            name = "Throttle Position",
            shortName = "TPS",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = 0.0,
            maxValue = 100.0,
            decode = { b -> u8(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x14,
            name = "O2 Sensor Bank 1 Sensor 1",
            shortName = "O2 B1S1",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.VOLTAGE,
            expectedDataBytes = 2,
            decimals = 3,
            minValue = 0.0,
            maxValue = 1.275,
            decode = { b -> u8(b, 0) / 200.0 }
        ),
        PidDefinition(
            pid = 0x15,
            name = "O2 Sensor Bank 1 Sensor 2",
            shortName = "O2 B1S2",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.VOLTAGE,
            expectedDataBytes = 2,
            decimals = 3,
            minValue = 0.0,
            maxValue = 1.275,
            decode = { b -> u8(b, 0) / 200.0 }
        ),
        narrowO2Pid(0x16, "O2 Sensor Bank 1 Sensor 3", "O2 B1S3"),
        narrowO2Pid(0x17, "O2 Sensor Bank 1 Sensor 4", "O2 B1S4"),
        narrowO2Pid(0x18, "O2 Sensor Bank 2 Sensor 1", "O2 B2S1"),
        narrowO2Pid(0x19, "O2 Sensor Bank 2 Sensor 2", "O2 B2S2"),
        narrowO2Pid(0x1A, "O2 Sensor Bank 2 Sensor 3", "O2 B2S3"),
        narrowO2Pid(0x1B, "O2 Sensor Bank 2 Sensor 4", "O2 B2S4"),
        PidDefinition(
            pid = 0x1F,
            name = "Run Time Since Engine Start",
            shortName = "RUNTIME",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.SECONDS,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x21,
            name = "Distance Traveled with MIL On",
            shortName = "MIL DIST",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.DISTANCE_KM,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x22,
            name = "Fuel Rail Pressure (Manifold Rel.)",
            shortName = "FRP REL",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 2,
            decimals = 1,
            minValue = 0.0,
            maxValue = 5177.265,
            decode = { b -> u16(b, 0) * 0.079 }
        ),
        PidDefinition(
            pid = 0x23,
            name = "Fuel Rail Gauge Pressure (Direct)",
            shortName = "RAIL P",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 655350.0,
            decode = { b -> u16(b, 0) * 10.0 }
        ),
        widebandLambdaPid(0x24, "Wideband O2 Sensor 1 Lambda", "WB O2S1"),
        widebandLambdaPid(0x25, "Wideband O2 Sensor 2 Lambda", "WB O2S2"),
        widebandLambdaPid(0x26, "Wideband O2 Sensor 3 Lambda", "WB O2S3"),
        widebandLambdaPid(0x27, "Wideband O2 Sensor 4 Lambda", "WB O2S4"),
        widebandLambdaPid(0x28, "Wideband O2 Sensor 5 Lambda", "WB O2S5"),
        widebandLambdaPid(0x29, "Wideband O2 Sensor 6 Lambda", "WB O2S6"),
        widebandLambdaPid(0x2A, "Wideband O2 Sensor 7 Lambda", "WB O2S7"),
        widebandLambdaPid(0x2B, "Wideband O2 Sensor 8 Lambda", "WB O2S8"),
        PidDefinition(
            pid = 0x2C,
            name = "Commanded EGR",
            shortName = "EGR CMD",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = 0.0,
            maxValue = 100.0,
            decode = { b -> u8(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x2D,
            name = "EGR Error",
            shortName = "EGR ERR",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = -100.0,
            maxValue = 99.2,
            decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
        ),
        PidDefinition(
            pid = 0x2E,
            name = "Commanded Evaporative Purge",
            shortName = "EVAP CMD",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = 0.0,
            maxValue = 100.0,
            decode = { b -> u8(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x2F,
            name = "Fuel Tank Level Input",
            shortName = "FUEL LVL",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 1,
            minValue = 0.0,
            maxValue = 100.0,
            decode = { b -> u8(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x30,
            name = "Warm-ups Since Codes Cleared",
            shortName = "WARMUPS",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.NONE,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = 0.0,
            maxValue = 255.0,
            decode = { b -> u8(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x31,
            name = "Distance Since Codes Cleared",
            shortName = "CLR DIST",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.DISTANCE_KM,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x32,
            name = "Evaporative System Vapor Pressure",
            shortName = "EVAP P",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PRESSURE_PA,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = -8192.0,
            maxValue = 8191.75,
            decode = { b -> s16(b, 0) / 4.0 }
        ),
        PidDefinition(
            pid = 0x33,
            name = "Absolute Barometric Pressure",
            shortName = "BARO",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = 0.0,
            maxValue = 255.0,
            decode = { b -> u8(b, 0).toDouble() }
        ),
        widebandCurrentPid(0x34, "Wideband O2 Sensor 1 Current", "O2S1 mA"),
        widebandCurrentPid(0x35, "Wideband O2 Sensor 2 Current", "O2S2 mA"),
        widebandCurrentPid(0x36, "Wideband O2 Sensor 3 Current", "O2S3 mA"),
        widebandCurrentPid(0x37, "Wideband O2 Sensor 4 Current", "O2S4 mA"),
        widebandCurrentPid(0x38, "Wideband O2 Sensor 5 Current", "O2S5 mA"),
        widebandCurrentPid(0x39, "Wideband O2 Sensor 6 Current", "O2S6 mA"),
        widebandCurrentPid(0x3A, "Wideband O2 Sensor 7 Current", "O2S7 mA"),
        widebandCurrentPid(0x3B, "Wideband O2 Sensor 8 Current", "O2S8 mA"),
        catTempPid(0x3C, "Catalyst Temperature Bank 1 Sensor 1", "CAT B1S1"),
        catTempPid(0x3D, "Catalyst Temperature Bank 2 Sensor 1", "CAT B2S1"),
        catTempPid(0x3E, "Catalyst Temperature Bank 1 Sensor 2", "CAT B1S2"),
        catTempPid(0x3F, "Catalyst Temperature Bank 2 Sensor 2", "CAT B2S2"),
        PidDefinition(
            pid = 0x42,
            name = "Control Module Voltage",
            shortName = "VOLTAGE",
            category = PidCategory.ELECTRICAL,
            unitKind = UnitKind.VOLTAGE,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = 0.0,
            maxValue = 65.535,
            decode = { b -> u16(b, 0) / 1000.0 }
        ),
        PidDefinition(
            pid = 0x43,
            name = "Absolute Load Value",
            shortName = "ABS LOAD",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 2,
            decimals = 1,
            minValue = 0.0,
            maxValue = 25700.0,
            decode = { b -> u16(b, 0) * 100.0 / 255.0 }
        ),
        PidDefinition(
            pid = 0x44,
            name = "Commanded Air-Fuel Ratio (Lambda)",
            shortName = "CMD AFR",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.LAMBDA,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = 0.0,
            maxValue = 2.0,
            decode = { b -> u16(b, 0) * 2.0 / 65536.0 }
        ),
        percentPid(0x45, "Relative Throttle Position", "REL TPS"),
        PidDefinition(
            pid = 0x46,
            name = "Ambient Air Temperature",
            shortName = "AAT",
            category = PidCategory.TEMPERATURE,
            unitKind = UnitKind.TEMP_C,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -40.0,
            maxValue = 215.0,
            decode = { b -> u8(b, 0) - 40.0 }
        ),
        percentPid(0x47, "Absolute Throttle Position B", "TPS B"),
        percentPid(0x48, "Absolute Throttle Position C", "TPS C"),
        percentPid(0x49, "Accelerator Pedal Position D", "APP D"),
        percentPid(0x4A, "Accelerator Pedal Position E", "APP E"),
        percentPid(0x4B, "Accelerator Pedal Position F", "APP F"),
        percentPid(0x4C, "Commanded Throttle Actuator", "CMD TAC"),
        PidDefinition(
            pid = 0x4D,
            name = "Time Run with MIL On",
            shortName = "MIL TIME",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.MINUTES,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x4E,
            name = "Time Since Trouble Codes Cleared",
            shortName = "CLR TIME",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.MINUTES,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x50,
            name = "Maximum Mass Air Flow",
            shortName = "MAX MAF",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.MAF_GS,
            expectedDataBytes = 4,
            decimals = 0,
            minValue = 0.0,
            maxValue = 2550.0,
            decode = { b -> u8(b, 0) * 10.0 }
        ),
        percentPid(0x52, "Ethanol Fuel Percentage", "ETHANOL", PidCategory.AIR_FUEL),
        PidDefinition(
            pid = 0x53,
            name = "Absolute Evap System Vapor Pressure",
            shortName = "ABS EVAP",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = 0.0,
            maxValue = 327.675,
            decode = { b -> u16(b, 0) / 200.0 }
        ),
        PidDefinition(
            pid = 0x54,
            name = "Evap System Vapor Pressure (Wide)",
            shortName = "EVAP W",
            category = PidCategory.EMISSIONS,
            unitKind = UnitKind.PRESSURE_PA,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = -32768.0,
            maxValue = 32767.0,
            decode = { b -> s16(b, 0).toDouble() }
        ),
        secondaryFuelTrimPid(0x55, "Short Term Sec O2 Trim Bank 1", "STFT S1"),
        secondaryFuelTrimPid(0x56, "Long Term Sec O2 Trim Bank 1", "LTFT S1"),
        secondaryFuelTrimPid(0x57, "Short Term Sec O2 Trim Bank 2", "STFT S2"),
        secondaryFuelTrimPid(0x58, "Long Term Sec O2 Trim Bank 2", "LTFT S2"),
        PidDefinition(
            pid = 0x59,
            name = "Fuel Rail Absolute Pressure",
            shortName = "FRP ABS",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.PRESSURE_KPA,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 655350.0,
            decode = { b -> u16(b, 0) * 10.0 }
        ),
        percentPid(0x5A, "Relative Accelerator Pedal Position", "REL APP"),
        percentPid(0x5B, "Hybrid Battery Pack Remaining Life", "HV BATT", PidCategory.ELECTRICAL),
        PidDefinition(
            pid = 0x5C,
            name = "Engine Oil Temperature",
            shortName = "EOT",
            category = PidCategory.TEMPERATURE,
            unitKind = UnitKind.TEMP_C,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -40.0,
            maxValue = 210.0,
            decode = { b -> u8(b, 0) - 40.0 }
        ),
        PidDefinition(
            pid = 0x5D,
            name = "Fuel Injection Timing",
            shortName = "INJ TIM",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.TIMING_DEG,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = -210.0,
            maxValue = 301.99,
            decode = { b -> u16(b, 0) / 128.0 - 210.0 }
        ),
        PidDefinition(
            pid = 0x5E,
            name = "Engine Fuel Rate",
            shortName = "FUEL RATE",
            category = PidCategory.AIR_FUEL,
            unitKind = UnitKind.FUEL_RATE_LH,
            expectedDataBytes = 2,
            decimals = 2,
            minValue = 0.0,
            maxValue = 3212.75,
            decode = { b -> u16(b, 0) / 20.0 }
        ),
        PidDefinition(
            pid = 0x61,
            name = "Driver Demand Engine Torque",
            shortName = "REQ TRQ",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -125.0,
            maxValue = 130.0,
            decode = { b -> u8(b, 0) - 125.0 }
        ),
        PidDefinition(
            pid = 0x62,
            name = "Actual Engine Torque",
            shortName = "ACT TRQ",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -125.0,
            maxValue = 130.0,
            decode = { b -> u8(b, 0) - 125.0 }
        ),
        PidDefinition(
            pid = 0x63,
            name = "Engine Reference Torque",
            shortName = "REF TRQ",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.TORQUE_NM,
            expectedDataBytes = 2,
            decimals = 0,
            minValue = 0.0,
            maxValue = 65535.0,
            decode = { b -> u16(b, 0).toDouble() }
        ),
        PidDefinition(
            pid = 0x8E,
            name = "Engine Friction Percent Torque",
            shortName = "FRIC TRQ",
            category = PidCategory.ENGINE,
            unitKind = UnitKind.PERCENT,
            expectedDataBytes = 1,
            decimals = 0,
            minValue = -125.0,
            maxValue = 130.0,
            decode = { b -> u8(b, 0) - 125.0 }
        ),
        PidDefinition(
            pid = 0xA6,
            name = "Odometer",
            shortName = "ODO",
            category = PidCategory.COUNTERS,
            unitKind = UnitKind.DISTANCE_KM,
            expectedDataBytes = 4,
            decimals = 1,
            minValue = 0.0,
            maxValue = 429496729.5,
            decode = { b -> u32(b, 0) / 10.0 }
        ),
        // EV / ZEVonUDS (SAE J1979-3 / ISO 14229) extended telemetry channels
        extendedPid(EXT_EV_SOC, "HV Battery State of Charge", "HV SOC", PidCategory.EV_BATTERY, UnitKind.PERCENT, 1, 0.0, 100.0),
        extendedPid(EXT_EV_SOH, "HV Battery State of Health", "HV SOH", PidCategory.EV_BATTERY, UnitKind.PERCENT, 1, 0.0, 100.0),
        extendedPid(EXT_EV_PACK_VOLTAGE, "HV Pack Voltage", "HV VOLT", PidCategory.EV_BATTERY, UnitKind.VOLTAGE, 1, 0.0, 900.0),
        extendedPid(EXT_EV_PACK_CURRENT, "HV Pack Current", "HV AMP", PidCategory.EV_BATTERY, UnitKind.CURRENT_A, 1, -500.0, 500.0),
        extendedPid(EXT_EV_PACK_POWER, "HV Pack Power", "HV KW", PidCategory.EV_BATTERY, UnitKind.POWER_KW, 1, -250.0, 250.0),
        extendedPid(EXT_EV_PACK_TEMP, "HV Battery Pack Temperature", "HV TEMP", PidCategory.EV_BATTERY, UnitKind.TEMP_C, 1, -40.0, 95.0),
        extendedPid(EXT_EV_CELL_MAX, "HV Max Cell Voltage", "CELL MAX", PidCategory.EV_BATTERY, UnitKind.VOLTAGE, 3, 2.5, 4.5),
        extendedPid(EXT_EV_CELL_MIN, "HV Min Cell Voltage", "CELL MIN", PidCategory.EV_BATTERY, UnitKind.VOLTAGE, 3, 2.5, 4.5),
        extendedPid(EXT_COMPUTED_AFR, "Air-Fuel Ratio (AFR)", "AFR", PidCategory.AIR_FUEL, UnitKind.LAMBDA, 2, 0.5, 2.0),
        // GM ALDL / Opel Blazer (OBD-I 8192 baud) extended channels
        extendedPid(EXT_ALDL_IAC_STEPS, "Idle Air Control Position", "IAC", PidCategory.OEM_ENHANCED, UnitKind.STEPS, 0, 0.0, 255.0),
        extendedPid(EXT_ALDL_O2_VOLTAGE, "ALDL Oxygen Sensor", "ALDL O2", PidCategory.OEM_ENHANCED, UnitKind.VOLTAGE, 3, 0.0, 1.1),
        extendedPid(EXT_ALDL_INJ_PW_MS, "Injector Base Pulse Width", "INJ PW", PidCategory.OEM_ENHANCED, UnitKind.MILLISECONDS, 2, 0.0, 30.0),
        extendedPid(EXT_ALDL_KNOCK_RETARD, "Knock Retard Angle", "KNOCK", PidCategory.OEM_ENHANCED, UnitKind.TIMING_DEG, 1, 0.0, 25.0),
        // SAE J1939-73 Commercial / Heavy-Duty channels
        extendedPid(EXT_J1939_OIL_PRESSURE, "Engine Oil Pressure", "OIL P", PidCategory.OEM_ENHANCED, UnitKind.PRESSURE_KPA, 0, 0.0, 1000.0),
        extendedPid(EXT_J1939_BOOST_PRESSURE, "Turbo Boost Pressure", "BOOST", PidCategory.OEM_ENHANCED, UnitKind.PRESSURE_KPA, 0, 0.0, 500.0),
        extendedPid(EXT_J1939_EXHAUST_TEMP, "Exhaust Gas Temperature", "EGT", PidCategory.OEM_ENHANCED, UnitKind.TEMP_C, 0, -40.0, 1100.0),
        extendedPid(EXT_J1939_FUEL_PRESSURE, "Fuel Delivery Pressure", "FUEL P", PidCategory.OEM_ENHANCED, UnitKind.PRESSURE_KPA, 0, 0.0, 1000.0)
    )

    const val EXT_EV_SOC = 0x1001
    const val EXT_EV_SOH = 0x1002
    const val EXT_EV_PACK_VOLTAGE = 0x1003
    const val EXT_EV_PACK_CURRENT = 0x1004
    const val EXT_EV_PACK_POWER = 0x1005
    const val EXT_EV_PACK_TEMP = 0x1006
    const val EXT_EV_CELL_MAX = 0x1007
    const val EXT_EV_CELL_MIN = 0x1008
    const val EXT_COMPUTED_AFR = 0x1009

    const val EXT_ALDL_IAC_STEPS = 0x2001
    const val EXT_ALDL_O2_VOLTAGE = 0x2002
    const val EXT_ALDL_INJ_PW_MS = 0x2003
    const val EXT_ALDL_KNOCK_RETARD = 0x2004

    const val EXT_J1939_OIL_PRESSURE = 0x3001
    const val EXT_J1939_BOOST_PRESSURE = 0x3002
    const val EXT_J1939_EXHAUST_TEMP = 0x3003
    const val EXT_J1939_FUEL_PRESSURE = 0x3004

    private val byPid: Map<Int, PidDefinition> = definitions.associateBy { it.pid }
    private val dynamicByPid = ConcurrentHashMap<Int, PidDefinition>()
    private val registryRevisionCounter = AtomicInteger(0)

    fun registryRevision(): Int = registryRevisionCounter.get()

    fun isBuiltIn(pid: Int): Boolean = pid in byPid

    fun find(pid: Int): PidDefinition? = byPid[pid] ?: dynamicByPid[pid]

    fun allDefinitions(): List<PidDefinition> = definitions + dynamicByPid.values.sortedBy { it.pid }

    fun registerDynamicDefinitions(customDefs: List<PidDefinition>) {
        dynamicByPid.clear()
        customDefs.forEach { def ->
            if (def.pid !in byPid) {
                dynamicByPid[def.pid] = def
            }
        }
        registryRevisionCounter.incrementAndGet()
    }

    fun clearDynamicDefinitions() {
        dynamicByPid.clear()
        registryRevisionCounter.incrementAndGet()
    }

    fun decodeMode01(
        pid: Int,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val def = byPid[pid] ?: return emptyList()
        val out = mutableListOf<DecodedPidReading>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 2 + def.expectedDataBytes) continue
            val mode = p[0].toInt() and 0xFF
            val respPid = p[1].toInt() and 0xFF
            if (mode != 0x41 || respPid != pid) continue
            val data = p.copyOfRange(2, 2 + def.expectedDataBytes)
            out += DecodedPidReading(
                pid = pid,
                ecuAddress = msg.ecuAddress,
                value = def.decode(data),
                unitKind = def.unitKind,
                timestampMs = timestampMs
            )
        }
        return out
    }

    /** Decodes a multi-PID CAN Mode 01 response containing concatenated `(pid, data...)` pairs. */
    fun decodeMultiPidMode01(
        requestedPids: List<Int>,
        messages: List<EcuMessage>,
        timestampMs: Long
    ): List<DecodedPidReading> {
        val out = mutableListOf<DecodedPidReading>()
        for (msg in messages) {
            val p = msg.payload
            if (p.size < 3 || (p[0].toInt() and 0xFF) != 0x41) continue
            var offset = 1
            while (offset < p.size) {
                val pid = p[offset].toInt() and 0xFF
                val def = byPid[pid] ?: break
                if (pid !in requestedPids || offset + 1 + def.expectedDataBytes > p.size) break
                val data = p.copyOfRange(offset + 1, offset + 1 + def.expectedDataBytes)
                out += DecodedPidReading(
                    pid = pid,
                    ecuAddress = msg.ecuAddress,
                    value = def.decode(data),
                    unitKind = def.unitKind,
                    timestampMs = timestampMs
                )
                offset += 1 + def.expectedDataBytes
            }
        }
        return out
    }

    private fun narrowO2Pid(pid: Int, name: String, shortName: String) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = PidCategory.EMISSIONS,
        unitKind = UnitKind.VOLTAGE,
        expectedDataBytes = 2,
        decimals = 3,
        minValue = 0.0,
        maxValue = 1.275,
        decode = { b -> u8(b, 0) / 200.0 }
    )

    private fun widebandLambdaPid(pid: Int, name: String, shortName: String) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = PidCategory.AIR_FUEL,
        unitKind = UnitKind.LAMBDA,
        expectedDataBytes = 4,
        decimals = 3,
        minValue = 0.0,
        maxValue = 2.0,
        decode = { b -> u16(b, 0) * 2.0 / 65536.0 }
    )

    private fun widebandCurrentPid(pid: Int, name: String, shortName: String) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = PidCategory.AIR_FUEL,
        unitKind = UnitKind.CURRENT_MA,
        expectedDataBytes = 4,
        decimals = 2,
        minValue = -128.0,
        maxValue = 128.0,
        decode = { b -> u16(b, 2) / 256.0 - 128.0 }
    )

    private fun catTempPid(pid: Int, name: String, shortName: String) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = PidCategory.TEMPERATURE,
        unitKind = UnitKind.TEMP_C,
        expectedDataBytes = 2,
        decimals = 1,
        minValue = -40.0,
        maxValue = 6513.5,
        decode = { b -> u16(b, 0) / 10.0 - 40.0 }
    )

    private fun percentPid(
        pid: Int,
        name: String,
        shortName: String,
        category: PidCategory = PidCategory.ENGINE
    ) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = category,
        unitKind = UnitKind.PERCENT,
        expectedDataBytes = 1,
        decimals = 1,
        minValue = 0.0,
        maxValue = 100.0,
        decode = { b -> u8(b, 0) * 100.0 / 255.0 }
    )

    private fun secondaryFuelTrimPid(pid: Int, name: String, shortName: String) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = PidCategory.AIR_FUEL,
        unitKind = UnitKind.PERCENT,
        expectedDataBytes = 2,
        decimals = 1,
        minValue = -100.0,
        maxValue = 99.2,
        decode = { b -> (u8(b, 0) - 128.0) * 100.0 / 128.0 }
    )

    private fun extendedPid(
        pid: Int,
        name: String,
        shortName: String,
        category: PidCategory,
        unitKind: UnitKind,
        decimals: Int,
        minValue: Double,
        maxValue: Double
    ) = PidDefinition(
        pid = pid,
        name = name,
        shortName = shortName,
        category = category,
        unitKind = unitKind,
        expectedDataBytes = 2,
        decimals = decimals,
        minValue = minValue,
        maxValue = maxValue,
        decode = { b -> if (b.size >= 2) u16(b, 0).toDouble() else if (b.isNotEmpty()) u8(b, 0).toDouble() else 0.0 }
    )

    private fun u8(b: ByteArray, idx: Int): Int = b[idx].toInt() and 0xFF

    private fun u16(b: ByteArray, idx: Int): Int =
        (u8(b, idx) shl 8) or u8(b, idx + 1)

    private fun s16(b: ByteArray, idx: Int): Int {
        val raw = u16(b, idx)
        return if ((raw and 0x8000) != 0) raw - 0x10000 else raw
    }

    private fun u32(b: ByteArray, idx: Int): Long =
        (u8(b, idx).toLong() shl 24) or
            (u8(b, idx + 1).toLong() shl 16) or
            (u8(b, idx + 2).toLong() shl 8) or
            u8(b, idx + 3).toLong()
}
