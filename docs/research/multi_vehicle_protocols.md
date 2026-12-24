# Multi-Vehicle Diagnostic Protocols & Clean-Room Reference Architecture

This document summarizes international automotive diagnostic standards, academic literature, and open-source protocol ecosystems evaluated during clean-room engineering of **kiviTunerOBD** multi-vehicle support. Zero third-party copyleft source code was copied; all implementations are original Kotlin modules.

## 1. Standards & Academic Protocol Matrix

| Vehicle Category | Standard / Protocol | Physical / Transport Layer | Addressing & Framing | Diagnostic Services & Sensors |
|---|---|---|---|---|
| **Passenger Cars (~1996-2020)** | SAE J1979 / EOBD / ISO 15031 | CAN (ISO 15765-4), KWP2000 (ISO 14230), ISO 9141-2, SAE J1850 | 11-bit (`7DF`/`7E0`/`7E8`), 29-bit (`18DAF1xx`), 3-byte legacy header + physical fallback (`ATSH81xxF1`/`ATSH80xxF1`) | Modes `01`-`0A`: PIDs, 2-byte J2012 DTCs (physical ECM UDS `19 02` `0D`/`0F`/`2F`/`FF` & K-Line KWP fallbacks even when `MIL OFF`), Freeze Frame, Readiness, Mode `05`/`06`, Mode `09` |
| **Automatic Transmission (TCM, Read-Only)** | SAE J1979 + ISO 14229-1 UDS | ISO 15765-4 CAN 11-bit / 29-bit | Physical TCM headers (`7E1 -> 7E9`, `18DA18F1 -> 18DAF118`), `NonCancellable` ECM header restore | Strictly read-only: Mode `03`/`07`/`0A` + Default-Session UDS `19 02` (NRC `0x31` fallback), non-TCM echo filtering |
| **JDM / JOBD (~2000-2013 Asia)** | JOBD over ISO 9141-2 / ISO 14230 (KWP2000) | K-Line 9600 / 10400 baud via 16-pin connector | Custom `ATIB`, `ATIIA` (`10`..`13`), 3/4-byte `ATSH81xxF1`/`ATSH80xxF1` + twin retry, `ATPC`+`ATFI` fast-skip, `ATWM` keep-alive, Nissan 1-byte header (`ATBD`) | Enhanced Mode `21xx` local ID blocks + Mode `13`/`1300`/`13FF00`/`130000`/`13FFFF`, Service `0x17` (`17FF00` -> `57`) & Mode `18` (`00`/`01`/`02` `FF00`/`0000`/`FFFF`, 3-byte, 2-byte status-less, multi-line) DTCs |
| **Modern ICE & Hybrid (OBDonUDS)** | ISO 14229-1 (UDS) + SAE J1979-2 | CAN (ISO 15765-2 DoCAN) / CAN-FD / DoIP | Physical & functional UDS requests, ISO-TP multi-frame | `0x10` Session, `0x22` ReadDataById, `0x19 02` 3-byte DTC+FTB, `0x14` Clear, `0x3E` TesterPresent |
| **EV / PHEV / ZEV (ZEVonUDS)** | SAE J1979-3 + ISO 14229-1 | CAN / ISO 13400-2 (DoIP Ethernet) | Standard UDS + manufacturer BMS ECU IDs | HV Pack Voltage/Current/Power, SoC, SoH, Pack Temp, Cell Min/Max Voltage, `OBDb` signal sets |
| **Motorcycles (Euro 5+ & Legacy)** | ISO 19689:2016 (6-pin CAN/K-Line), Pre-Euro 5 KWP2000, Honda PGM-FI Keihin | CAN 500 kbps or K-Line `10400` (`L9637D` / USB FTDI KKL) + 3/4/6-pin breakout | Standard OBD-II/UDS, ISO-14230 (`0x33`/`0x11`/`0x10`/`0x12`), or Honda `70ms/120ms` break (`FE 04 72 8C` + `72 05 00 F0 99`) | Mode `01`/Mode `21` or Honda live tables (`0x17`/`0x11`/`0x10`), OBD-II & Honda blink DTCs (`0x74`/`0x73`/`0x60`) |
| **Commercial / Diesel Heavy-Duty** | SAE J1939-73 | 29-bit CAN (250 / 500 kbps) | Priority + PGN + Source Address (no ISO-TP PCI for single-frame PGNs) | PGNs `61444`, `65262`, `65263`, `65265`, `65270`, `65271`, `DM1` (`65226`) & `DM2` (`65227`) SPN/FMI |
| **GM OBD-I / Opel Blazer (pre-OBD2)** | GM ALDL 8192 baud | Single-wire 5V/12V UART (Pin M / Pin 9, 8N1) via FTDI USB ALDL cable | Half-duplex echo + length (`len+0x55`) + 2's complement checksum | Mode `01` full ECM telemetry frame (TunerPro `.adx` XML offsets) + 2-digit malfunction masks |
| **Legacy Direct K-Line** | KWP2000 Direct, VAG KW1281, BMW DS2, Nissan Consult I | FTDI / CP210x KKL USB interface (5-baud or 25ms fast-init break) | Framing checksums / complement byte handshakes (`KW1281`, `0xFF 0xFF 0xEF`) | Direct register/block reads & fault table queries |
| **Next-Gen Vehicle Networks** | ISO 13400-2 (DoIP) | Automotive Ethernet / Wi-Fi LAN TCP & UDP port `13400` | `0x02 0xFD` DoIP header (`0x0001`/`0x0004` UDP Ident, `0x0005`/`0x0006` Routing, `0x8001` Diag) | Unbounded UDS payload streaming without 4095-byte ISO-TP limits |

