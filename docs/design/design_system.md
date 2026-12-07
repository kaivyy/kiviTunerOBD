# kiviTunerOBD Design System & Decision Log

## Design Read

> Reading this as: Automotive OBD-II diagnostic cockpit and live telemetry mobile application for vehicle owners, home mechanics, and independent workshops, in a technical dark-graphite instrument style, dial `ENERGY 1 / RHYTHM 2 / MOTION 1`.

- **ENERGY 1 (Calm)**: Prioritizes legibility, crisp edges, and reliable numbers over visual spectacle.
- **RHYTHM 2 (Balanced)**: Distinct layouts across Compact portrait phone, Medium tablet, and Expanded 3-column cockpit (`27% / 46% / 27%` + 5 bottom metric cards) without chaotic mosaic grids.
- **MOTION 1 (Static/Functional)**: Instant state transitions with zero decorative loops or pulsing indicators.

## Decision Log (R-31 One-Line Reasons)

- **Color (`#090A10` background, `#14151E` surface, `#292A38` hairline border)**: Dark graphite reduces cockpit glare in vehicles at night while keeping instrument readouts legible.
- **Single Deliberate Accent (`#9560F5` Purple default + 5 user presets)**: Highlights active navigation state, primary actions, and the tachometer sweep without coloring every card.
- **Typography (System Geometric Sans + `tnum` tabular numerals)**: Tabular numerals prevent horizontal digit jitter during fast RPM and sensor updates.
- **Layout (Compact 1-column vs Medium 2-column vs Expanded 3-column)**: Adapts naturally to portrait phones and landscape tablets/head units without shrinking a desktop UI.
- **Corner Radii (`10dp` controls, `16dp` cards, `22dp` capsules, `28dp`/`999dp` bottom bar)**: Separates nested interactive controls from outer containers instead of making every element a pill.
- **Icons (Custom minimal `ImageVector` stroke glyphs)**: Keeps APK size minimal while ensuring every glyph matches automotive diagnostics directly.

## Verified WCAG AA Contrast Pairs

| Pair | Ratio | Normal Text (4.5:1) |
|---|---|---|
| `#F5F5F7` on `#090A10` (TextPrimary / Background) | 18.15:1 | PASS |
| `#F5F5F7` on `#14151E` (TextPrimary / Surface) | 16.69:1 | PASS |
| `#9698A8` on `#14151E` (TextSecondary / Surface) | 6.36:1 | PASS |
| `#A0A0AE` on `#151620` (NavInactive / NavSurface) | 6.97:1 | PASS |
| `#FFFFFF` on `#27203E` (Active label / Purple capsule) | 15.41:1 | PASS |
| `#B088FA` on `#27203E` (Active icon / Purple capsule) | 5.69:1 | PASS |
| `#090A10` on `#9560F5` (OnAccent / Purple Accent) | 4.96:1 | PASS |
| `#9560F5` on `#14151E` (Purple Accent / Surface) | 4.56:1 | PASS |
| `#22C55E` on `#14151E` (Success / Surface) | 7.97:1 | PASS |
| `#F59E0B` on `#14151E` (Warning / Surface) | 8.46:1 | PASS |
| `#EF4444` on `#14151E` (Danger / Surface) | 4.83:1 | PASS |
