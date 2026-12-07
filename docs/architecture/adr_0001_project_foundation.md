# ADR 0001: Phase 0 Project Foundation

- **Status**: Accepted
- **Date**: 2026-12-06

## Context

`kiviTunerOBD` is an independent Android OBD-II diagnostic and live monitoring application targeting smartphones, tablets, and automotive head units with ELM327-compatible Bluetooth Classic, BLE, USB OTG, and Wi-Fi adapters.

## Decisions

1. **Application ID & Modular Monolith**:
   - Namespace and `applicationId`: `com.kaivylabs.kivitunerobd` (debug suffix `.debug`).
   - Single `:app` Gradle module organized by domain boundaries (`app/`, `core/`, `diagnostic/`, `transport/`, `data/`, `features/`, `design/`, `navigation/`).
2. **Lean Dependency Footprint**:
   - Native AndroidX, Jetpack Compose (BOM `2026.06.01`), Navigation Compose `2.9.8`, Jetpack DataStore Preferences `1.3.0`, Lifecycle `2.10.0`, Kotlin `2.2.21`, and Kotlin Coroutines `1.11.0` only.
   - Deferred DI frameworks (Hilt/Koin), ORMs (Room), and charting libraries (`MPAndroidChart`) in favor of `AppContainer`, Android native SQLite WAL APIs, and Compose `Canvas` instruments.
3. **Clean-Room Protocol Implementation**:
   - Audited open-source OBD-II reference implementations for license boundaries, protocol edge cases, and adapter quirks (`docs/research/obdmobile_analysis.md`). No code or undocumented asset databases are copied.
4. **Build & Release Hardening**:
   - R8 minification (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`) enabled on release builds.
   - Release signing read strictly from environment variables (`KIVITUNEROBD_KEYSTORE_PATH`, etc.) and never committed.

## Consequences

- Small baseline APK footprint and fast cold startup with lazy `AppContainer` initialization.
- Clear separation allows protocol and simulator work in Phase 1 to remain 100% JVM-testable without Android UI coupling.
