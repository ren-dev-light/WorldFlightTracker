# WorldFlightTracker

[![CI](https://github.com/ren-dev-light/WorldFlightTracker/actions/workflows/ci.yml/badge.svg)](https://github.com/ren-dev-light/WorldFlightTracker/actions/workflows/ci.yml)
[![Release](https://img.shields.io/badge/Release-v1.0.1-2ea44f.svg)](https://github.com/ren-dev-light/WorldFlightTracker/releases)
[![Platform](https://img.shields.io/badge/Platform-Android_8.0%2B_%C2%B7_Googlebook-3DDC84.svg)](https://github.com/ren-dev-light/WorldFlightTracker/releases)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)

🌐 **Languages**: **English** | **[日本語 (README.ja.md)](./README.ja.md)**

**Real-Time Global ADS-B Flight & Rotorcraft Radar, GPS Runway Visualizer, Practical Travel Intelligence, and Dual-Mode LiveATC + AI Radio Transcription Console for Googlebook & Android (8.0+)**

![Global Real-Time Day/Night & Satellite Night Lights Radar](docs/screenshots/01-global-day-night-radar.jpg)

`WorldFlightTracker` is a native Kotlin + Jetpack Compose Android application that combines global 25 FPS ADS-B aircraft tracking, astronomical day/night + NOAA-21 VIIRS night-light satellite imagery, zoomed-in airport runway visualization (`Z11..Z18`), in-pane `LiveATC.net` radio streaming with real-time BYOK AI transcription/translation, and practical flight schedule, gate, weather, and terminal walking intelligence, with zero required subscription fees.

📖 **Engineering & Design Notes**: [Building WorldFlightTracker: Synchronizing LiveATC Radio, AI Transcription, and Unfiltered ADS-B on Googlebook](https://fieldandlore.com/worldflighttracker-adsb-liveatc-googlebook/) (*Field & Lore*)

---

## Installation

Pre-built signed APKs are published on [**GitHub Releases**](https://github.com/ren-dev-light/WorldFlightTracker/releases). Scroll to the **`Assets`** section of the latest release, download the `.apk` file (`Android 8.0+`), and open it on your device to install (no build tools required).

---

## Screenshot Highlights

### 1. LiveATC Radio + Real-Time AI Transcription, Speaking-Aircraft Sonar & Active Runway Highlighting
When an ATC controller or pilot speaks on the tuned `LiveATC.net` feed, `WorldFlightTracker` captures the app's internal audio (never touching the microphone), transcribes and translates each transmission in real time, pulses the speaking aircraft (`TX: DAL553`) emerald green on the map, and lights up the exact instructed runway (`★ RWY 24L`).

![KLAX LiveATC AI Transcription & Runway 24L Highlight](docs/screenshots/02-liveatc-ai-runway-en.jpg)

### 2. Practical Travel Diagnostics, Schedule/Gate Verification & Terminal Walking Guides
Select any commercial airliner (or search an upcoming flight number before departure) to view live landing ETA in destination local time, departure/arrival METAR weather checks, surface runway-queue congestion diagnostics, terminal/gate walking times, and optional free AirLabs timetable/gate numbers (`Dep: T3 · Gate D02`).

| Verified Route, On-Time Gate Briefing & Departure Turn | Airport Terminal, Gate Walk & Transfer Guide |
| :---: | :---: |
| ![Verified Route, On-Time Gate Briefing & Ocean Departure Turn](docs/screenshots/03-practical-schedule-gate.jpg) | ![Expanded Airport Terminal, Gate Walk & Transfer Guide](docs/screenshots/03b-terminal-walk-guide.jpg) |

### 3. Rotorcraft / Helicopter Intelligence, Agency Ownership & Multi-Shift Track History
Helicopters render with a dedicated spinning 4-blade rotor silhouette, exact 1:1 GPS orbit tracks, automatic public-registry owner & model lookup (`PASADENA POLICE DEPARTMENT`, `ORANGE COUNTY SHERIFF'S DEPARTMENT`), and color-coded multi-shift history separating earlier flight legs (purple + `⏸ 5m stop` landing pins) from the current active patrol leg (cyan).

| Live Tactical Patrol Orbits (`N224KB` · Pasadena PD) | Multi-Shift Stopover History (`N183SD` · Purple Prior Legs) |
| :---: | :---: |
| ![Pasadena Police Helicopter Concentric Patrol Orbits](docs/screenshots/04b-helicopter-police-orbit-en.jpg) | ![Helicopter Multi-Shift Patrol, Stopover Pins & Sheriff Ownership](docs/screenshots/04-helicopter-shift-patrol-en.jpg) |

---

## Visual Display & Map Legend Guide (What Every Color, Line & Badge Means)

### Aircraft Icons & Altitude / Status Colors

| Visual Element | Meaning |
| :--- | :--- |
| **Swept-Wing Jet Icon** | Fixed-wing aircraft (commercial airliners, cargo jets, business jets, general aviation), rotated to live true track/heading. |
| **4-Blade Rotor Icon** | Rotorcraft / helicopter (classified via ICAO Doc 8643 equipment designators & tactical callsigns). Rotor blades spin while airborne and stop when parked on a helipad. |
| **Yellow Icon + Pulsing Ring** | **Currently Selected Aircraft**. Shows full callsign, altitude (`ft` or `GND`), and ground speed (`kt`). |
| **Emerald Green Icon + Dual Sonar Waves (`TX: CALLSIGN`)** | **Speaking on ATC Radio Right Now**. Lights up for 14 seconds whenever the aircraft's callsign is matched in a live AI radio transcript or active Simulated ATC transmission. |
| **Mint Cyan Icon** | High-altitude cruise (`>= 28,000 ft`). |
| **Sky Blue Icon** | Mid-altitude climb / descent (`12,000 – 27,999 ft`). |
| **Lavender Purple Icon** | Low-altitude flight (`< 12,000 ft`, terminal approach, local VFR, or helicopter patrol). |
| **Crisp White Icon (`GND`)** | On the ground (taxiing, holding short of a runway, or parked at a gate/helipad). |
| **Fading Tail + Short Forward Dash** | Zoom-proportional recent wake trail and short velocity vector on unselected aircraft (toggleable from the top toolbar). |

### Selected Aircraft Route Lines & Stopover Markers

| Line / Marker | Meaning |
| :--- | :--- |
| **Solid Cyan Line** | **Current Flight's Measured GPS Track**. Built strictly from real ADS-B transponder coordinates (`OpenSky Network` track API + live 5-second packets) from the most recent takeoff onward, with zero fabricated back-projections. |
| **Semi-Transparent Purple Line + `⏸ XXm stop` Pin** | **Prior Flight Leg (Before Landing / Shift Break / Turnaround)**. When an airframe landed earlier, rested or refueled on a helipad/apron, and took off again, earlier legs are preserved in purple with the exact ground-stop duration at each landing spot. Toggleable anytime via the **`Prior Track ON/OFF`** chip on the map or right console. |
| **Dashed Amber Line** | **Planned Forward Trajectory**. Exits smoothly (`G1` tangent continuity) along the aircraft's live nose heading using a physics-based bank turn radius before joining the spherical Great-Circle path (and METAR headwind-aligned Final Approach Fix) to the destination airport. For helicopters without a scheduled destination, displays a short 2–5 NM heading vector. |

### Airport Dots, Runways (`Z11..Z18`) & Operational Badges

| Map / Card Indicator | Meaning |
| :--- | :--- |
| **Airport Dot & ICAO Code (`RJTT`, `KLAX`)** | Commercial and regional airports from the offline 5,797-airport spatial catalog. The destination airport is ringed in amber. |
| **Blue Runway Strip + Threshold Chevrons + `RWY 24R`** | Physical GPS-aligned airport runway strips (6,713 runway pairs worldwide) automatically revealed at zoom levels **`Z11 – Z18`** with landing-direction arrows and collision-free runway number badges. |
| **Emerald Green Runway (`★ RWY 24L`)** | **Active ATC-Instructed Runway**. Lights up 1-to-1 when the latest ATC radio transcript (or a user-clicked transcript thread card) instructs takeoff, landing, lineup, or crossing on that exact runway. |
| **`🟢 On Time · Smooth` / `Smooth Flight Pace`** | **Green Operational Health**: Confirmed on schedule via Timetable API (`On Time · Smooth`) or flying at normal speed/altitude with favorable origin & destination METAR weather and no surface taxi queue (`Smooth Flight Pace`). |
| **`🟡 Delay Caution` / `🔴 Weather / Queue Delay Alert`** | **Yellow / Red Operational Diagnostics**: Flags reported schedule delays, crosswinds/gusts (`>= 25 kt`), thunderstorms (`TS`), snow/fog/low-visibility METARs, or `>= 6` aircraft queued near departure thresholds. |
| **`🔵 Pre-Flight Plan`** | **Unflown / Future Flight Search Mode**: Activated when you search a scheduled flight number (e.g., `JL6`, `NH106`) in the Flights tab while that flight is not currently airborne. Previews the full Great-Circle route, block time, time-zone difference, and terminal walking guides up to 1 month ahead. |

### Earth & Space Map Layers (Top-Left Map Chip)

Tap the top-left map style chip (`Real-Time Day/Night + Night Lights` by default) to cycle through 3 watermark-free global layers:
1. **Real-Time Day/Night + Night Lights *(Default)***: Blends high-resolution sunlit satellite imagery (`Esri World_Imagery` down to `Z18` airport aprons) across the live astronomical solar twilight curve into daily NOAA-21 VIIRS nighttime city and offshore fleet lights on Earth's night side.
2. **Daily Satellite Night (`NOAA-21`)**: Full-globe nighttime city radiance from the Suomi NPP / NOAA-21 VIIRS sensor.
3. **Space Night Lights + City Labels**: High-contrast dark-space NASA Black Marble night lights overlaid with crisp country borders and city names.

---

## Core Capabilities & How Things Work

### 1. Hybrid Quota-Safe Global ADS-B Engine (`<= 10,000` Live Aircraft)
- **Instant Global Bootstrap + 52-Hub Rolling Refresh**: Runs a 1-shot global `OpenSky Network` sweep on startup so every continent populates immediately, then continuously polls 52 global 250 NM coverage hubs via `opendata.adsb.fi` every 5 seconds with viewport-priority scheduling (`>= 1.75s` serialized spacing to prevent `HTTP 429` throttling).
- **25 FPS Avionics Dead-Reckoning & MLAT Spike Filtering**: Integrates live ground speed, bank angle (`roll`), turn rate (`track_rate`), and true heading across the sphere at 25 FPS with bounded catch-up interpolation, while suppressing low-altitude multipath MLAT speed/heading spikes.
- **Physical Runway-Centerline Destination & Origin Reconciliation**: Overrides stale crowd-sourced route entries when an aircraft's real GPS departure point or 3-degree final-approach runway centerline alignment proves a different origin or landing airport (for example, distinguishing Ontario `KONT` final approach from nearby San Bernardino `KSBD`, or preventing downtown rooftop helipads from claiming nearby municipal airports).

### 2. Dual-Mode ATC Radio Console (`REAL LIVE ATC` + `SIMULATED ATC`)
- **Mode A: In-Pane `REAL LIVE ATC` (`LiveATC.net` & Optional Local SDR)**:
  - Automatically identifies the nearest ATC facility and recommends the active sector communicating with the selected aircraft (`Ground`, `Tower`, `Approach`, or `Center`).
  - Streams audio directly inside the right console pane with native **Play / Pause / Disconnect** controls and **1-tap channel switcher chips**, without covering the radar map.
  - **Experimental Local SDR Integration**: Home radio hobbyists running a Raspberry Pi or PC with RTL-SDR (`readsb` / `dump1090` `aircraft.json` and/or `RTLSDR-Airband` Icecast audio over Wi-Fi/LAN or Tailscale) can link their local URLs in Settings to merge zero-latency local ADS-B traffic onto the map and stream their own home-antenna VHF audio directly through the in-pane player, AI transcriber, and runway highlighter (mutually exclusive with `LiveATC.net` and `Simulated ATC` so two audio feeds never overlap).
  - Tip: Click **`Hide Official Player` / `Show Official Player`** to collapse or inspect the embedded stream status frame.
- **Mode B: Worldwide `SIMULATED ATC` (Offline VHF Synthesizer)**:
  - Generates realistic multi-turn ICAO Controller-Pilot dialogue from the selected aircraft's live altitude, speed, heading, climb/descent rate, nearby traffic, and live NOAA METAR wind/QNH.
  - Processes synthesized speech through a real-time **`320 – 2,850 Hz` biquad VHF band-pass filter**, AM soft-clipping, background carrier hiss, and PTT squelch clicks.
  - Works everywhere on Earth, including countries where third-party internet streaming of live aviation radio is restricted by law (such as Japan's Radio Act Article 59 or the UK Wireless Telegraphy Act, where clear bilingual legal explanations are shown).

### 3. Real-Time AI ATC Transcription, Translation & Thread Filtering (Optional Free BYOK)
- **Multi-Provider Support**: Works with **Google Gemini** (auto-discovers your key's fastest active `Flash-Lite` multimodal model via `/v1beta/models`), **OpenAI** (`whisper-1` + `gpt-4o-mini`), or **Groq** (`whisper-large-v3-turbo` + `llama-3.3-70b-versatile`), translating live ATC English into **8 languages** (`日本語`, `English`, `한국어`, `繁體中文`, `简体中文`, `Español`, `Français`, `Deutsch`).
- **Radar-Contextualized Prompting**: Feeds all live ADS-B callsigns within `85 NM` (including `0 kt` aircraft holding short at runway thresholds!), valid airport runway pairs, and sub-`0.11 NM` parallel-runway GPS position hints (`[on/at RWY 25R]`, `[approaching RWY 25L]`) into the AI prompt to maximize callsign and Left/Right runway accuracy under heavy VHF static.
- **Smart Coalescing & Jitter-Free UI**: Buffers up to 2 waiting clips (`<= 5.0s` coalesced 8 kHz WAV per dispatch, `>= 3.2s` pacing) inside a fixed-height `68.dp` status box so new transcripts never cause vertical layout jumping.
- **1-Tap Conversation Thread Isolation**: Tap any transcript card to isolate the back-and-forth Controller ⇔ Pilot conversation for that specific aircraft and highlight its instructed runway 1-to-1.

### 4. Practical Passenger & Spotter Intelligence (Zero-Key + Optional Free AirLabs BYOK)
- **Works Out of the Box (Zero API Key)**:
  - Bidirectional IATA ⇔ ICAO flight-number search (`JL6` ⇔ `JAL6` / `JAL006`, `NH106` ⇔ `ANA106`, `DL476` ⇔ `DAL476`).
  - Live geodesic + wind-adjusted arrival ETA in destination local time + origin/destination UTC time-zone difference.
  - Real-time NOAA METAR weather diagnostics + airport surface taxiway queue congestion counter.
  - Curated **Terminal, Gate Walk & Transfer Guides** for major international hubs (security-to-far-gate max walking minutes, inter-terminal airside walkways/trains, and domestic-international transfer notes) plus tier-based estimates for 5,700+ global airports.
  - 1-tap **`Official Schedule (Side-Sheet)`** launcher opening live gate/timetable status in an in-app split Custom Tab alongside the radar.
- **Optional Free AirLabs BYOK Upgrade (`airlabs.co`, 1,000 requests/month free)**:
  - Adds exact scheduled vs. estimated departure/arrival times, verified delay minutes, departure/arrival **Terminal & Gate numbers**, baggage belt info, assigned tail-number turnaround checks, and **1-month-ahead recurring flight timetables** (automatically cached for 10 minutes and skipped for helicopters/GA aircraft to conserve free quota).

### 5. Helicopter, Public-Safety & General Aviation Identification
- Automatically queries zero-key public Mode-S aircraft registries (`ADSBdb` + `HexDB`, guarded against stale reused registrations) and live `dbFlags` to display:
  - **Exact Registered Owner / Agency** (e.g., `LAPD Air Support Division`, `ORANGE COUNTY SHERIFF'S DEPARTMENT`, `ADAC Luftrettung`, corporate operators, or privacy-redacted `Private Civil Registry`).
  - **Full Manufacturer & Model Name** (e.g., `Aerospatiale AS-350 Ecureuil [AS50]`, `Robinson R44 II [R44]`, `Sikorsky UH-60 Black Hawk [H60]`).
  - **Mission Classification** (Police / Public Safety, Medevac / Air Rescue including European `CHRISTOPH` / `REGA` / `LIFELINER` / `SAMU`, Broadcast Media, Military / Government, Corporate, or Private Civil) while automatically hiding irrelevant passenger-terminal walking guides and airline timetable buttons.

---

## Optional BYOK API Key Setup

No API keys are required to run `WorldFlightTracker`. To enable optional AI radio transcription or exact gate/timetable lookups:

1. Open Settings via the **key/gear icon** in the top toolbar (or inside the LiveATC / Briefing pane).
2. **For Real-Time AI Radio Transcription (Section 1–3)**:
   - Choose **Google Gemini** (free key from [Google AI Studio](https://aistudio.google.com/app/apikey)), **Groq**, or **OpenAI**, paste your API key, pick your translation language, and tap **Save**.
   - Start any `LiveATC` stream, tap **Start AI Transcription**, and grant Android's one-time app-audio capture prompt.
3. **For Scheduled Times, Gate Numbers & Future Timetables (Section 4)**:
   - Create a free account at [AirLabs](https://airlabs.co/) (Free Plan, no credit card required), copy your API key from the dashboard, paste it into Section 4, and tap **Save**.
4. **For Local SDR Receivers — Experimental (Section 5)**:
   - Expand **`5. Local SDR Receiver — Experimental`**, toggle it ON, and enter your home Wi-Fi `.local` or `https://` endpoints (e.g., `http://raspberrypi.local:8080/data/aircraft.json` for `dump1090` / `readsb`, and/or `http://raspberrypi.local:8000/airband.mp3` + airport ICAO such as `RJTT` for `RTLSDR-Airband`).

---

## Adaptive Postures, Mouse/Touch Gestures & Keyboard Shortcuts

`WorldFlightTracker` adapts dynamically across:
- **Phones & Closed Foldables (`< 600.dp`)**: Bottom navigation (`Radar` / `Flights` / `Radio`) with a floating quick-play telemetry bar on the map.
- **Half-Opened Foldables (`FoldingFeature.State.HALF_OPENED`)**: Automatic hinge-aware **Tabletop posture** (radar above horizontal crease, ATC console below) and **Book posture** (hinge-aligned dual panes).
- **Tablets (`600..1359.dp`) & Android Laptops / Desktops (`>= 1360.dp`)**: Default 2-pane (`Radar + Radio`) layout with draggable pane-width dividers, 1-click wide right-pane expand, optional 3-pane (`Flights + Radar + Radio`) view, full-map maximize, and multi-window adjacent monitor launch.

| Input / Shortcut | Action |
| :--- | :--- |
| **Pinch / Scroll Wheel / Double-Tap** | Focal-point-anchored zoom (`0.0 px` drift beneath your cursor or 2-finger pinch centroid). |
| **Tap Aircraft / Tap Empty Map** | Select aircraft & load full route/track/owner details / Deselect current aircraft. |
| **`🌐 English` / `🌐 日本語` (Top Bar)** | Instant live UI & aviation catalog language switch (`JA ⇄ EN`). |
| **`Ctrl + F` / `Cmd + F`** | Open Flights pane and focus the flight/callsign/helicopter search box. |
| **`F5` or `Ctrl + R` / `Cmd + R`** | Trigger immediate live ADS-B & METAR refresh. |
| **`Esc`** | Deselect current aircraft or close pre-flight plan card. |
| **`F11` / `F1`** | Toggle immersive fullscreen / Show keyboard shortcuts reference. |

---

## Project Architecture

All Kotlin source modules under `app/src/main/kotlin/com/ren/worldflighttracker/` are organized by single responsibility with clean documentation and zero compiler warnings:

```text
com.ren.worldflighttracker
├── MainActivity.kt                          # MainActivity & multi-window FlightMonitorActivity entry points
├── WorldFlightTrackerApp.kt                 # Root Compose shell, MediaProjection/SAF launchers, shortcuts
├── AdaptivePostureLayouts.kt                # Phone, Foldable (Tabletop/Book), Tablet & Desktop 2/3-pane layouts
│
├── audio/
│   ├── AtcAudioEngine.kt                    # Synthetic VHF band-pass (320-2850 Hz) + PTT squelch TTS engine
│   ├── LocalSdrAudioPlayer.kt               # MediaPlayer Icecast/HTTP stream player for home LAN SDR receivers
│   └── LiveAtcAudioCaptureService.kt        # UID-isolated AudioPlaybackCapture service (zero microphone access)
│
├── data/
│   ├── FlightRepository.kt                  # 1-shot OpenSky bootstrap, 52-hub adsb.fi poller & registry cache
│   ├── LocalSdrAdsbClient.kt                # Home-LAN / VPN dump1090 & readsb aircraft.json client & validator
│   ├── GlobalHubSchedule.kt                 # 52 global 250 NM ADS-B hubs & viewport-priority 2-tier scheduler
│   ├── FlightDataParser.kt                  # OpenSky, adsb.fi v2, METAR, ADSBdb & HexDB parsers + MLAT filter
│   ├── AircraftCategoryCatalog.kt           # ICAO Doc 8643 rotorcraft classifier, model names & agency roles
│   ├── WorldAirportCatalog.kt               # Offline 5,797-airport & 6,713-runway spatial grid catalog
│   ├── ApproachDestinationResolver.kt       # 3-degree glideslope & runway extended-centerline destination solver
│   ├── RouteTrackReconciler.kt              # Physical GPS flight-track vs. schedule route reconciler
│   ├── AirlineCatalog.kt                    # Bilingual ICAO/IATA airline & radio callsign dictionary
│   ├── FlightCallsignNormalizer.kt          # Bidirectional IATA <=> ICAO flight-number parser & URL builder
│   ├── AirportTerminalTravelGuide.kt        # Curated terminal/gate walk & transfer guides + global IANA ZoneIds
│   ├── FlightScheduleByokClient.kt          # Quota-cached AirLabs v9 live flight, schedule & route client
│   ├── NetworkMonitor.kt                    # Reactive ConnectivityManager online/offline monitor
│   ├── AiTranscriptionSettings.kt           # Android Keystore (AES-256-GCM) local BYOK API key & UI language store
│   ├── VhfVoiceActivityDetector.kt          # Adaptive noise-floor VAD, p85 auto-gain, 8 kHz decimator & WAV codec
│   ├── AtcCallsignMatcher.kt                # Spoken-digit normalizer, 0 kt runway-position hints & 85 NM matcher
│   ├── LiveAtcAiTranscriber.kt              # Multi-provider (Gemini / OpenAI / Groq) ATC transcriber & translator
│   ├── LiveAtcConversationThreader.kt       # Single-aircraft Controller <=> Pilot Q&A thread isolator
│   └── AiHttpTransport.kt                   # Zero-dependency HTTPS JSON & multipart audio client
│
├── domain/
│   ├── model/
│   │   ├── FlightModels.kt                  # Core immutable flight, runway, stopover, registry & ATC models
│   │   └── FlightTravelPlanModels.kt        # Operational health, ETA, delay factor & mobility guide models
│   ├── atc/AtcPhraseologyEngine.kt          # ICAO phraseology synthesizer & LiveATC sector auto-ranker
│   └── geo/
│       ├── FlightGeodesic.kt                # Spherical geodesy, Web Mercator projection & anchored zoom math
│       ├── PlannedAndTraveledRouteSolver.kt # G1-tangent planned routes & multi-shift stopover track partitioner
│       ├── FlightEtaAndDelayAnalyzer.kt     # Zero-key + BYOK ETA, METAR weather & surface-queue delay analyzer
│       ├── FlightKinematics.kt              # Monotonic dead-reckoning anchor builder & bounded catch-up solver
│       ├── AvionicsTrajectoryIntegrator.kt  # Bank-angle / turn-rate curvilinear trajectory integrator
│       ├── SolarTerminator.kt               # Real-time astronomical subsolar point & twilight terminator curve
│       └── WorldMapVectorData.kt            # Offline vector continent outlines fallback
│
├── ui/
│   ├── FlightTrackerUiState.kt              # Single immutable UI state & 1-to-1 spoken runway highlight resolver
│   ├── FlightTrackerViewModel.kt            # Central MVVM state & coroutine lifecycle coordinator
│   ├── FlightSelectionAndRefreshReducer.kt  # Pure reducers for 5s sweeps, multi-leg tracks & registry enrichment
│   ├── FlightPracticalBriefingCoordinator.kt# Async origin/dest METAR & quota-guarded BYOK schedule coordinator
│   ├── LiveAtcSessionReducer.kt             # Pure reducers for embedded LiveATC channel discovery & pause locks
│   ├── FlightTrackerAiStreamCoordinator.kt  # Max-3-clip, <= 5s smart-coalescing 8 kHz AI stream dispatcher
│   ├── FlightFilterAndSnapshotCodec.kt      # Search/region filter, JSON snapshot codec & friendly AI error mapper
│   ├── UiLocalization.kt                    # Reactive LocalUiLanguage CompositionLocal & tr(ja, en) helpers
│   ├── map/EarthNightTileManager.kt         # Disk/memory tile cache (NOAA-21 VIIRS, NASA Night, Esri Imagery)
│   ├── theme/Theme.kt                       # Dark avionics Material 3 color scheme & typography
│   └── components/                          # Modular Compose radar canvas, runway/helicopter renderers & ATC cards
│
└── util/FlightBriefingPrinter.kt            # HTML flight & ATC briefing generator for Android PrintManager
```

---

## Privacy & Security Design

1. **Zero Bundled Secrets (Hardware-Backed Android Keystore)**:
   No API keys are shipped in source code, resources, or APKs. User-supplied BYOK keys are encrypted locally using an **Android Keystore `AES-256-GCM`** secret key (`allowBackup="false"`, excluded from cloud backups and JSON snapshot exports).
2. **UID-Isolated Internal Audio Capture (Zero Microphone Access)**:
   LiveATC AI transcription captures strictly `USAGE_MEDIA` audio generated by `Process.myUid()` via `AudioPlaybackCaptureConfiguration.Builder.addMatchingUid(...)`. Ambient room audio or microphone input is never accessed.
3. **Strict HTTPS & Scoped LAN Host Allowlisting**:
   Public internet cleartext HTTP traffic is disabled (`usesCleartextTraffic="false"`), with `network_security_config.xml` scoping cleartext HTTP strictly to local mDNS/LAN hostnames (`.local`, `.lan`, `.home.arpa`, `localhost`) for optional home SDR receivers, while embedded `LiveATC.net` WebViews enforce domain allowlisting with file/content URL access disabled.

---

## Building from Source

*(For developers building or modifying the source code locally)*

Requirements: **JDK 21** and **Android SDK 36** (`minSdk = 26`).

```bash
# Run all 73 unit & Robolectric Compose UI tests across 6 test suites
./gradlew testDebugUnitTest

# Run Android Lint static analysis
./gradlew lintDebug

# Assemble debug APK (app/build/outputs/apk/debug/WorldFlightTracker-debug.apk)
./gradlew assembleDebug
```

---

## Data Sources & Acknowledgments

- Live & historical ADS-B telemetry: [opendata.adsb.fi](https://opendata.adsb.fi/), [adsb.lol](https://adsb.lol/), and [OpenSky Network](https://opensky-network.org/)
- Aircraft registry & route metadata: [ADSBdb](https://www.adsbdb.com/) and [HexDB](https://hexdb.io/)
- Aviation weather (METAR): [NOAA Aviation Weather Center](https://aviationweather.gov/)
- Satellite & night-lights imagery: NASA GIBS (Suomi NPP / NOAA-21 VIIRS & Black Marble) and Esri World Imagery
- Live ATC audio streams: [LiveATC.net](https://www.liveatc.net/) (subject to LiveATC's terms and local radio regulations)

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
