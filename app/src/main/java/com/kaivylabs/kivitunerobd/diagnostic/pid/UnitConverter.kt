package com.kaivylabs.kivitunerobd.diagnostic.pid

import com.kaivylabs.kivitunerobd.core.model.DistanceUnit
import com.kaivylabs.kivitunerobd.core.model.PressureUnit
import com.kaivylabs.kivitunerobd.core.model.SpeedUnit
import com.kaivylabs.kivitunerobd.core.model.TemperatureUnit
import com.kaivylabs.kivitunerobd.core.model.UnitPreferences

enum class PidCategory {
    ENGINE,
    TEMPERATURE,
    AIR_FUEL,
    ELECTRICAL,
    EMISSIONS,
    COUNTERS,
    EV_BATTERY,
    OEM_ENHANCED
}

enum class UnitKind {
    NONE,
    RPM,
    SPEED_KMH,
    TEMP_C,
    PRESSURE_KPA,
    PRESSURE_PA,
    PERCENT,
    MAF_GS,
    VOLTAGE,
    TIMING_DEG,
    SECONDS,
    MINUTES,
    DISTANCE_KM,
    LAMBDA,
    FUEL_RATE_LH,
    TORQUE_NM,
    CURRENT_MA,
    CURRENT_A,
    POWER_KW,
    STEPS,
    MILLISECONDS
}

object UnitConverter {
    fun convert(value: Double, kind: UnitKind, prefs: UnitPreferences): Pair<Double, String> = when (kind) {
        UnitKind.NONE -> value to ""
        UnitKind.RPM -> value to "RPM"
        UnitKind.SPEED_KMH -> when (prefs.speed) {
            SpeedUnit.KMH -> value to SpeedUnit.KMH.label
            SpeedUnit.MPH -> (value * 0.6213711922) to SpeedUnit.MPH.label
        }
        UnitKind.TEMP_C -> when (prefs.temperature) {
            TemperatureUnit.CELSIUS -> value to TemperatureUnit.CELSIUS.label
            TemperatureUnit.FAHRENHEIT -> (value * 9.0 / 5.0 + 32.0) to TemperatureUnit.FAHRENHEIT.label
        }
        UnitKind.PRESSURE_KPA -> when (prefs.pressure) {
            PressureUnit.KPA -> value to PressureUnit.KPA.label
            PressureUnit.PSI -> (value * 0.1450377377) to PressureUnit.PSI.label
        }
        UnitKind.PRESSURE_PA -> when (prefs.pressure) {
            PressureUnit.KPA -> value to "Pa"
            PressureUnit.PSI -> ((value / 1000.0) * 0.1450377377) to PressureUnit.PSI.label
        }
        UnitKind.PERCENT -> value to "%"
        UnitKind.MAF_GS -> value to "g/s"
        UnitKind.VOLTAGE -> value to "V"
        UnitKind.TIMING_DEG -> value to "deg"
        UnitKind.SECONDS -> value to "s"
        UnitKind.MINUTES -> value to "min"
        UnitKind.DISTANCE_KM -> when (prefs.distance) {
            DistanceUnit.KM -> value to DistanceUnit.KM.label
            DistanceUnit.MILES -> (value * 0.6213711922) to DistanceUnit.MILES.label
        }
        UnitKind.LAMBDA -> value to "lambda"
        UnitKind.FUEL_RATE_LH -> value to "L/h"
        UnitKind.TORQUE_NM -> value to "Nm"
        UnitKind.CURRENT_MA -> value to "mA"
        UnitKind.CURRENT_A -> value to "A"
        UnitKind.POWER_KW -> value to "kW"
        UnitKind.STEPS -> value to "steps"
        UnitKind.MILLISECONDS -> value to "ms"
    }
}
