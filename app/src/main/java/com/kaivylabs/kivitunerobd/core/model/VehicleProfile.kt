package com.kaivylabs.kivitunerobd.core.model

/** Represents a saved vehicle in the local garage, with optional ECU-derived identity metadata. */
data class VehicleProfile(
    val id: String,
    val manufacturer: String,
    val model: String,
    val modelYear: Int?,
    val engineInfo: String,
    val vin: String? = null,
    val protocol: String? = null,
    val calibrationId: String? = null,
    val cvn: String? = null,
    val supportedPidCount: Int? = null,
    val protocolProfileId: String? = null,
    val customProfileId: String? = null
) {
    val displayName: String
        get() = listOfNotNull(
            manufacturer.takeIf { it.isNotBlank() },
            model.takeIf { it.isNotBlank() },
            modelYear?.toString()
        ).joinToString(" ").ifBlank { "Unnamed Vehicle" }
}

data class DecodedVinInfo(
    val wmi: String,
    val region: String,
    val manufacturer: String?,
    val modelYear: Int?,
    val checkDigitValid: Boolean
)

/** Validates and decodes ISO 3779 17-character Vehicle Identification Numbers (excluding I, O, and Q). */
object VinValidator {
    private val vinRegex = Regex("^[A-HJ-NPR-Z0-9]{17}$")
    private val checkWeights = intArrayOf(8, 7, 6, 5, 4, 3, 2, 10, 0, 9, 8, 7, 6, 5, 4, 3, 2)

    private val modelYearTable = mapOf(
        'V' to 1997, 'W' to 1998, 'X' to 1999, 'Y' to 2000,
        '1' to 2001, '2' to 2002, '3' to 2003, '4' to 2004, '5' to 2005,
        '6' to 2006, '7' to 2007, '8' to 2008, '9' to 2009,
        'A' to 2010, 'B' to 2011, 'C' to 2012, 'D' to 2013, 'E' to 2014,
        'F' to 2015, 'G' to 2016, 'H' to 2017, 'J' to 2018, 'K' to 2019,
        'L' to 2020, 'M' to 2021, 'N' to 2022, 'P' to 2023, 'R' to 2024,
        'S' to 2025, 'T' to 2026
    )

    private val wmiManufacturers = mapOf(
        "JTD" to "Toyota", "JT2" to "Toyota", "JTE" to "Toyota", "JTH" to "Lexus", "JTK" to "Toyota / Scion",
        "JHM" to "Honda", "1HG" to "Honda", "2HG" to "Honda", "5J6" to "Honda", "JHL" to "Honda",
        "JN1" to "Nissan", "1N4" to "Nissan", "3N1" to "Nissan", "JN8" to "Nissan / Infiniti",
        "JM1" to "Mazda", "JMZ" to "Mazda", "JF1" to "Subaru", "JF2" to "Subaru", "4S3" to "Subaru",
        "JS2" to "Suzuki", "JA3" to "Mitsubishi", "JA4" to "Mitsubishi", "MHF" to "Toyota Indonesia",
        "MHK" to "Daihatsu Indonesia", "MH1" to "Honda Indonesia", "MHR" to "Honda Indonesia",
        "MHY" to "Suzuki Indonesia", "MMB" to "Mitsubishi", "MR0" to "Toyota Thailand",
        "KMH" to "Hyundai", "KNA" to "Kia", "KND" to "Kia", "KNE" to "Kia",
        "WBA" to "BMW", "WBS" to "BMW M", "WDB" to "Mercedes-Benz", "WDD" to "Mercedes-Benz",
        "W1K" to "Mercedes-Benz", "W1N" to "Mercedes-Benz", "WAU" to "Audi", "WA1" to "Audi",
        "WVW" to "Volkswagen", "WV1" to "Volkswagen", "3VW" to "Volkswagen", "1VW" to "Volkswagen",
        "WP0" to "Porsche", "WP1" to "Porsche", "W0L" to "Opel / Vauxhall",
        "VF1" to "Renault", "VF3" to "Peugeot", "VF7" to "Citroen", "ZFA" to "Fiat", "ZAR" to "Alfa Romeo",
        "YV1" to "Volvo", "YS3" to "Saab", "SAL" to "Land Rover", "SAJ" to "Jaguar", "SCC" to "Lotus",
        "1FA" to "Ford", "1FM" to "Ford", "1FT" to "Ford", "WF0" to "Ford Europe",
        "1G1" to "Chevrolet", "1GC" to "Chevrolet", "KL1" to "GM Korea", "1C4" to "Chrysler / Jeep",
        "5YJ" to "Tesla", "7SA" to "Tesla", "LRW" to "Tesla China",
        "LHG" to "Honda China", "LFV" to "FAW-Volkswagen", "LSG" to "SAIC-GM", "MNB" to "Ford Thailand"
    )

    fun normalize(raw: String): String = raw.trim().uppercase()

    fun isValid(raw: String): Boolean {
        val normalized = normalize(raw)
        return normalized.matches(vinRegex)
    }

    fun hasValidCheckDigit(raw: String): Boolean {
        val vin = normalize(raw)
        if (!vin.matches(vinRegex)) return false
        var sum = 0
        for (i in 0 until 17) {
            val weight = checkWeights[i]
            if (weight == 0) continue
            val value = transliterateChar(vin[i]) ?: return false
            sum += value * weight
        }
        val expected = when (val rem = sum % 11) {
            10 -> 'X'
            else -> ('0'.code + rem).toChar()
        }
        return vin[8] == expected
    }

    fun decode(raw: String): DecodedVinInfo? {
        val vin = normalize(raw)
        if (!vin.matches(vinRegex)) return null
        val wmi = vin.substring(0, 3)
        val region = when (vin[0]) {
            in 'A'..'H' -> "Africa"
            in 'J'..'R' -> "Asia"
            in 'S'..'Z' -> "Europe"
            in '1'..'5' -> "North America"
            '6', '7' -> "Oceania"
            '8', '9' -> "South America"
            else -> "Unknown"
        }
        return DecodedVinInfo(
            wmi = wmi,
            region = region,
            manufacturer = wmiManufacturers[wmi],
            modelYear = modelYearTable[vin[9]],
            checkDigitValid = hasValidCheckDigit(vin)
        )
    }

    private fun transliterateChar(ch: Char): Int? = when (ch) {
        in '0'..'9' -> ch.digitToInt()
        'A', 'J' -> 1
        'B', 'K', 'S' -> 2
        'C', 'L', 'T' -> 3
        'D', 'M', 'U' -> 4
        'E', 'N', 'V' -> 5
        'F', 'W' -> 6
        'G', 'P', 'X' -> 7
        'H', 'Y' -> 8
        'R', 'Z' -> 9
        else -> null
    }
}
