# WorldFlightTracker — Test & Verification Plan

## 1. Automated JVM & Robolectric Test Matrix (70 Tests across 6 Suites)

1. **Spherical Geodesy, Web Mercator & Multi-Leg Track Solver (`FlightGeodesicTest` — 18 tests)**
   - Web Mercator projection (`latLonToScreenOffset`, `screenOffsetToLatLon`), focal-point-anchored cursor/pinch zoom (`0.0 px` Mercator drift), and nearest-aircraft hit-testing (`>= 48.dp` target radius) including across the `±180°` Pacific antimeridian.
   - G1-tangent banked-turn planned route (`computePlannedRouteSegments`), Cubic Hermite measured-track curve reconstruction for airliners, 1:1 GPS preservation for helicopters, and 25 FPS curvilinear avionics dead-reckoning (`AvionicsTrajectoryIntegrator`).

2. **Live ADS-B, 52-Hub Scheduler, Offline 5,797-Airport Catalog & Registry Parsers (`FlightRepositoryTest` — 12 tests)**
   - Parses OpenSky `/api/states/all` and `/api/tracks/all`, `opendata.adsb.fi` / `api.adsb.lol` v2 avionics telemetry (`r`, `t`, `desc`, `ownOp`, `dbFlags`, Mode-S FMS targets), `ADSBdb` / `HexDB` route & aircraft registry JSON, and NOAA METAR JSON.
   - Verifies 52-hub viewport-priority polling schedule, transoceanic (`AFR489` Brazil -> Paris) route-track reconciliation, Oakland go-around landing disambiguation, low-altitude MLAT spike suppression, and spoken runway designator extraction.

3. **Dual-Mode ATC Radio Engine, VHF Audio DSP & Parallel-Runway AI Context (`AtcPhraseologyAndDspTest` — 15 tests)**
   - Converts ICAO airline & general-aviation callsigns, spoken compound flight numbers, and LiveATC channel rankings while respecting Radio-Act restricted jurisdictions (`RJTT`, `RKSI`, `EGLL`, `EDDF`).
   - Verifies `320–2,850 Hz` biquad VHF band-pass DSP, adaptive p20 noise-floor VAD, p85 auto-gain, 8 kHz anti-aliased decimation, odd-chunk RIFF WAV parsing, Gemini Flash-Lite dynamic model ranking, single-aircraft conversation thread isolation, `0 kt` hold-short runway candidate inclusion (`KLAX` `25R` vs `25L`), and 1-to-1 single-runway highlighting.

4. **Practical Travel Intelligence, Helicopter Ownership & Multi-Shift Stopovers (`FlightPracticalPlanningTest` — 7 tests)**
   - Verifies bidirectional IATA ⇔ ICAO flight normalization (`JL6` ⇔ `JAL6`), quota-cached AirLabs v9 live/timetable/routes fallback, Zero-Key vs. BYOK operational health badges (`順調（定刻通り）` / `飛行順調` / `気象情報なし` / `遅延警戒` / `事前フライト計画`), and Ontario (`KONT`) Runway 26L extended-centerline final approach switchover.
   - Verifies ICAO Doc 8643 helicopter classification, city-helipad origin guard, multi-shift helipad & hospital-pad stopover partitioning (without splitting high-altitude oceanic gaps), Belgium `OO-` country lookup, stale reused-registration type guard (`OO-STZ`), and police/medevac/corporate/military owner classification.

5. **MVVM ViewModel State, LiveATC Session Locks & Snapshot Codec (`FlightTrackerViewModelTest` — 8 tests)**
   - Verifies live refresh sweeps, region/search filtering, historical track & METAR reconciliation, embedded LiveATC channel switching & explicit user-pause locks, airport-scoped runway highlight priority, and NaN/corrupt JSON snapshot rejection.

6. **Adaptive Multi-Form-Factor & Accessibility UI Gate (`AdaptiveFlightTrackerUiTest` — 10 tests)**
   - Verifies Phone (`w360dp`), Foldable Tabletop & Book (`FoldingFeature.State.HALF_OPENED`), Tablet (`w860dp`), and Android Laptop / Desktop (`w1440dp`) postures, `>= 48.dp` unclipped touch targets, fixed-height (`0.0 px` jitter) AI transcription telemetry header, live `JA ⇄ EN` UI language switching, pre-flight `JL6` search & Custom Tab side-sheet launch, and helicopter owner/model + purple prior-leg stopover toggle chips.

## 2. Quick Verification Commands

```bash
./gradlew testDebugUnitTest lintDebug assembleDebug
```
