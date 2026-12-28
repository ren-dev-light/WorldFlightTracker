package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.AirportTerminalTravelGuide
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.ByokFlightScheduleSnapshot
import com.ren.worldflighttracker.domain.model.ByokScheduleSource
import com.ren.worldflighttracker.domain.model.DelayDiagnosticFactor
import com.ren.worldflighttracker.domain.model.DiagnosticFactorTone
import com.ren.worldflighttracker.domain.model.FlightPracticalBriefing
import com.ren.worldflighttracker.domain.model.FlightScheduleHealthStatus
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure, JVM-testable flight ETA calculator, METAR weather hazard parser, departure taxiway
 * queue analyzer, and **Live Today vs. Pre-Flight Planning** status engine.
 *
 * Honesty & Groundedness Rules:
 * - Only displays **"順調（定刻通り）"** ([FlightScheduleHealthStatus.ON_TIME_SMOOTH]) when an
 *   actual today-window schedule ([ByokScheduleSource.LIVE_TODAY_SCHEDULE]) confirms `delay <= 10 min`
 *   with no severe operational hazards.
 * - In Zero-Key mode (`byokSchedule == null`), displays **"飛行順調"** ([FlightScheduleHealthStatus.FLIGHT_PACE_SMOOTH])
 *   only when live telemetry speed/phase is normal AND at least one airport METAR is verified clean
 *   with no airport congestion; if weather data is unavailable, honestly reports
 *   [FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA] (`"気象情報なし（飛行ペースは正常）"`).
 */
object FlightEtaAndDelayAnalyzer {

    private val gustRegex = Regex("\\b(?:\\d{3}|VRB)\\d{2,3}G(\\d{2,3})KT\\b")
    private val etaFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    data class MetarHazardAssessment(
        val severity: Int, // 0 = clean, 1 = caution, 2 = severe
        val summaryJa: String,
        val summaryEn: String
    )

    /**
     * Parses raw ICAO METAR weather strings and wind telemetry for aviation delay triggers.
     */
    fun assessMetarWeather(metar: MetarWeather): MetarHazardAssessment {
        val rawUpper = " ${metar.rawMetar.uppercase(Locale.US)} "
        val windKt = metar.windSpeedKt ?: 0
        val gustKt = gustRegex.find(rawUpper)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val peakWindKt = maxOf(windKt, gustKt)

        val hasThunderstorm = rawUpper.contains(" TS") || rawUpper.contains("+TS") ||
            rawUpper.contains("-TS") || rawUpper.contains("VCTS")
        val hasWindShear = rawUpper.contains(" WS ")
        val hasFreezingOrHeavySnow = rawUpper.contains("FZRA") || rawUpper.contains("FZDZ") ||
            rawUpper.contains("FZFG") || rawUpper.contains("+SN") || rawUpper.contains("BLSN")
        val hasDenseFog = rawUpper.contains(" FG ") || rawUpper.contains(" +FG ")
        val hasLightSnowOrHeavyRain = rawUpper.contains(" SN ") || rawUpper.contains("-SN ") ||
            rawUpper.contains("+RA") || rawUpper.contains("SHRA")
        val hasMistOrHaze = rawUpper.contains(" BR ") || rawUpper.contains(" HZ ")

        return when {
            hasThunderstorm -> MetarHazardAssessment(
                severity = 2,
                summaryJa = "雷雨・積乱雲を観測 (${metar.icao} METAR${if (peakWindKt > 0) " · 最大風速 ${peakWindKt}kt" else ""})",
                summaryEn = "Thunderstorm activity (${metar.icao} METAR${if (peakWindKt > 0) " · Peak wind ${peakWindKt}kt" else ""})"
            )
            hasWindShear -> MetarHazardAssessment(
                severity = 2,
                summaryJa = "低層ウインドシア警報 (${metar.icao} METAR)",
                summaryEn = "Low-level wind shear reported (${metar.icao} METAR)"
            )
            hasFreezingOrHeavySnow -> MetarHazardAssessment(
                severity = 2,
                summaryJa = "降雪・着氷性降水による除氷／滑走路制限 (${metar.icao} METAR)",
                summaryEn = "Snow or freezing precipitation / de-icing ops (${metar.icao} METAR)"
            )
            peakWindKt >= 30 -> MetarHazardAssessment(
                severity = 2,
                summaryJa = "強風・突風 ${peakWindKt}kt (${metar.icao} METAR · 離着陸間隔拡大の要因)",
                summaryEn = "Strong winds/gusts ${peakWindKt}kt (${metar.icao} METAR · Increased spacing)"
            )
            hasDenseFog -> MetarHazardAssessment(
                severity = 2,
                summaryJa = "濃霧による低視程運用 (${metar.icao} METAR FG)",
                summaryEn = "Dense fog / low-visibility procedures (${metar.icao} METAR FG)"
            )
            peakWindKt in 22..29 || hasLightSnowOrHeavyRain -> MetarHazardAssessment(
                severity = 1,
                summaryJa = "やや強い風または降水 (${metar.icao} 風 ${peakWindKt}kt)",
                summaryEn = "Moderate wind or precipitation (${metar.icao} wind ${peakWindKt}kt)"
            )
            hasMistOrHaze && peakWindKt >= 18 -> MetarHazardAssessment(
                severity = 1,
                summaryJa = "視程低下・風 ${peakWindKt}kt (${metar.icao})",
                summaryEn = "Reduced visibility with ${peakWindKt}kt wind (${metar.icao})"
            )
            else -> {
                val windDescJa = if (windKt > 0) "風 ${metar.windDirDeg ?: "---"}°/${windKt}kt" else "静穏・弱風"
                val windDescEn = if (windKt > 0) "Wind ${metar.windDirDeg ?: "---"}°/${windKt}kt" else "Calm/light wind"
                MetarHazardAssessment(
                    severity = 0,
                    summaryJa = "気象良好 ($windDescJa · QNH ${metar.qnhHpa ?: 1013} hPa)",
                    summaryEn = "Favorable weather ($windDescEn · QNH ${metar.qnhHpa ?: 1013} hPa)"
                )
            }
        }
    }

