package com.kaivylabs.kivitunerobd.transport

import com.kaivylabs.kivitunerobd.diagnostic.protocol.VehicleProtocolProfile
import com.kaivylabs.kivitunerobd.transport.simulator.SimulatorProfile
import com.kaivylabs.kivitunerobd.transport.usb.UsbChipFamily

sealed interface ConnectionTarget {
    val label: String

    data class BluetoothClassic(
        val name: String,
        val address: String
    ) : ConnectionTarget {
        override val label: String get() = name
    }

    data class Ble(
        val name: String,
        val address: String
    ) : ConnectionTarget {
        override val label: String get() = name
    }

    data class UsbSerial(
        val name: String,
        val deviceId: Int,
        val vendorId: Int,
        val productId: Int,
        val chipFamily: UsbChipFamily,
        val preferredBaud: Int? = null,
        val rawMode: Boolean = false,
        val rawProtocol: VehicleProtocolProfile? = null
    ) : ConnectionTarget {
        override val label: String get() = name
    }

    data class WifiTcp(
        val host: String,
        val port: Int,
        val name: String = "Wi-Fi ($host:$port)"
    ) : ConnectionTarget {
        override val label: String get() = name
    }

    data class DoipEthernet(
        val host: String,
        val port: Int = 13400,
        val testerAddress: Int = 0x0E80,
        val ecuAddress: Int = 0x1000,
        val name: String = "DoIP ($host:$port)"
    ) : ConnectionTarget {
        override val label: String get() = name
    }

    data class Simulator(
        val profile: SimulatorProfile,
        override val label: String = "Protocol Simulator (Test Only)",
        val dynamicTelemetry: Boolean = true
    ) : ConnectionTarget
}