## 2. Clean-Room Open-Source & Standards Ecosystem

- **OBDb (`github.com/OBDb`)** (CC BY-SA 4.0): Community JSON (`signalsets/v3/`) mapping UDS PIDs/headers and bit-level scaling formulas across Toyota, Honda, Hyundai, Kia, Ford, BMW, VW, Mazda, Subaru, Mitsubishi, and EVs. Supported via in-app JSON import.
- **OpenDBC (`commaai/opendbc`)** (MIT): Reference signal definitions and scaling verification.
- **OVMS**: EV battery / BMS telemetry reference architecture.
- **GM ALDL & TunerPro `.adx` Ecosystem** (`aldl-py`, `aldl_echo`, `OBD1Scanner`): Reference specs for 8192 baud 2's complement checksum, half-duplex echo cancellation, and `.adx` XML channel layouts.
- **Legacy K-Line References** (`freediag`, `OBD2_K-line_Reader`, `Keyword-Protocol-2000`, `openconsult`, `LibSSM2`): Physical timing specs (5-baud init vs 25ms fast-init) and block handshakes.
- **UDS & DoIP References** (`DiagTools` ISO 14229 / ISO 13400-2, `python-udsoncan`, SAE J1979-2/3 specs): Session control, negative response code handling, and DoIP TCP/UDP framing.
- **Safety Boundaries (UNECE R155/R156 & ISO/SAE 21434 awareness)**: `kiviTunerOBD` restricts UDS, JOBD, J1939, DoIP, and ALDL paths strictly to **non-destructive read/clear diagnostics** (zero ECU flash programming, zero seed-key brute-forcing, and zero actuator/routine writes without explicit protocol safety).

## 3. Hardware Adapter Compatibility Summary

| Adapter Category | Works With | Limitations |
|---|---|---|
| **ELM327 v1.5 (PIC18F25K80) / STN / OBDLink** | OBD-II, EOBD, JOBD Pin 7 K-Line (`ATIB`/`ATIIA`/`ATSH`), UDS, EV CAN, J1939, Euro 5 Moto | Cannot speak 8192 baud GM ALDL or legacy 5V Suzuki Pin 9 SDL (non-Pin 7 K-Line); low-cost v2.1 clones often drop K-Line timing |
| **USB FTDI ALDL / KKL 409.1 Cable** | Opel Blazer GM ALDL (`8192` baud), `Direct USB K-Line` (`10400` baud ISO-14230 & Honda PGM-FI Keihin via `Raw FTDI`), `KW1281` / `DS2` / `Consult I` codecs | Requires Android USB OTG Host + vehicle-specific pin breakout (12-pin ALDL / 4-pin Honda / 3-6 pin Moto); strict 5-baud-only ECUs stay on ELM327 v1.5 |
| **Ethernet USB-C / ENET / Vehicle Wi-Fi LAN** | Modern DoIP vehicles (`ISO 13400-2`, TCP/UDP `13400`) | Vehicle gateway must expose DoIP interface on LAN |
| **Proprietary Encrypted Dongles (`ThinkDiag` / `Kingbolen Ediag`) & Handhelds** | Vendor-specific diagnostic software / built-in handheld screens (`YA`/`S`-series) only | Uses encrypted binary firmware rather than standard ELM327 `AT` commands; use `ELM327 v1.5` (`PIC18F25K80`) for OBD-II/JOBD Pin 7 K-Line or `USB FTDI` for true OBD-1 |