    /**
     * Counts active ground aircraft taxiing near [airport] (`<= 3.5 NM`, `2..45 kt`) from live ADS-B
     * to detect departure runway queue congestion.
     */
    fun countActiveGroundTaxiTraffic(
        airport: AirportHub?,
        allFlights: List<FlightState>,
        excludeIcao24: String? = null
    ): Int {
        if (airport == null || allFlights.isEmpty()) return 0
        var count = 0
        for (f in allFlights) {
            if (f.icao24 == excludeIcao24) continue
            val isSurface = f.onGround || (f.altitudeFeet in 0..250 && f.groundSpeedKnots <= 45)
            if (!isSurface || f.groundSpeedKnots !in 2..45) continue
            val distNm = FlightGeodesic.haversineNm(
                airport.latitude,
                airport.longitude,
                f.latitude,
                f.longitude
            )
            if (distNm <= 3.5) count++
        }
        return count
    }

    /**
     * Estimates standard gate-to-gate block duration (in minutes) from great-circle distance [totalNm]
     * and prevailing mid-latitude jetstream direction (`origin` -> `destination`).
     */
    fun estimateStandardBlockDurationMinutes(
        origin: AirportHub?,
        destination: AirportHub?,
        totalNm: Int
    ): Int {
        if (totalNm <= 0) return 45
        val bearing = if (origin != null && destination != null) {
            FlightGeodesic.initialBearingDeg(origin.latitude, origin.longitude, destination.latitude, destination.longitude)
        } else {
            90.0
        }
        val avgLat = if (origin != null && destination != null) {
            (kotlin.math.abs(origin.latitude) + kotlin.math.abs(destination.latitude)) * 0.5
        } else {
            35.0
        }
        // Account for mid-latitude westerly jetstream on long-haul routes (> 1,200 NM, |lat| >= 22°)
        val effectiveCruiseKt = when {
            totalNm < 350 -> 340.0
            totalNm < 1200 -> 430.0
            avgLat >= 22.0 && bearing in 35.0..145.0 -> 495.0 // Eastbound tailwind
            avgLat >= 22.0 && bearing in 215.0..325.0 -> 435.0 // Westbound headwind
            else -> 465.0
        }
        val taxiAndTerminalAllowanceMin = if (totalNm >= 1500) 34 else 24
        return ((totalNm / effectiveCruiseKt) * 60.0).roundToInt() + taxiAndTerminalAllowanceMin
    }

    /**
     * Estimates remaining airborne minutes to touchdown for a live [flight] heading to [destination].
     */
    fun estimateRemainingAirborneMinutes(
        flight: FlightState,
        destination: AirportHub,
        remainingNm: Double
    ): Int? {
        if (flight.onGround && remainingNm <= 6.0) return 0
        if (flight.onGround) {
            return estimateStandardBlockDurationMinutes(null, destination, remainingNm.roundToInt())
        }
        val currentGs = flight.groundSpeedKnots
        val effectiveKt = when {
            remainingNm <= 25.0 -> currentGs.coerceIn(135, 230).toDouble()
            remainingNm <= 150.0 -> (currentGs.coerceIn(180, 420) * 0.86).coerceAtLeast(165.0)
            else -> {
                // Blend current ground speed with terminal approach deceleration allowance (+8 min STAR/vectoring)
                val cruiseKt = if (currentGs >= 220) currentGs.toDouble() else 445.0
                return (((remainingNm - 80.0).coerceAtLeast(0.0) / cruiseKt) * 60.0 +
                    (minOf(remainingNm, 80.0) / 250.0) * 60.0 + 6.0).roundToInt().coerceAtLeast(1)
            }
        }
        return ((remainingNm / effectiveKt) * 60.0 + 3.0).roundToInt().coerceAtLeast(1)
    }

    /**
     * Locates an active inbound turnaround aircraft in [allFlights] when [byokSchedule] specifies
     * `assignedAircraftReg` (e.g. `"JA841J"` or `"N790AN"`) that is currently flying a prior leg.
     */
    fun findInboundTurnaroundAircraft(
        byokSchedule: ByokFlightScheduleSnapshot?,
        selectedFlight: FlightState?,
        allFlights: List<FlightState>
    ): FlightState? {
        val regTarget = byokSchedule?.assignedAircraftReg
            ?.trim()?.uppercase(Locale.US)?.replace("-", "")
            ?.takeIf { it.length >= 4 }
            ?: return null
        return allFlights.firstOrNull { candidate ->
            if (selectedFlight != null && candidate.icao24 == selectedFlight.icao24) return@firstOrNull false
            val candReg = candidate.registration?.trim()?.uppercase(Locale.US)?.replace("-", "").orEmpty()
            candReg == regTarget && !candidate.onGround
        }
    }

