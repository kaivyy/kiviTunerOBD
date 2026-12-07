package com.kaivylabs.kivitunerobd.diagnostic.dtc

enum class DtcStatus {
    STORED,
    PENDING,
    PERMANENT
}

enum class DtcSystem(val prefix: Char, val label: String) {
    POWERTRAIN('P', "Powertrain"),
    CHASSIS('C', "Chassis"),
    BODY('B', "Body"),
    NETWORK('U', "Network");

    companion object {
        fun fromPrefix(ch: Char): DtcSystem = when (ch.uppercaseChar()) {
            'P' -> POWERTRAIN
            'C' -> CHASSIS
            'B' -> BODY
            else -> NETWORK
        }
    }
}

/** Clean-room SAE J2012 subsystem classifier and baseline standard code descriptions. */
object DtcCatalog {

    private val commonDescriptions = mapOf(
        "P0010" to "Intake Camshaft Position Actuator Circuit (Bank 1)",
        "P0011" to "Intake Camshaft Position Timing Over-Advanced (Bank 1)",
        "P0012" to "Intake Camshaft Position Timing Over-Retarded (Bank 1)",
        "P0013" to "Exhaust Camshaft Position Actuator Circuit (Bank 1)",
        "P0014" to "Exhaust Camshaft Position Timing Over-Advanced (Bank 1)",
        "P0015" to "Exhaust Camshaft Position Timing Over-Retarded (Bank 1)",
        "P0016" to "Crankshaft Position - Camshaft Position Correlation (Bank 1 Sensor A)",
        "P0017" to "Crankshaft Position - Camshaft Position Correlation (Bank 1 Sensor B)",
        "P0018" to "Crankshaft Position - Camshaft Position Correlation (Bank 2 Sensor A)",
        "P0019" to "Crankshaft Position - Camshaft Position Correlation (Bank 2 Sensor B)",
        "P0020" to "Intake Camshaft Position Actuator Circuit (Bank 2)",
        "P0021" to "Intake Camshaft Position Timing Over-Advanced (Bank 2)",
        "P0022" to "Intake Camshaft Position Timing Over-Retarded (Bank 2)",
        "P0030" to "HO2S Heater Control Circuit (Bank 1 Sensor 1)",
        "P0031" to "HO2S Heater Control Circuit Low (Bank 1 Sensor 1)",
        "P0032" to "HO2S Heater Control Circuit High (Bank 1 Sensor 1)",
        "P0036" to "HO2S Heater Control Circuit (Bank 1 Sensor 2)",
        "P0037" to "HO2S Heater Control Circuit Low (Bank 1 Sensor 2)",
        "P0038" to "HO2S Heater Control Circuit High (Bank 1 Sensor 2)",
        "P0050" to "HO2S Heater Control Circuit (Bank 2 Sensor 1)",
        "P0056" to "HO2S Heater Control Circuit (Bank 2 Sensor 2)",
        "P0068" to "MAP/MAF - Throttle Position Correlation",
        "P0087" to "Fuel Rail/System Pressure Too Low",
        "P0088" to "Fuel Rail/System Pressure Too High",
        "P0089" to "Fuel Pressure Regulator 1 Performance",
        "P0090" to "Fuel Pressure Regulator 1 Control Circuit",
        "P0100" to "Mass or Volume Air Flow Circuit Malfunction",
        "P0101" to "Mass or Volume Air Flow Circuit Range/Performance",
        "P0102" to "Mass or Volume Air Flow Circuit Low Input",
        "P0103" to "Mass or Volume Air Flow Circuit High Input",
        "P0104" to "Mass or Volume Air Flow Circuit Intermittent",
        "P0105" to "Manifold Absolute Pressure/Barometric Pressure Circuit",
        "P0106" to "Manifold Absolute Pressure/Barometric Pressure Circuit Range/Performance",
        "P0107" to "Manifold Absolute Pressure/Barometric Pressure Circuit Low Input",
        "P0108" to "Manifold Absolute Pressure/Barometric Pressure Circuit High Input",
        "P0110" to "Intake Air Temperature Sensor 1 Circuit",
        "P0111" to "Intake Air Temperature Sensor 1 Circuit Range/Performance",
        "P0112" to "Intake Air Temperature Sensor 1 Circuit Low",
        "P0113" to "Intake Air Temperature Sensor 1 Circuit High",
        "P0115" to "Engine Coolant Temperature Sensor 1 Circuit",
        "P0116" to "Engine Coolant Temperature Sensor 1 Circuit Range/Performance",
        "P0117" to "Engine Coolant Temperature Sensor 1 Circuit Low",
        "P0118" to "Engine Coolant Temperature Sensor 1 Circuit High",
        "P0120" to "Throttle/Pedal Position Sensor/Switch A Circuit",
        "P0121" to "Throttle/Pedal Position Sensor/Switch A Circuit Range/Performance",
        "P0122" to "Throttle/Pedal Position Sensor/Switch A Circuit Low",
        "P0123" to "Throttle/Pedal Position Sensor/Switch A Circuit High",
        "P0125" to "Insufficient Coolant Temperature for Closed Loop Fuel Control",
        "P0128" to "Coolant Thermostat (Coolant Temperature Below Thermostat Regulating Temperature)",
        "P0130" to "O2 Sensor Circuit (Bank 1 Sensor 1)",
        "P0131" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 1)",
        "P0132" to "O2 Sensor Circuit High Voltage (Bank 1 Sensor 1)",
        "P0133" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 1)",
        "P0134" to "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 1)",
        "P0135" to "O2 Sensor Heater Circuit (Bank 1 Sensor 1)",
        "P0136" to "O2 Sensor Circuit (Bank 1 Sensor 2)",
        "P0137" to "O2 Sensor Circuit Low Voltage (Bank 1 Sensor 2)",
        "P0138" to "O2 Sensor Circuit High Voltage (Bank 1 Sensor 2)",
        "P0139" to "O2 Sensor Circuit Slow Response (Bank 1 Sensor 2)",
        "P0140" to "O2 Sensor Circuit No Activity Detected (Bank 1 Sensor 2)",
        "P0141" to "O2 Sensor Heater Circuit (Bank 1 Sensor 2)",
        "P0150" to "O2 Sensor Circuit (Bank 2 Sensor 1)",
        "P0151" to "O2 Sensor Circuit Low Voltage (Bank 2 Sensor 1)",
        "P0152" to "O2 Sensor Circuit High Voltage (Bank 2 Sensor 1)",
        "P0153" to "O2 Sensor Circuit Slow Response (Bank 2 Sensor 1)",
        "P0154" to "O2 Sensor Circuit No Activity Detected (Bank 2 Sensor 1)",
        "P0155" to "O2 Sensor Heater Circuit (Bank 2 Sensor 1)",
        "P0156" to "O2 Sensor Circuit (Bank 2 Sensor 2)",
        "P0161" to "O2 Sensor Heater Circuit (Bank 2 Sensor 2)",
        "P0170" to "Fuel Trim Malfunction (Bank 1)",
        "P0171" to "System Too Lean (Bank 1)",
        "P0172" to "System Too Rich (Bank 1)",
        "P0173" to "Fuel Trim Malfunction (Bank 2)",
        "P0174" to "System Too Lean (Bank 2)",
        "P0175" to "System Too Rich (Bank 2)",
        "P0190" to "Fuel Rail Pressure Sensor A Circuit",
        "P0191" to "Fuel Rail Pressure Sensor A Circuit Range/Performance",
        "P0192" to "Fuel Rail Pressure Sensor A Circuit Low",
        "P0193" to "Fuel Rail Pressure Sensor A Circuit High",
        "P0195" to "Engine Oil Temperature Sensor Circuit",
        "P0200" to "Injector Circuit/Open",
        "P0220" to "Throttle/Pedal Position Sensor/Switch B Circuit",
        "P0221" to "Throttle/Pedal Position Sensor/Switch B Circuit Range/Performance",
        "P0222" to "Throttle/Pedal Position Sensor/Switch B Circuit Low",
        "P0223" to "Throttle/Pedal Position Sensor/Switch B Circuit High",
        "P0230" to "Fuel Pump Primary Circuit",
        "P0234" to "Turbocharger/Supercharger A Overboost Condition",
        "P0236" to "Turbocharger/Supercharger Boost Sensor A Circuit Range/Performance",
        "P0243" to "Turbocharger/Supercharger Wastegate Solenoid A",
        "P0299" to "Turbocharger/Supercharger A Underboost Condition",
        "P0300" to "Random/Multiple Cylinder Misfire Detected",
        "P0316" to "Engine Misfire Detected on Startup (First 1000 Revolutions)",
        "P0325" to "Knock Sensor 1 Circuit (Bank 1)",
        "P0326" to "Knock Sensor 1 Circuit Range/Performance (Bank 1)",
        "P0327" to "Knock Sensor 1 Circuit Low (Bank 1)",
        "P0328" to "Knock Sensor 1 Circuit High (Bank 1)",
        "P0330" to "Knock Sensor 2 Circuit (Bank 2)",
        "P0335" to "Crankshaft Position Sensor A Circuit",
        "P0336" to "Crankshaft Position Sensor A Circuit Range/Performance",
        "P0339" to "Crankshaft Position Sensor A Circuit Intermittent",
        "P0340" to "Camshaft Position Sensor A Circuit (Bank 1)",
        "P0341" to "Camshaft Position Sensor A Circuit Range/Performance (Bank 1)",
        "P0345" to "Camshaft Position Sensor A Circuit (Bank 2)",
        "P0350" to "Ignition Coil Primary/Secondary Circuit",
        "P0365" to "Camshaft Position Sensor B Circuit (Bank 1)",
        "P0366" to "Camshaft Position Sensor B Circuit Range/Performance (Bank 1)",
        "P0400" to "Exhaust Gas Recirculation Flow",
        "P0401" to "Exhaust Gas Recirculation Flow Insufficient Detected",
        "P0402" to "Exhaust Gas Recirculation Flow Excessive Detected",
        "P0403" to "Exhaust Gas Recirculation Control Circuit",
        "P0404" to "Exhaust Gas Recirculation Control Circuit Range/Performance",
        "P0410" to "Secondary Air Injection System",
        "P0411" to "Secondary Air Injection System Incorrect Flow Detected",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1)",
        "P0421" to "Warm Up Catalyst Efficiency Below Threshold (Bank 1)",
        "P0430" to "Catalyst System Efficiency Below Threshold (Bank 2)",
        "P0440" to "Evaporative Emission System",
        "P0441" to "Evaporative Emission System Incorrect Purge Flow",
        "P0442" to "Evaporative Emission System Leak Detected (Small Leak)",
        "P0443" to "Evaporative Emission System Purge Control Valve Circuit",
        "P0444" to "Evaporative Emission System Purge Control Valve Circuit Open",
        "P0446" to "Evaporative Emission System Vent Control Circuit",
        "P0449" to "Evaporative Emission System Vent Valve/Solenoid Circuit",
        "P0451" to "Evaporative Emission System Pressure Sensor/Switch Range/Performance",
        "P0452" to "Evaporative Emission System Pressure Sensor/Switch Low",
        "P0453" to "Evaporative Emission System Pressure Sensor/Switch High",
        "P0455" to "Evaporative Emission System Leak Detected (Large Leak)",
        "P0456" to "Evaporative Emission System Leak Detected (Very Small Leak)",
        "P0460" to "Fuel Level Sensor A Circuit",
        "P0461" to "Fuel Level Sensor A Circuit Range/Performance",
        "P0480" to "Fan 1 Control Circuit",
        "P0500" to "Vehicle Speed Sensor A",
        "P0501" to "Vehicle Speed Sensor A Range/Performance",
        "P0505" to "Idle Air Control System",
        "P0506" to "Idle Air Control System RPM Lower Than Expected",
        "P0507" to "Idle Air Control System RPM Higher Than Expected",
        "P0520" to "Engine Oil Pressure Sensor/Switch Circuit",
        "P0522" to "Engine Oil Pressure Sensor/Switch Low",
        "P0523" to "Engine Oil Pressure Sensor/Switch High",
        "P0560" to "System Voltage",
        "P0562" to "System Voltage Low",
        "P0563" to "System Voltage High",
        "P0601" to "Internal Control Module Memory Check Sum Error",
        "P0606" to "Control Module Processor Fault",
        "P0607" to "Control Module Performance",
        "P0620" to "Generator Control Circuit",
        "P0638" to "Throttle Actuator Control Range/Performance (Bank 1)",
        "P0685" to "ECM/PCM Power Relay Control Circuit Open",
        "P0700" to "Transmission Control System (MIL Request)",
        "P0705" to "Transmission Range Sensor A Circuit",
        "P0706" to "Transmission Range Sensor A Circuit Range/Performance",
        "P0710" to "Transmission Fluid Temperature Sensor A Circuit",
        "P0711" to "Transmission Fluid Temperature Sensor A Circuit Range/Performance",
        "P0712" to "Transmission Fluid Temperature Sensor A Circuit Low",
        "P0713" to "Transmission Fluid Temperature Sensor A Circuit High",
        "P0715" to "Input/Turbine Speed Sensor A Circuit",
        "P0717" to "Input/Turbine Speed Sensor A Circuit No Signal",
        "P0720" to "Output Speed Sensor Circuit",
        "P0722" to "Output Speed Sensor Circuit No Signal",
        "P0725" to "Engine Speed Input Circuit",
        "P0730" to "Incorrect Gear Ratio",
        "P0731" to "Gear 1 Incorrect Ratio",
        "P0732" to "Gear 2 Incorrect Ratio",
        "P0733" to "Gear 3 Incorrect Ratio",
        "P0734" to "Gear 4 Incorrect Ratio",
        "P0735" to "Gear 5 Incorrect Ratio",
        "P0740" to "Torque Converter Clutch Circuit/Open",
        "P0741" to "Torque Converter Clutch Circuit Performance/Stuck Off",
        "P0744" to "Torque Converter Clutch Circuit Intermittent",
        "P0746" to "Pressure Control Solenoid A Performance/Stuck Off",
        "P0747" to "Pressure Control Solenoid A Stuck On",
        "P0748" to "Pressure Control Solenoid A Electrical",
        "P0750" to "Shift Solenoid A",
        "P0751" to "Shift Solenoid A Performance/Stuck Off",
        "P0753" to "Shift Solenoid A Electrical",
        "P0755" to "Shift Solenoid B",
        "P0756" to "Shift Solenoid B Performance/Stuck Off",
        "P0758" to "Shift Solenoid B Electrical",
        "P0760" to "Shift Solenoid C",
        "P0765" to "Shift Solenoid D",
        "P0775" to "Pressure Control Solenoid B",
        "P0776" to "Pressure Control Solenoid B Performance/Stuck Off",
        "P0795" to "Pressure Control Solenoid C",
        "P0796" to "Pressure Control Solenoid C Performance/Stuck Off",
        "P0840" to "Transmission Fluid Pressure Sensor/Switch A Circuit",
        "P0841" to "Transmission Fluid Pressure Sensor/Switch A Circuit Range/Performance",
        "P0842" to "Transmission Fluid Pressure Sensor/Switch A Circuit Low",
        "P0843" to "Transmission Fluid Pressure Sensor/Switch A Circuit High",
        "P0845" to "Transmission Fluid Pressure Sensor/Switch B Circuit",
        "P0846" to "Transmission Fluid Pressure Sensor/Switch B Circuit Range/Performance",
        "P0868" to "Transmission Fluid Pressure Low",
        "P0882" to "TCM Power Input Signal Low",
        "P0883" to "TCM Power Input Signal High",
        "P0960" to "Pressure Control Solenoid A Control Circuit/Open",
        "P0962" to "Pressure Control Solenoid A Control Circuit Low",
        "P0965" to "Pressure Control Solenoid B Control Circuit Range/Performance",
        "P2714" to "Pressure Control Solenoid D Performance/Stuck Off",
        "P2757" to "Torque Converter Clutch Pressure Control Solenoid Control Circuit Performance/Stuck Off",
        "P2769" to "Torque Converter Clutch Circuit Low",
        "P2770" to "Torque Converter Clutch Circuit High",
        "P2004" to "Intake Manifold Runner Control Stuck Open (Bank 1)",
        "P2006" to "Intake Manifold Runner Control Stuck Closed (Bank 1)",
        "P2096" to "Post Catalyst Fuel Trim System Too Lean (Bank 1)",
        "P2097" to "Post Catalyst Fuel Trim System Too Rich (Bank 1)",
        "P2098" to "Post Catalyst Fuel Trim System Too Lean (Bank 2)",
        "P2099" to "Post Catalyst Fuel Trim System Too Rich (Bank 2)",
        "P2101" to "Throttle Actuator A Control Motor Circuit Range/Performance",
        "P2106" to "Throttle Actuator Control System - Forced Limited Power",
        "P2111" to "Throttle Actuator Control System - Stuck Open",
        "P2119" to "Throttle Actuator Control Throttle Body Range/Performance",
        "P2122" to "Throttle/Pedal Position Sensor/Switch D Circuit Low",
        "P2123" to "Throttle/Pedal Position Sensor/Switch D Circuit High",
        "P2127" to "Throttle/Pedal Position Sensor/Switch E Circuit Low",
        "P2135" to "Throttle/Pedal Position Sensor/Switch A/B Voltage Correlation",
        "P2138" to "Throttle/Pedal Position Sensor/Switch D/E Voltage Correlation",
        "P2177" to "System Too Lean Off Idle (Bank 1)",
        "P2178" to "System Too Rich Off Idle (Bank 1)",
        "P2187" to "System Too Lean at Idle (Bank 1)",
        "P2188" to "System Too Rich at Idle (Bank 1)",
        "P2195" to "O2 Sensor Signal Biased/Stuck Lean (Bank 1 Sensor 1)",
        "P2196" to "O2 Sensor Signal Biased/Stuck Rich (Bank 1 Sensor 1)",
        "P2270" to "O2 Sensor Signal Biased/Stuck Lean (Bank 1 Sensor 2)",
        "P2271" to "O2 Sensor Signal Biased/Stuck Rich (Bank 1 Sensor 2)",
        "P2422" to "Evaporative Emission System Vent Valve Stuck Closed",
        "C0031" to "Left Front Wheel Speed Sensor",
        "C0034" to "Right Front Wheel Speed Sensor",
        "C0035" to "Left Front Wheel Speed Circuit Malfunction",
        "C0037" to "Left Rear Wheel Speed Sensor",
        "C003A" to "Right Rear Wheel Speed Sensor",
        "C0040" to "Right Front Wheel Speed Circuit Malfunction",
        "C0051" to "Steering Wheel Position Sensor",
        "B0001" to "Driver Frontal Stage 1 Deployment Control",
        "B0010" to "Passenger Frontal Stage 1 Deployment Control",
        "U0001" to "High Speed CAN Communication Bus",
        "U0073" to "Control Module Communication Bus A Off",
        "U0100" to "Lost Communication With ECM/PCM A",
        "U0101" to "Lost Communication With TCM",
        "U0121" to "Lost Communication With Anti-Lock Brake System Control Module",
        "U0131" to "Lost Communication With Power Steering Control Module",
        "U0140" to "Lost Communication With Body Control Module",
        "U0155" to "Lost Communication With Instrument Panel Cluster Control Module",
        "U0164" to "Lost Communication With HVAC Control Module",
        "U0401" to "Invalid Data Received From ECM/PCM A",
        "U0402" to "Invalid Data Received From TCM"
    )

    fun isGenericCode(code: String): Boolean {
        if (code.length != 5) return false
        val system = code[0].uppercaseChar()
        val digit = code[1]
        return when (system) {
            'P' -> digit == '0' || digit == '2'
            'C', 'B', 'U' -> digit == '0'
            else -> false
        }
    }

    fun classifySubsystem(code: String): String {
        if (code.length != 5) return "Unknown"
        val upper = code.uppercase()
        if (!isGenericCode(upper)) {
            return "${DtcSystem.fromPrefix(upper[0]).label} Manufacturer-Specific"
        }
        return when (upper[0]) {
            'P' -> when (upper[2]) {
                '0', '1', '2' -> "Fuel and Air Metering"
                '3' -> "Ignition System or Misfire"
                '4' -> "Auxiliary Emission Controls"
                '5' -> "Vehicle Speed, Idle Control, and Auxiliary Inputs"
                '6' -> "Computer and Auxiliary Outputs"
                '7', '8', '9' -> "Transmission and Driveline"
                'A', 'B', 'C' -> "Hybrid / Electric Propulsion"
                else -> "Powertrain Generic"
            }
            'C' -> "Chassis System"
            'B' -> "Body System"
            'U' -> "Network Communication"
            else -> "Unknown"
        }
    }

    fun describe(code: String): String? {
        val upper = code.uppercase()
        commonDescriptions[upper]?.let { return it }
        if (upper.startsWith("P030") && upper.length == 5) {
            val cyl = upper[4].digitToIntOrNull()
            if (cyl in 1..9) return "Cylinder $cyl Misfire Detected"
        }
        if (upper in setOf("P030A", "P030B", "P030C")) {
            val cyl = 10 + (upper[4] - 'A')
            return "Cylinder $cyl Misfire Detected"
        }
        if (upper.startsWith("P020") && upper.length == 5) {
            val cyl = when (upper[4]) {
                in '1'..'9' -> upper[4].digitToInt()
                in 'A'..'C' -> 10 + (upper[4] - 'A')
                else -> null
            }
            if (cyl != null) return "Cylinder $cyl Injector Circuit/Open"
        }
        if (upper.startsWith("P035") && upper.length == 5) {
            val coilIdx = when (upper[4]) {
                in '1'..'9' -> ('A' + (upper[4].digitToInt() - 1))
                in 'A'..'C' -> ('J' + (upper[4] - 'A'))
                else -> null
            }
            if (coilIdx != null) return "Ignition Coil $coilIdx Primary/Secondary Circuit"
        }
        return null
    }
}