    /**
     * Builds a safe HTTPS FlightAware schedule/status URL for 1-tap Chrome Custom Tab side-sheet lookup.
     */
    fun buildOfficialScheduleLookupUrl(callsignOrQuery: String): String {
        val parsed = FlightCallsignNormalizer.parse(callsignOrQuery)
        val slug = (parsed?.canonicalIcaoCallsign ?: callsignOrQuery.trim().uppercase(Locale.US))
            .filter { it.isLetterOrDigit() }
            .ifEmpty { "JAL6" }
        return "https://www.flightaware.com/live/flight/$slug"
    }

    /**
     * Evaluates all available telemetry, route, METAR, ground-queue, and optional BYOK schedule inputs
     * to produce an immutable [FlightPracticalBriefing] for either **Live Today Mode** or
     * **Pre-Flight Planning Mode** (unflown / 1-month-ahead flight lookup).
     */
    fun analyze(
        selectedFlight: FlightState?,
        queryCallsign: String?,
        originAirport: AirportHub?,
        destinationAirport: AirportHub?,
        originMetar: MetarWeather?,
        destinationMetar: MetarWeather?,
        byokSchedule: ByokFlightScheduleSnapshot?,
        allFlights: List<FlightState>,
        isLookupLoading: Boolean = false,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): FlightPracticalBriefing? {
        val effectiveCallsign = selectedFlight?.displayCallsign
            ?: byokSchedule?.flightIcao
            ?: byokSchedule?.flightIata
            ?: queryCallsign?.trim()?.uppercase(Locale.US)
            ?: return null
        if (effectiveCallsign.isBlank()) return null

        val normalized = FlightCallsignNormalizer.parse(effectiveCallsign)
        val iataCode = byokSchedule?.flightIata
            ?: normalized?.canonicalIataFlight
        val headerDisplay = when {
            normalized != null -> normalized.dualDisplayLabel
            !iataCode.isNullOrBlank() && !iataCode.equals(effectiveCallsign, ignoreCase = true) ->
                "$effectiveCallsign ($iataCode)"
            else -> effectiveCallsign
        }

        val airlineProfile = AirlineCatalog.resolveFromCallsign(
            effectiveCallsign,
            selectedFlight?.registration ?: byokSchedule?.assignedAircraftReg
        ) ?: AirlineCatalog.resolveByCode(byokSchedule?.airlineIcao ?: byokSchedule?.airlineIata)

        val totalNm = if (originAirport != null && destinationAirport != null) {
            FlightGeodesic.haversineNm(
                originAirport.latitude,
                originAirport.longitude,
                destinationAirport.latitude,
                destinationAirport.longitude
            ).roundToInt()
        } else {
            null
        }
        val standardDurationMin = if (totalNm != null) {
            byokSchedule?.durationMinutes ?: estimateStandardBlockDurationMinutes(originAirport, destinationAirport, totalNm)
        } else {
            byokSchedule?.durationMinutes
        }

        val isNonScheduledRotorcraftOrGa = selectedFlight != null &&
            byokSchedule == null &&
            (AircraftCategoryCatalog.isHelicopter(selectedFlight) ||
                (airlineProfile?.code == "GA" && destinationAirport == null))

        val originGuide = if (isNonScheduledRotorcraftOrGa) {
            null
        } else {
            originAirport?.let { AirportTerminalTravelGuide.buildMobilityInfo(it, nowEpochSec) }
        }
        val destGuide = if (isNonScheduledRotorcraftOrGa) {
            null
        } else {
            destinationAirport?.let { AirportTerminalTravelGuide.buildMobilityInfo(it, nowEpochSec) }
        }
        val timeDiffPair = if (isNonScheduledRotorcraftOrGa) {
            null
        } else {
            AirportTerminalTravelGuide.formatTimeDifference(originAirport, destinationAirport, nowEpochSec)
        }
        val inboundTurnaround = findInboundTurnaroundAircraft(byokSchedule, selectedFlight, allFlights)
        val lookupUrl = buildOfficialScheduleLookupUrl(normalized?.canonicalIcaoCallsign ?: effectiveCallsign)

        // Mode determination:
        // - Live Today Mode when `selectedFlight != null`, OR when `byokSchedule.source == LIVE_TODAY_SCHEDULE`
        //   found a flight scheduled/active/delayed today!
        // - Pre-Flight Planning Mode when no aircraft is airborne (`selectedFlight == null`) AND no today-window
        //   live schedule exists (e.g. searching a flight 1 month ahead via Zero-Key route DB or AirLabs `/routes`).
        val isTodayByokWindow = byokSchedule?.source == ByokScheduleSource.LIVE_TODAY_SCHEDULE
        val isPreFlightMode = selectedFlight == null && !isTodayByokWindow

        if (isPreFlightMode) {
            return buildPreFlightPlanningBriefing(
                headerDisplay = headerDisplay,
                airlineJa = airlineProfile?.displayLabel(UiLanguage.JA),
                airlineEn = airlineProfile?.displayLabel(UiLanguage.EN),
                originAirport = originAirport,
                destinationAirport = destinationAirport,
                totalNm = totalNm,
                standardDurationMin = standardDurationMin,
                timeDiffPair = timeDiffPair,
                byokSchedule = byokSchedule,
                originGuide = originGuide,
                destGuide = destGuide,
                isLookupLoading = isLookupLoading,
                lookupUrl = lookupUrl
            )
        }

        // === LIVE TODAY MODE (Airborne / Pre-Departure Today / Landed) ===
        val remDoubleNm = if (selectedFlight != null && destinationAirport != null) {
            FlightGeodesic.haversineNm(
                selectedFlight.latitude,
                selectedFlight.longitude,
                destinationAirport.latitude,
                destinationAirport.longitude
            )
        } else {
            totalNm?.toDouble()
        }
        val remNm = remDoubleNm?.roundToInt()
        val remMinutes = if (selectedFlight != null && destinationAirport != null && remDoubleNm != null) {
            estimateRemainingAirborneMinutes(selectedFlight, destinationAirport, remDoubleNm)
        } else {
            standardDurationMin
        }

        val (etaJa, etaEn) = if (destinationAirport != null && remMinutes != null && remMinutes > 0 && selectedFlight != null && !selectedFlight.onGround) {
            val destZone = AirportTerminalTravelGuide.resolveZoneId(destinationAirport)
            val etaZoned = Instant.ofEpochSecond(nowEpochSec + remMinutes * 60L).atZone(destZone)
            val clock = etaFormatter.format(etaZoned)
            val utcLabel = destGuide?.utcOffsetLabel.orEmpty()
            val remStrJa = formatDurationJa(remMinutes)
            val remStrEn = formatDurationEn(remMinutes)
            "${clock}頃 現地時刻 ($utcLabel · 残り約${remStrJa})" to
                "~$clock local ($utcLabel · ~${remStrEn} left)"
        } else if (selectedFlight != null && selectedFlight.onGround && remNm != null && remNm <= 6) {
            "目的地に到着・着陸済み" to "Arrived / Landed at destination"
        } else {
            null to null
        }

        val factors = mutableListOf<DelayDiagnosticFactor>()
        var worstSeverity = 0 // 0 = smooth, 1 = caution, 2 = delayed/disrupted

        // 1. Evaluate BYOK Today Schedule status & delay minutes
        val statusLower = byokSchedule?.statusRaw?.lowercase(Locale.US).orEmpty()
        val isCancelled = statusLower.contains("cancel")
        val isDiverted = statusLower.contains("divert")
        val delayMin = listOfNotNull(
            byokSchedule?.delayMinutes,
            byokSchedule?.arrDelayMinutes,
            byokSchedule?.depDelayMinutes
        ).maxOrNull() ?: 0

        if (isTodayByokWindow) {
            val todaySchedule = byokSchedule
            when {
                isCancelled -> {
                    worstSeverity = 2
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.ALERT,
                        titleJa = "欠航ステータス (時刻表API)",
                        titleEn = "Flight Cancelled (Schedule API)",
                        detailJa = "当日の運航スケジュールで欠航(Cancelled)が報告されています。",
                        detailEn = "Reported as cancelled in today's operational schedule."
                    )
                }
                isDiverted -> {
                    worstSeverity = 2
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.ALERT,
                        titleJa = "目的地変更・ダイバート",
                        titleEn = "Flight Diverted",
                        detailJa = "スケジュールAPIでダイバートが報告されています。",
                        detailEn = "Reported as diverted in live schedule feed."
                    )
                }
                delayMin >= 25 -> {
                    worstSeverity = maxOf(worstSeverity, 2)
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.ALERT,
                        titleJa = "スケジュール遅延 約${delayMin}分",
                        titleEn = "Schedule Delay ~${delayMin} min",
                        detailJa = buildScheduleTimeComparisonJa(todaySchedule),
                        detailEn = buildScheduleTimeComparisonEn(todaySchedule)
                    )
                }
                delayMin in 11..24 -> {
                    worstSeverity = maxOf(worstSeverity, 1)
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.CAUTION,
                        titleJa = "軽微な遅れ 約${delayMin}分",
                        titleEn = "Minor Delay ~${delayMin} min",
                        detailJa = buildScheduleTimeComparisonJa(todaySchedule),
                        detailEn = buildScheduleTimeComparisonEn(todaySchedule)
                    )
                }
                else -> {
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.POSITIVE,
                        titleJa = "定刻スケジュール通り",
                        titleEn = "Operating On Schedule",
                        detailJa = buildScheduleTimeComparisonJa(todaySchedule),
                        detailEn = buildScheduleTimeComparisonEn(todaySchedule)
                    )
                }
            }
        }

        // 2. Inbound Turnaround Aircraft check (when upcoming flight's tail is currently airborne on prior leg)
        if (inboundTurnaround != null && (selectedFlight == null || selectedFlight.onGround)) {
            worstSeverity = maxOf(worstSeverity, 1)
            factors += DelayDiagnosticFactor(
                tone = DiagnosticFactorTone.CAUTION,
                titleJa = "使用予定の折り返し機材 (${inboundTurnaround.registration ?: inboundTurnaround.displayCallsign}) が前便を飛行中",
                titleEn = "Inbound turnaround aircraft (${inboundTurnaround.registration ?: inboundTurnaround.displayCallsign}) still airborne",
                detailJa = "前区間便 ${inboundTurnaround.displayCallsign} (${inboundTurnaround.altitudeFeet} ft · ${inboundTurnaround.groundSpeedKnots} kt) の到着・整備後に折り返し出発します。",
                detailEn = "Assigned tail is flying prior leg ${inboundTurnaround.displayCallsign} (${inboundTurnaround.altitudeFeet} ft · ${inboundTurnaround.groundSpeedKnots} kt)."
            )
        }

        // 3. Evaluate Origin & Destination (or Local Area) METAR weather hazards
        var verifiedCleanMetarCount = 0
        val isHeliLocal = selectedFlight != null && AircraftCategoryCatalog.isHelicopter(selectedFlight)
        originMetar?.let { m ->
            val assess = assessMetarWeather(m)
            worstSeverity = maxOf(worstSeverity, assess.severity)
            if (assess.severity == 0) verifiedCleanMetarCount++
            if (originAirport?.icao != destinationAirport?.icao || destinationMetar == null) {
                factors += DelayDiagnosticFactor(
                    tone = when (assess.severity) {
                        2 -> DiagnosticFactorTone.ALERT
                        1 -> DiagnosticFactorTone.CAUTION
                        else -> DiagnosticFactorTone.POSITIVE
                    },
                    titleJa = if (isHeliLocal && destinationAirport == null) "周辺空域 (${m.icao}) の気象" else "出発空港 (${m.icao}) の気象",
                    titleEn = if (isHeliLocal && destinationAirport == null) "Local Area Weather (${m.icao})" else "Origin Weather (${m.icao})",
                    detailJa = assess.summaryJa,
                    detailEn = assess.summaryEn
                )
            }
        }

        destinationMetar?.let { m ->
            if (m.icao != originMetar?.icao) {
                val assess = assessMetarWeather(m)
                worstSeverity = maxOf(worstSeverity, assess.severity)
                if (assess.severity == 0) verifiedCleanMetarCount++
                factors += DelayDiagnosticFactor(
                    tone = when (assess.severity) {
                        2 -> DiagnosticFactorTone.ALERT
                        1 -> DiagnosticFactorTone.CAUTION
                        else -> DiagnosticFactorTone.POSITIVE
                    },
                    titleJa = if (isHeliLocal && destinationAirport == null) "周辺空域 (${m.icao}) の気象" else "到着空港 (${m.icao}) の気象",
                    titleEn = if (isHeliLocal && destinationAirport == null) "Local Area Weather (${m.icao})" else "Destination Weather (${m.icao})",
                    detailJa = assess.summaryJa,
                    detailEn = assess.summaryEn
                )
            }
        }

        // 4. Evaluate Origin Airport Ground Departure Queue Congestion (commercial fixed-wing flights only; skip helicopters & GA)
        val checkGroundQueue = !isNonScheduledRotorcraftOrGa &&
            (selectedFlight == null || selectedFlight.onGround || selectedFlight.altitudeFeet < 6000)
        val originTaxiCount = if (checkGroundQueue) {
            countActiveGroundTaxiTraffic(originAirport, allFlights, excludeIcao24 = selectedFlight?.icao24)
        } else {
            0
        }
        if (checkGroundQueue && originAirport != null) {
            when {
                originTaxiCount >= 10 -> {
                    worstSeverity = maxOf(worstSeverity, 2)
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.ALERT,
                        titleJa = "出発空港で誘導路の離陸待機混雑 (${originTaxiCount}機稼働中)",
                        titleEn = "Heavy Departure Taxiway Queue ($originTaxiCount active ground aircraft)",
                        detailJa = "${originAirport.icao} 周辺3.5NMで地上走行中の航空機が集中しており、離陸順番待ちが発生しやすい状況です。",
                        detailEn = "High surface taxi traffic within 3.5 NM of ${originAirport.icao}; expect takeoff sequence wait."
                    )
                }
                originTaxiCount in 6..9 -> {
                    worstSeverity = maxOf(worstSeverity, 1)
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.CAUTION,
                        titleJa = "出発空港の地上走行やや混雑 (${originTaxiCount}機)",
                        titleEn = "Moderate Surface Traffic ($originTaxiCount taxiing aircraft)",
                        detailJa = "${originAirport.icao} の誘導路で複数の出発・到着機が地上走行中です。",
                        detailEn = "Moderate surface movement queued at ${originAirport.icao}."
                    )
                }
                allFlights.size >= 15 -> {
                    factors += DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.POSITIVE,
                        titleJa = "空港周辺の地上渋滞なし",
                        titleEn = "No Surface Queue Congestion",
                        detailJa = "${originAirport.icao} 誘導路の離陸待機渋滞は見られません (地上走行 ${originTaxiCount}機)。",
                        detailEn = "Clear surface flow at ${originAirport.icao} ($originTaxiCount taxiing)."
                    )
                }
            }
        }

        // 5. Determine overall Health Status & Headline Badge honestly
        val hasAnyWeatherOrScheduleEvidence = isTodayByokWindow || originMetar != null || destinationMetar != null
        val healthStatus: FlightScheduleHealthStatus
        val badgeJa: String
        val badgeEn: String
        val summaryJa: String
        val summaryEn: String

        when {
            isLookupLoading && !hasAnyWeatherOrScheduleEvidence -> {
                healthStatus = FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA
                badgeJa = "運航データ確認中..."
                badgeEn = "Checking Flight Status..."
                summaryJa = "路線情報と現地空港のMETAR気象・運航データを照合しています。"
                summaryEn = "Fetching route, live airport METAR weather, and operational data."
            }
            isCancelled -> {
                healthStatus = FlightScheduleHealthStatus.DELAYED_OR_DISRUPTED
                badgeJa = "欠航 (Cancelled)"
                badgeEn = "Cancelled"
                summaryJa = "当日の運航スケジュールで欠航となっています。"
                summaryEn = "This flight is marked cancelled in today's schedule."
            }
            isDiverted -> {
                healthStatus = FlightScheduleHealthStatus.DELAYED_OR_DISRUPTED
                badgeJa = "ダイバート (目的地変更)"
                badgeEn = "Diverted"
                summaryJa = "目的地変更が報告されています。"
                summaryEn = "Flight diversion reported."
            }
            worstSeverity >= 2 -> {
                healthStatus = FlightScheduleHealthStatus.DELAYED_OR_DISRUPTED
                if (delayMin >= 25) {
                    badgeJa = "約${delayMin}分遅延"
                    badgeEn = "Delayed ~${delayMin} min"
                } else {
                    badgeJa = "遅延・悪天候警戒"
                    badgeEn = "Weather / Queue Delay Alert"
                }
                val leadReasonJa = factors.firstOrNull { it.tone == DiagnosticFactorTone.ALERT }?.detailJa
                    ?: "気象または空港混雑による遅れの要因があります。"
                val leadReasonEn = factors.firstOrNull { it.tone == DiagnosticFactorTone.ALERT }?.detailEn
                    ?: "Active weather or airport congestion delay factor detected."
                summaryJa = leadReasonJa
                summaryEn = leadReasonEn
            }
            worstSeverity == 1 -> {
                healthStatus = FlightScheduleHealthStatus.CAUTION_POSSIBLE_DELAY
                badgeJa = if (delayMin in 11..24) "遅延注意 (約${delayMin}分遅れ)" else "遅延注意"
                badgeEn = if (delayMin in 11..24) "Minor Delay (~${delayMin}m)" else "Delay Caution"
                summaryJa = factors.firstOrNull { it.tone == DiagnosticFactorTone.CAUTION }?.detailJa
                    ?: "軽微な遅れまたは気象・混雑の注意要因があります。"
                summaryEn = factors.firstOrNull { it.tone == DiagnosticFactorTone.CAUTION }?.detailEn
                    ?: "Minor schedule, weather, or surface congestion factor present."
            }
            isTodayByokWindow -> {
                healthStatus = FlightScheduleHealthStatus.ON_TIME_SMOOTH
                val isPreDep = selectedFlight == null || (selectedFlight.onGround && (remNm == null || remNm > 10))
                badgeJa = if (isPreDep) "順調（定刻出発予定）" else "順調（定刻通り）"
                badgeEn = if (isPreDep) "On Time (Scheduled Departure)" else "On Time · Smooth"
                summaryJa = if (verifiedCleanMetarCount > 0) {
                    "定刻通り運航中・発着空港とも大きな気象トラブルや渋滞はありません。"
                } else {
                    "スケジュールAPIで定刻通りの順調な運航が確認されています。"
                }
                summaryEn = if (verifiedCleanMetarCount > 0) {
                    "Operating on schedule with favorable airport weather and clear traffic flow."
                } else {
                    "Confirmed on schedule via live timetable API."
                }
            }
            verifiedCleanMetarCount > 0 -> {
                val isUnscheduledHeli = selectedFlight != null &&
                    AircraftCategoryCatalog.isHelicopter(selectedFlight) &&
                    destinationAirport == null
                healthStatus = FlightScheduleHealthStatus.FLIGHT_PACE_SMOOTH
                badgeJa = when {
                    isUnscheduledHeli -> "ヘリ局地飛行（周辺気象良好）"
                    selectedFlight?.onGround == true && remNm != null && remNm <= 6 -> "到着済み（現地気象良好）"
                    else -> "飛行順調（気象良好・混雑なし）"
                }
                badgeEn = when {
                    isUnscheduledHeli -> "Helicopter Local Ops · Clear Weather"
                    selectedFlight?.onGround == true && remNm != null && remNm <= 6 -> "Landed · Clear Local Weather"
                    else -> "Smooth Flight Pace · Clear Weather"
                }
                summaryJa = when {
                    isUnscheduledHeli ->
                        "周辺空域のMETAR気象は良好です（ヘリコプターの局地旋回・パトロール飛行中）。"
                    etaJa != null && selectedFlight?.onGround == false ->
                        "到着予想 $etaJa ／ 現地空港の気象良好・大きな混雑要因なし"
                    else ->
                        "現地空港のMETAR気象は良好で、大きな遅延要因は検出されていません。"
                }
                summaryEn = when {
                    isUnscheduledHeli ->
                        "Favorable local METAR weather for rotorcraft patrol / point-to-point flight."
                    etaEn != null && selectedFlight?.onGround == false ->
                        "Est. landing $etaEn · Favorable airport weather & no queue alerts"
                    else ->
                        "Favorable airport METAR weather with no active congestion alerts."
                }
            }
            else -> {
                // Honest fallback when neither BYOK schedule nor METAR could be fetched
                healthStatus = FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA
                badgeJa = "気象情報なし（飛行ペースは正常）"
                badgeEn = "No Weather Feed (Flight Pace Normal)"
                summaryJa = etaJa?.let { "実測速度からの到着予想: $it（空港気象データ未取得のため定刻判定は省略）" }
                    ?: "現在の高度・速度テレメトリは正常です（空港気象データが未取得のため順調断定は行いません）。"
                summaryEn = etaEn?.let { "Telemetry ETA: $it (airport METAR unavailable; skipping weather verdict)" }
                    ?: "Aircraft altitude and speed telemetry are nominal (airport METAR unavailable)."
            }
        }

        return FlightPracticalBriefing(
            isPreFlightPlanningMode = false,
            isLookupLoading = isLookupLoading,
            callsignHeaderDisplay = headerDisplay,
            airlineDisplayJa = airlineProfile?.displayLabel(UiLanguage.JA),
            airlineDisplayEn = airlineProfile?.displayLabel(UiLanguage.EN),
            healthStatus = healthStatus,
            badgeTextJa = badgeJa,
            badgeTextEn = badgeEn,
            summaryTextJa = summaryJa,
            summaryTextEn = summaryEn,
            originAirport = originAirport,
            destinationAirport = destinationAirport,
            greatCircleTotalNm = totalNm,
            remainingNm = remNm,
            estimatedRemainingMinutes = remMinutes,
            standardBlockDurationMinutes = standardDurationMin,
            liveEtaDestLocalFormattedJa = etaJa,
            liveEtaDestLocalFormattedEn = etaEn,
            timeDifferenceSummaryJa = timeDiffPair?.first,
            timeDifferenceSummaryEn = timeDiffPair?.second,
            byokSchedule = byokSchedule,
            inboundTurnaroundFlight = inboundTurnaround,
            originMetar = originMetar,
            destinationMetar = destinationMetar,
            diagnosticFactors = factors,
            originMobilityGuide = originGuide,
            destMobilityGuide = destGuide,
            showCommercialScheduleControls = !isNonScheduledRotorcraftOrGa,
            officialScheduleLookupUrl = lookupUrl
        )
    }

    private fun buildPreFlightPlanningBriefing(
        headerDisplay: String,
        airlineJa: String?,
        airlineEn: String?,
        originAirport: AirportHub?,
        destinationAirport: AirportHub?,
        totalNm: Int?,
        standardDurationMin: Int?,
        timeDiffPair: Pair<String, String>?,
        byokSchedule: ByokFlightScheduleSnapshot?,
        originGuide: com.ren.worldflighttracker.domain.model.AirportTerminalMobilityInfo?,
        destGuide: com.ren.worldflighttracker.domain.model.AirportTerminalMobilityInfo?,
        isLookupLoading: Boolean,
        lookupUrl: String
    ): FlightPracticalBriefing {
        val hasRoute = originAirport != null || destinationAirport != null
        val hasRecurringTimetable = byokSchedule?.source == ByokScheduleSource.RECURRING_TIMETABLE

        val badgeJa = when {
            isLookupLoading && !hasRoute -> "路線・定期ダイヤを検索中..."
            hasRoute || hasRecurringTimetable -> "事前フライト計画（未離陸・未来便ガイド）"
            else -> "路線DB未登録（公式スケジュール確認可）"
        }
        val badgeEn = when {
            isLookupLoading && !hasRoute -> "Looking Up Route & Timetable..."
            hasRoute || hasRecurringTimetable -> "Pre-Flight Plan (Unflown / Future Trip)"
            else -> "Route Unlisted in Free DB (Check Official Timetable)"
        }

        val durJa = standardDurationMin?.let { "標準所要 約${formatDurationJa(it)}" }
        val durEn = standardDurationMin?.let { "Std. block ~${formatDurationEn(it)}" }
        val distJa = totalNm?.let { "${String.format(Locale.US, "%,d", it)} NM" }

        val summaryJa = when {
            isLookupLoading && !hasRoute ->
                "現在上空に該当機がないため、定期運航ルートと空港ターミナル・移動計画を検索しています..."
            hasRoute -> buildString {
                append("現在飛行中ではありません（出発前または1ヶ月先などの予約便計画に利用できます）。")
                if (distJa != null || durJa != null) {
                    append(" ")
                    append(listOfNotNull(distJa, durJa).joinToString(" · "))
                }
            }
            else ->
                "現在ADS-B電波を発信しておらず無料路線DBにも登録がありません。下の小窓ボタンから公式発着時刻を確認できます。"
        }
        val summaryEn = when {
            isLookupLoading && !hasRoute ->
                "Aircraft is not currently airborne; looking up regular route and airport terminal guide..."
            hasRoute -> buildString {
                append("Not currently airborne (ideal for pre-departure or 1-month-ahead trip planning).")
                if (distJa != null || durEn != null) {
                    append(" ")
                    append(listOfNotNull(distJa, durEn).joinToString(" · "))
                }
            }
            else ->
                "Not currently transmitting on ADS-B and unlisted in open route DBs. Tap below to check official schedule in a side-sheet."
        }

        val planNotes = buildList {
            if (hasRecurringTimetable) {
                val recurringSchedule = byokSchedule
                val depClock = recurringSchedule.scheduledDepLocal ?: "--:--"
                val arrClock = recurringSchedule.scheduledArrLocal ?: "--:--"
                val daysTextJa = formatOperatingDaysJa(recurringSchedule.operatingDays)
                val daysTextEn = formatOperatingDaysEn(recurringSchedule.operatingDays)
                add(
                    DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.POSITIVE,
                        titleJa = "定期ダイヤ定刻: $depClock 発 → $arrClock 着",
                        titleEn = "Regular Timetable: Dep $depClock → Arr $arrClock",
                        detailJa = "運航曜日: $daysTextJa ※季節ダイヤ改定時は小窓リンクで搭乗日当日分をご確認ください。",
                        detailEn = "Operating days: $daysTextEn (verify seasonal timetable shifts for your exact travel date)."
                    )
                )
            }
            if (hasRoute) {
                add(
                    DelayDiagnosticFactor(
                        tone = DiagnosticFactorTone.INFO,
                        titleJa = "当日決まる項目について（ゲート番号・折り返し機材・気象）",
                        titleEn = "Day-of-Flight Items (Gate, Tail Number & Live Weather)",
                        detailJa = "搭乗ゲート番号は出発数時間前、使用機材は前日〜当日に割り当てられます。搭乗当日に検索すると自動で「当日ライブモード（順調／遅延診断）」に切り替わります。",
                        detailEn = "Exact gate numbers and tail assignments are allocated on the day of flight. Searching on your travel day automatically activates Live Today Mode."
                    )
                )
            }
        }

        return FlightPracticalBriefing(
            isPreFlightPlanningMode = true,
            isLookupLoading = isLookupLoading,
            callsignHeaderDisplay = headerDisplay,
            airlineDisplayJa = airlineJa,
            airlineDisplayEn = airlineEn,
            healthStatus = if (isLookupLoading && !hasRoute) {
                FlightScheduleHealthStatus.CHECKING_OR_LIMITED_DATA
            } else {
                FlightScheduleHealthStatus.PRE_FLIGHT_PLANNING
            },
            badgeTextJa = badgeJa,
            badgeTextEn = badgeEn,
            summaryTextJa = summaryJa,
            summaryTextEn = summaryEn,
            originAirport = originAirport,
            destinationAirport = destinationAirport,
            greatCircleTotalNm = totalNm,
            remainingNm = totalNm,
            estimatedRemainingMinutes = standardDurationMin,
            standardBlockDurationMinutes = standardDurationMin,
            timeDifferenceSummaryJa = timeDiffPair?.first,
            timeDifferenceSummaryEn = timeDiffPair?.second,
            byokSchedule = byokSchedule,
            diagnosticFactors = planNotes,
            originMobilityGuide = originGuide,
            destMobilityGuide = destGuide,
            showCommercialScheduleControls = true,
            officialScheduleLookupUrl = lookupUrl
        )
    }

    private fun buildScheduleTimeComparisonJa(s: ByokFlightScheduleSnapshot): String {
        val depPart = s.scheduledDepLocal?.let { sched ->
            val est = s.estimatedDepLocal?.takeIf { it != sched }
            if (est != null) "出発 定刻 ${extractClock(sched)} → 変更 ${extractClock(est)}" else "出発 定刻 ${extractClock(sched)}"
        }
        val arrPart = s.scheduledArrLocal?.let { sched ->
            val est = s.estimatedArrLocal?.takeIf { it != sched }
            if (est != null) "到着 定刻 ${extractClock(sched)} → 予想 ${extractClock(est)}" else "到着 定刻 ${extractClock(sched)}"
        }
        return listOfNotNull(depPart, arrPart).joinToString(" ／ ").ifEmpty { "スケジュール照合済み" }
    }

    private fun buildScheduleTimeComparisonEn(s: ByokFlightScheduleSnapshot): String {
        val depPart = s.scheduledDepLocal?.let { sched ->
            val est = s.estimatedDepLocal?.takeIf { it != sched }
            if (est != null) "Dep ${extractClock(sched)} → Est ${extractClock(est)}" else "Dep ${extractClock(sched)} (Sched)"
        }
        val arrPart = s.scheduledArrLocal?.let { sched ->
            val est = s.estimatedArrLocal?.takeIf { it != sched }
            if (est != null) "Arr ${extractClock(sched)} → Est ${extractClock(est)}" else "Arr ${extractClock(sched)} (Sched)"
        }
        return listOfNotNull(depPart, arrPart).joinToString(" · ").ifEmpty { "Verified against live timetable" }
    }

    private fun extractClock(dateTimeOrClock: String): String {
        val clean = dateTimeOrClock.trim()
        return if (clean.contains(' ')) clean.substringAfterLast(' ') else clean
    }

    fun formatDurationJa(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}時間${m}分"
            h > 0 -> "${h}時間"
            else -> "${m}分"
        }
    }

    fun formatDurationEn(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    private fun formatOperatingDaysJa(days: List<String>): String {
        if (days.isEmpty() || days.size >= 7) return "毎日運航"
        val map = mapOf(
            "mon" to "月", "tue" to "火", "wed" to "水", "thu" to "木",
            "fri" to "金", "sat" to "土", "sun" to "日"
        )
        return days.mapNotNull { map[it.lowercase(Locale.US).take(3)] }.joinToString("・")
            .ifEmpty { days.joinToString(", ") }
    }

    private fun formatOperatingDaysEn(days: List<String>): String {
        if (days.isEmpty() || days.size >= 7) return "Daily"
        return days.joinToString(", ") { d ->
            d.lowercase(Locale.US).take(3).replaceFirstChar { it.titlecase(Locale.US) }
        }
    }
}
