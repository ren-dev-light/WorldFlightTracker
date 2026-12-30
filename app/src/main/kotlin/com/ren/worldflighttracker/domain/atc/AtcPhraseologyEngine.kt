package com.ren.worldflighttracker.domain.atc

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcFacilityContext
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.AtcTransmission
import com.ren.worldflighttracker.domain.model.FlightPhase
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.LiveAtcChannelOption
import com.ren.worldflighttracker.domain.model.MetarWeather
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

object AtcPhraseologyEngine {

    private val airlineCallsigns = mapOf(
        "ANA" to "All Nippon",
        "AKX" to "Alfa Wing",
        "AJX" to "Air Japan",
        "JAL" to "Japan Air",
        "JTA" to "Jai Ocean",
        "JAC" to "Commuter",
        "SKY" to "Skymark",
        "ADO" to "Air Do",
        "SFJ" to "Starflyer",
        "APJ" to "Air Peach",
        "TZP" to "Zipair",
        "SJO" to "Jaispring",
        "NCA" to "Nippon Cargo",
        "FDA" to "Fuji Dream",
        "IBX" to "Ibex",
        "SNJ" to "New Sky",
        "UAL" to "United",
        "AAL" to "American",
        "DAL" to "Delta",
        "SWA" to "Southwest",
        "JBU" to "JetBlue",
        "ASA" to "Alaska",
        "HAL" to "Hawaiian",
        "UPS" to "UPS",
        "FDX" to "FedEx",
        "ACA" to "Air Canada",
        "BAW" to "Speedbird",
        "VIR" to "Virgin",
        "AFR" to "Air France",
        "DLH" to "Lufthansa",
        "KLM" to "KLM",
        "SWR" to "Swiss",
        "FIN" to "Finnair",
        "SAS" to "Scandinavian",
        "IBE" to "Iberia",
        "EZY" to "Easy",
        "RYR" to "Ryanair",
        "EIN" to "Shamrock",
        "UAE" to "Emirates",
        "QTR" to "Qatari",
        "ETD" to "Etihad",
        "THY" to "Turkish",
        "SIA" to "Singapore",
        "CPA" to "Cathay",
        "KAL" to "Korean Air",
        "AAR" to "Asiana",
        "JJA" to "Jeju Air",
        "JNA" to "Jin Air",
        "TWB" to "Tee way",
        "ESR" to "Eastar",
        "ABL" to "Air Busan",
        "ASV" to "Air Seoul",
        "APZ" to "Air Premia",
        "EOK" to "Aero K",
        "AMX" to "Aeromexico",
        "CLX" to "Cargolux",
        "TTW" to "Smart Cat",
        "EVA" to "Eva",
        "CAL" to "Dynasty",
        "SJX" to "Starwalker",
        "CCA" to "Air China",
        "CES" to "China Eastern",
        "CSN" to "China Southern",
        "THA" to "Thai",
        "MAS" to "Malaysian",
        "GAR" to "Indonesia",
        "PAL" to "Philippine",
        "VJC" to "VietJet",
        "HVN" to "Vietnam",
        "QFA" to "Qantas",
        "JST" to "Jetstar",
        "JJP" to "Orange Liner",
        "VOZ" to "Velocity",
        "QLK" to "Q Link",
        "REX" to "Rex",
        "TGW" to "Scoot",
        "ANZ" to "New Zealand",
        "VLG" to "Vueling",
        "NOZ" to "Rednose",
        "HOP" to "Air Hop",
        "TVF" to "France Soleil",
        "ITY" to "ITArrow",
        "AUA" to "Austrian",
        "TAP" to "Air Portugal",
        "LOT" to "Lot",
        "WZZ" to "Wizz Air",
        "BEL" to "Beeline",
        "SVA" to "Saudia",
        "AIC" to "Air India",
        "IGO" to "IFly",
        "WJA" to "WestJet",
        "NKS" to "Spirit Wings",
        "FFT" to "Frontier Flight",
        "SKW" to "SkyWest",
        "QXE" to "Horizon",
        "RPA" to "Brickyard",
        "ENY" to "Envoy",
        "EDV" to "Endeavor",
        "JIA" to "Blue Streak",
        "MXY" to "Moxy",
        "SCX" to "Sun Country",
        "VOI" to "Volaris",
        "CMP" to "Copa",
        "GTI" to "Giant",
        "CKS" to "Connie",
        "PAC" to "Polar",
        "CEB" to "Cebu",
        "AXM" to "Red Cap",
        "XAX" to "Xanadu",
        "HKE" to "Hongkong Shuttle",
        "CRK" to "Bauhinia",
        "CBJ" to "Capital Jet",
        "CHH" to "Hainan",
        "CXA" to "Xiamen Air",
        "CSC" to "Sichuan",
        "CSZ" to "Shenzhen Air",
        "DKH" to "Air Juneyao",
        "CQH" to "Air Spring",
        "GFA" to "Gulf Air",
        "RAM" to "Royalair Maroc"
    )

    private val digitWords = mapOf(
        '0' to "Zero",
        '1' to "One",
        '2' to "Two",
        '3' to "Three",
        '4' to "Four",
        '5' to "Five",
        '6' to "Six",
        '7' to "Seven",
        '8' to "Eight",
        '9' to "Niner",
        '.' to "Decimal"
    )

    private val natoPhonetics = mapOf(
        'A' to "Alpha", 'B' to "Bravo", 'C' to "Charlie", 'D' to "Delta",
        'E' to "Echo", 'F' to "Foxtrot", 'G' to "Golf", 'H' to "Hotel",
        'I' to "India", 'J' to "Juliet", 'K' to "Kilo", 'L' to "Lima",
        'M' to "Mike", 'N' to "November", 'O' to "Oscar", 'P' to "Papa",
        'Q' to "Quebec", 'R' to "Romeo", 'S' to "Sierra", 'T' to "Tango",
        'U' to "Uniform", 'V' to "Victor", 'W' to "Whiskey", 'X' to "X-ray",
        'Y' to "Yankee", 'Z' to "Zulu"
    )

    fun spellAviationDigits(numberText: String): String {
        return numberText.trim().mapNotNull { ch ->
            digitWords[ch] ?: natoPhonetics[ch.uppercaseChar()]
        }.joinToString(" ")
    }

    /**
     * Determines the target ATC sector role ("GROUND", "TOWER", "APPROACH", "CENTER")
     * that is currently communicating with [flight] (both controller & pilot voices share that VHF frequency!).
     */
    fun recommendLiveAtcSectorRole(flight: FlightState?, distanceToAirportNm: Double): String {
        if (flight == null) return "TOWER"
        return when {
            flight.onGround -> "GROUND"
            flight.altitudeFeet < 4000 && distanceToAirportNm <= 14.0 -> "TOWER"
            flight.altitudeFeet < 18500 -> "APPROACH"
            else -> "CENTER"
        }
    }

    /**
     * Suggests which LiveATC.net stream channel (Ground / Tower / Approach / Center)
     * is most likely carrying this aircraft's voice communications right now.
     */
    fun recommendLiveAtcChannelHintJa(flight: FlightState?, distanceToAirportNm: Double): String =
        recommendLiveAtcChannelHint(flight, distanceToAirportNm, UiLanguage.JA)

    fun recommendLiveAtcChannelHint(
        flight: FlightState?,
        distanceToAirportNm: Double,
        lang: UiLanguage
    ): String = recommendLiveAtcChannelHintForRole(
        recommendLiveAtcSectorRole(flight, distanceToAirportNm),
        lang
    )

    fun recommendLiveAtcChannelHintForRole(role: String, lang: UiLanguage): String {
        return if (lang == UiLanguage.EN) {
            when (role.uppercase(Locale.US)) {
                "GROUND" -> "Recommended Sector (Auto-Tuned): Ground / Tower (Taxi, Takeoff & Landing)"
                "TOWER" -> "Recommended Sector (Auto-Tuned): Tower (Runway Takeoff & Landing)"
                "APPROACH" -> "Recommended Sector (Auto-Tuned): Approach / Departure"
                else -> "Recommended Sector (Auto-Tuned): Center / Control (Enroute or Approach)"
            }
        } else {
            when (role.uppercase(Locale.US)) {
                "GROUND" -> "担当管制 (自動選局): Ground / Tower (地上走行・離着陸)"
                "TOWER" -> "担当管制 (自動選局): Tower (離着陸・滑走路管制)"
                "APPROACH" -> "担当管制 (自動選局): Approach / Departure (進入・出発管制)"
                else -> "担当管制 (自動選局): Center / Control (広域管制・または Approach)"
            }
        }
    }

    /**
     * Ranks discovered LiveATC.net feeds for an airport so the selected aircraft's active ATC sector
     * (`Ground`, `Tower`, `Approach`, or `Center`) is placed #1 (`isRecommended = true`),
     * automatically skipping silent `Emergency`, `ARFF`, `Guard`, or `DOWN` feeds!
     */
    fun rankAndSelectBestLiveAtcChannels(
        rawChannels: List<LiveAtcChannelOption>,
        targetSectorRole: String
    ): List<LiveAtcChannelOption> {
        if (rawChannels.isEmpty()) return emptyList()
        val role = targetSectorRole.uppercase(Locale.US)

        fun scoreChannel(ch: LiveAtcChannelOption): Int {
            val t = ch.title.lowercase(Locale.US)
            var score = if (ch.isUp) 500 else -1000

            // Heavily penalize emergency-only, fire/rescue, or automated weather broadcasts so user hears real ATC + pilots!
            val isEmergency = t.contains("emerg") || t.contains("arff") || t.contains("guard") || t.contains("fire")
            val isAtisOnly = t.contains("atis") && !t.contains("twr") && !t.contains("tower") && !t.contains("gnd") && !t.contains("app")
            if (isEmergency) score -= 700
            if (isAtisOnly) score -= 350

            val hasGround = t.contains("ground") || t.contains("gnd") || t.contains("ramp") || t.contains("apron")
            val hasDelivery = t.contains("del") || t.contains("clearance") || t.contains("clnc")
            val hasTower = t.contains("tower") || t.contains("twr")
            val hasApproach = t.contains("approach") || t.contains("app") || t.contains("dep") ||
                t.contains("tracon") || t.contains("arrival") || t.contains("director") || t.contains("final")
            val hasCenter = t.contains("center") || t.contains("centre") || t.contains("ctr") ||
                t.contains("artcc") || t.contains("control") || t.contains("radar")

            score += when (role) {
                "GROUND" -> when {
                    hasGround && hasTower -> 275
                    hasGround -> 260
                    hasTower -> 150
                    hasDelivery -> 100
                    hasApproach -> 60
                    else -> 20
                }
                "TOWER" -> when {
                    hasTower && !hasDelivery -> 275
                    hasTower -> 255
                    hasApproach -> 145
                    hasGround -> 105
                    hasCenter -> 65
                    else -> 20
                }
                "APPROACH" -> when {
                    hasApproach -> 270
                    hasTower -> 150
                    hasCenter -> 125
                    hasGround -> 55
                    else -> 20
                }
                else -> when { // "CENTER"
                    hasCenter -> 270
                    hasApproach -> 160
                    hasTower -> 110
                    else -> 20
                }
            }

            // Tie-breaker among feeds of the SAME sector role: prefer active feeds with more listeners
            score += min(ch.listeners * 3, 42)
            if (!ch.playerUrl.isNullOrBlank() || !ch.mount.isNullOrBlank()) score += 25
            return score
        }

        val sorted = rawChannels.sortedByDescending { scoreChannel(it) }
        val topUpId = sorted.firstOrNull { it.isUp }?.id ?: sorted.first().id
        return sorted.map { ch ->
            ch.copy(isRecommended = ch.id == topUpId)
        }
    }

    /**
     * Spoken telephony phrase -> 3-letter ICAO airline prefix map (sorted longest phrase first),
     * including common real-world VHF colloquial shortenings (`"Frontier"`, `"Spirit"`, `"Airfrans"`).
     */
    internal val spokenPhraseToIcaoMap: List<Pair<String, String>> by lazy {
        val pairs = LinkedHashMap<String, String>()
        for ((icao, spoken) in airlineCallsigns) {
            pairs[spoken.lowercase(Locale.US)] = icao
        }
        // Common real-world VHF radio variants heard on LiveATC / transcribed by ASR models
        pairs["frontier"] = "FFT"
        pairs["spirit"] = "NKS"
        pairs["airfrans"] = "AFR"
        pairs["japan airlines"] = "JAL"
        pairs["all nippon airways"] = "ANA"
        pairs["eva air"] = "EVA"
        pairs["korean"] = "KAL"
        pairs["cathay pacific"] = "CPA"
        pairs["british"] = "BAW"
        pairs.entries
            .map { it.key to it.value }
            .sortedByDescending { it.first.length }
    }

    /**
     * Extracts the spoken ICAO telephony designator (e.g. `"All Nippon"`, `"Air Canada"`, `"KLM"`, `"Speedbird"`)
     * when [rawCallsign] begins with a known 3-letter ICAO airline prefix followed by a flight number.
     * Returns `null` for general-aviation tail numbers or unknown operators.
     */
    fun extractAirlineSpokenPrefix(rawCallsign: String): String? {
        val clean = rawCallsign.trim().uppercase(Locale.US)
        if (clean.length < 4) return null
        val prefix3 = clean.substring(0, 3)
        val rest = clean.substring(3)
        if (rest.isEmpty() || !rest.first().isDigit()) return null
        return airlineCallsigns[prefix3]
            ?: com.ren.worldflighttracker.data.AirlineCatalog.resolveByCode(prefix3)
                ?.nameEn
                ?.takeIf { it != "Private / General Aviation" }
    }

    fun formatRadioCallsign(rawCallsign: String): String {
        val clean = rawCallsign.trim().uppercase(Locale.US)
        if (clean.isEmpty()) return "Station Calling"

        if (clean.length >= 4) {
            val prefix3 = clean.substring(0, 3)
            val rest = clean.substring(3)
            val airline = airlineCallsigns[prefix3]
            if (airline != null && rest.isNotEmpty() && rest.first().isDigit()) {
                return "$airline ${spellAviationDigits(rest)}"
            }
        }
        return spellAviationDigits(clean)
    }

    private fun formatAltitudeEnglish(altitudeFeet: Int): String {
        if (altitudeFeet >= 18000) {
            val fl = ((altitudeFeet / 100.0).roundToInt() / 10) * 10
            val flStr = String.format(Locale.US, "%03d", fl.coerceIn(180, 450))
            return "Flight Level ${spellAviationDigits(flStr)}"
        }
        val roundedThousand = ((altitudeFeet.coerceAtLeast(1000) + 500) / 1000) * 1000
        val thousands = roundedThousand / 1000
        return "${spellAviationDigits(thousands.toString())} Thousand"
    }

    private fun formatAltitudeJa(altitudeFeet: Int): String {
        return if (altitudeFeet >= 18000) {
            val fl = ((altitudeFeet / 100.0).roundToInt() / 10) * 10
            "フライトレベル $fl (${String.format(Locale.US, "%,d", fl * 100)} ft)"
        } else {
            val roundedThousand = ((altitudeFeet.coerceAtLeast(1000) + 500) / 1000) * 1000
            "高度 ${String.format(Locale.US, "%,d", roundedThousand)} フィート"
        }
    }

    fun resolveFacilityContext(
        flight: FlightState,
        destinationAirport: AirportHub? = null,
        originAirport: AirportHub? = null
    ): AtcFacilityContext {
        val explicitDest = destinationAirport ?: WorldAirportCatalog.findByIcao(flight.destinationAirportIcao)
        val explicitOrig = originAirport ?: WorldAirportCatalog.findByIcao(flight.originAirportIcao)
        val distToDest = explicitDest?.let {
            FlightGeodesic.haversineNm(flight.latitude, flight.longitude, it.latitude, it.longitude)
        }
        val distToOrig = explicitOrig?.let {
            FlightGeodesic.haversineNm(flight.latitude, flight.longitude, it.latitude, it.longitude)
        }

        val localPair = WorldAirportCatalog.findNearestAirport(
            lat = flight.latitude,
            lon = flight.longitude,
            includeNonScheduledGround = flight.onGround
        )

        val isClimbingFromOrigin = !flight.onGround &&
            explicitOrig != null &&
            distToOrig != null &&
            distToOrig <= 45.0 &&
            flight.altitudeFeet < 18_500 &&
            (flight.verticalRateFpm >= 250 || (distToOrig <= 12.0 && flight.altitudeFeet < 4_000)) &&
            (distToDest == null || distToOrig < distToDest)

        val nearestPair: Pair<AirportHub, Double>? = when {
            // 1. Physically on an airport's surface (<= 4.5 NM from ARP); off-airport downtown heliports fall through to major hub
            flight.onGround && (localPair == null || localPair.second <= 4.5) -> {
                when {
                    explicitDest != null && distToDest != null && distToDest <= 2.8 &&
                        (localPair == null || distToDest <= localPair.second + 0.6) ->
                        explicitDest to distToDest
                    explicitOrig != null && distToOrig != null && distToOrig <= 2.8 &&
                        (localPair == null || distToOrig <= localPair.second + 0.6) ->
                        explicitOrig to distToOrig
                    else -> localPair
                }
            }

            // 2. Climbing out of origin terminal Tower / Departure airspace (evaluated before destination for short metro hops)
            isClimbingFromOrigin ->
                explicitOrig to distToOrig

            // 3. Arriving into known or runway-inferred destination Tower / TRACON airspace (<= 65 NM & < 18,500 ft)
            //    Prioritized over neighboring small municipal strips (e.g. KHHR 2.2 NM south of KLAX final approach!)
            !flight.onGround && explicitDest != null && distToDest != null &&
                distToDest <= 65.0 && flight.altitudeFeet < 18_500 ->
                explicitDest to distToDest

            // 4. Unrouted low-altitude traffic (< 3,500 ft) right inside a local airport's traffic pattern
            //    (<= 3.5 NM for small tier < 3 strips, or <= 10.0 NM for tier >= 3 commercial hubs)
            !flight.onGround && localPair != null && flight.altitudeFeet < 3_500 &&
                (localPair.second <= 3.5 || (localPair.first.tier >= 3 && localPair.second <= 10.0)) ->
                localPair

            // 5. Low/mid-altitude (< 18,500 ft) or off-airport ground rotorcraft near a small regional field (tier < 3):
            //    prefer major TRACON LiveATC hub (tier >= 3) within 65 NM
            flight.altitudeFeet < 18_500 && (localPair == null || localPair.first.tier < 3) ->
                WorldAirportCatalog.findNearestMajorLiveAtcHub(
                    lat = flight.latitude,
                    lon = flight.longitude,
                    maxDistNm = 65.0
                ) ?: localPair

            // 6. High-altitude cruise (>= 18,500 ft): prefer major regional Center/Control hub (tier >= 3) within 130 NM
            !flight.onGround && flight.altitudeFeet >= 18_500 && (localPair == null || localPair.first.tier < 3) ->
                WorldAirportCatalog.findNearestMajorLiveAtcHub(
                    lat = flight.latitude,
                    lon = flight.longitude,
                    maxDistNm = 130.0
                ) ?: localPair

            else -> localPair
        }
        val fallbackAirport = AirportHub(
            icao = "RJTT",
            iata = "HND",
            nameEn = "Tokyo Haneda",
            nameJa = "東京国際空港 (羽田)",
            countryCode = "JP",
            latitude = 35.5494,
            longitude = 139.7798,
            towerFreqMhz = "118.100",
            approachFreqMhz = "119.100",
            centerName = "Tokyo Control",
            centerFreqMhz = "132.300"
        )
        val (airport, distanceNm) = nearestPair ?: (fallbackAirport to 0.0)

        val shortCityName = airport.nameEn.substringBefore(" ")
        val (facilityName, freq) = when {
            flight.onGround || (distanceNm <= 12.0 && flight.altitudeFeet < 3500) ->
                "$shortCityName Tower" to airport.towerFreqMhz
            distanceNm <= 55.0 && flight.altitudeFeet < 18500 ->
                "$shortCityName Approach" to airport.approachFreqMhz
            else ->
                airport.centerName to airport.centerFreqMhz
        }

        return AtcFacilityContext(
            airport = airport,
            facilityName = facilityName,
            frequencyMhz = freq,
            distanceNm = distanceNm,
            isLiveAtcAvailable = airport.isLiveAtcAvailable,
            liveAtcUrl = airport.liveAtcUrl,
            restrictionNoticeJa = airport.radioRestrictionNoticeJa
        )
    }

    fun generateDialogue(
        selectedFlight: FlightState,
        facility: AtcFacilityContext,
        metar: MetarWeather?,
        nearbyFlights: List<FlightState> = emptyList(),
        isPostLandingGround: Boolean = false
    ): List<AtcTransmission> {
        val callsignSpoken = formatRadioCallsign(selectedFlight.displayCallsign)
        val callsignCode = selectedFlight.displayCallsign
        val heading3 = String.format(
            Locale.US,
            "%03d",
            ((selectedFlight.navTargetHeadingDeg ?: selectedFlight.headingDeg).roundToInt() % 360 + 360) % 360
        )
        val headingSpoken = spellAviationDigits(heading3)
        val qnhVal = metar?.qnhHpa ?: selectedFlight.navQnhHpa?.roundToInt() ?: 1013
        val qnhSpoken = spellAviationDigits(qnhVal.toString())
        val windDir3 = String.format(Locale.US, "%03d", (metar?.windDirDeg ?: 310).coerceIn(0, 360))
        val windSpd = (metar?.windSpeedKt ?: 10).coerceAtLeast(3)
        val windSpoken = "wind ${spellAviationDigits(windDir3)} at ${spellAviationDigits(windSpd.toString())}"
        val selectedIsHelicopter = AircraftCategoryCatalog.isHelicopter(selectedFlight)

        val transmissions = mutableListOf<AtcTransmission>()

        when (selectedFlight.flightPhase) {
            FlightPhase.GROUND -> {
                if (isPostLandingGround) {
                    transmissions += AtcTransmission(
                        id = "${selectedFlight.icao24}_1",
                        speakerRole = AtcSpeakerRole.CONTROLLER,
                        stationOrCallsign = facility.facilityName,
                        frequencyMhz = facility.frequencyMhz,
                        englishText = "$callsignSpoken, ${facility.facilityName}, welcome, vacate runway when able and taxi to arrival gate, QNH $qnhSpoken.",
                        japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、着陸確認。滑走路を離脱し、到着ゲートまで地上走行してください。QNH $qnhVal。"
                    )
                    transmissions += AtcTransmission(
                        id = "${selectedFlight.icao24}_2",
                        speakerRole = AtcSpeakerRole.PILOT,
                        stationOrCallsign = callsignCode,
                        frequencyMhz = facility.frequencyMhz,
                        englishText = "Vacating runway, taxi to gate, QNH $qnhSpoken, $callsignSpoken.",
                        japaneseTranslation = "滑走路を離脱し到着ゲートまで地上走行します、QNH $qnhVal。[$callsignCode]",
                        isHelicopterPilot = selectedIsHelicopter
                    )
                } else {
                    transmissions += AtcTransmission(
                        id = "${selectedFlight.icao24}_1",
                        speakerRole = AtcSpeakerRole.CONTROLLER,
                        stationOrCallsign = facility.facilityName,
                        frequencyMhz = facility.frequencyMhz,
                        englishText = "$callsignSpoken, ${facility.facilityName}, $windSpoken, QNH $qnhSpoken, taxi to holding point, report ready for departure.",
                        japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、風向 ${windDir3}度 ${windSpd}ノット、QNH $qnhVal。滑走路手前停止位置まで地上走行し、離陸準備完了を通報してください。"
                    )
                    transmissions += AtcTransmission(
                        id = "${selectedFlight.icao24}_2",
                        speakerRole = AtcSpeakerRole.PILOT,
                        stationOrCallsign = callsignCode,
                        frequencyMhz = facility.frequencyMhz,
                        englishText = "Taxi to holding point, QNH $qnhSpoken, wilco, $callsignSpoken.",
                        japaneseTranslation = "滑走路手前まで地上走行、QNH $qnhVal、了解しました。[$callsignCode]",
                        isHelicopterPilot = selectedIsHelicopter
                    )
                }
            }

            FlightPhase.TAKEOFF_CLIMB -> {
                val targetAlt = selectedFlight.navTargetAltitudeFeet
                    ?: (selectedFlight.altitudeFeet + 6000).coerceAtMost(35000)
                val targetAltEn = formatAltitudeEnglish(targetAlt)
                val targetAltJa = formatAltitudeJa(targetAlt)
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_1",
                    speakerRole = AtcSpeakerRole.CONTROLLER,
                    stationOrCallsign = facility.facilityName,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "$callsignSpoken, ${facility.facilityName}, radar contact. Climb and maintain $targetAltEn, fly heading $headingSpoken, QNH $qnhSpoken.",
                    japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、レーダー確認。$targetAltJa まで上昇・維持、ヘディング ${heading3}度で飛行、QNH $qnhVal。"
                )
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_2",
                    speakerRole = AtcSpeakerRole.PILOT,
                    stationOrCallsign = callsignCode,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "Climb and maintain $targetAltEn, heading $headingSpoken, QNH $qnhSpoken, $callsignSpoken.",
                    japaneseTranslation = "$targetAltJa まで上昇・維持、ヘディング ${heading3}度、QNH $qnhVal。[$callsignCode]",
                    isHelicopterPilot = selectedIsHelicopter
                )
            }

            FlightPhase.DESCENT_APPROACH -> {
                val targetAlt = selectedFlight.navTargetAltitudeFeet
                    ?: (selectedFlight.altitudeFeet - 4000).coerceAtLeast(3000)
                val targetAltEn = formatAltitudeEnglish(targetAlt)
                val targetAltJa = formatAltitudeJa(targetAlt)
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_1",
                    speakerRole = AtcSpeakerRole.CONTROLLER,
                    stationOrCallsign = facility.facilityName,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "$callsignSpoken, ${facility.facilityName}, radar contact. Descend and maintain $targetAltEn, turn heading $headingSpoken, $windSpoken, QNH $qnhSpoken.",
                    japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、レーダー確認。$targetAltJa へ降下・維持、ヘディング ${heading3}度へ旋回。風 ${windDir3}度 ${windSpd}ノット、QNH $qnhVal。"
                )
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_2",
                    speakerRole = AtcSpeakerRole.PILOT,
                    stationOrCallsign = callsignCode,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "Descend and maintain $targetAltEn, heading $headingSpoken, QNH $qnhSpoken, $callsignSpoken.",
                    japaneseTranslation = "$targetAltJa へ降下・維持、ヘディング ${heading3}度、QNH $qnhVal。[$callsignCode]",
                    isHelicopterPilot = selectedIsHelicopter
                )
            }

            FlightPhase.FINAL_APPROACH -> {
                val rwyNum = String.format(Locale.US, "%02d", ((selectedFlight.headingDeg.roundToInt() + 5) / 10).coerceIn(1, 36))
                val rwySpoken = spellAviationDigits(rwyNum)
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_1",
                    speakerRole = AtcSpeakerRole.CONTROLLER,
                    stationOrCallsign = facility.facilityName,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "$callsignSpoken, ${facility.facilityName}, $windSpoken, QNH $qnhSpoken, Runway $rwySpoken, cleared to land.",
                    japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、風 ${windDir3}度 ${windSpd}ノット、QNH $qnhVal。滑走路 $rwyNum、着陸支障なし（Cleared to land）。"
                )
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_2",
                    speakerRole = AtcSpeakerRole.PILOT,
                    stationOrCallsign = callsignCode,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "Cleared to land Runway $rwySpoken, $callsignSpoken.",
                    japaneseTranslation = "滑走路 $rwyNum 着陸支障なし、了解。[$callsignCode]",
                    isHelicopterPilot = selectedIsHelicopter
                )
            }

            FlightPhase.CRUISE -> {
                val altEn = formatAltitudeEnglish(selectedFlight.altitudeFeet.coerceAtLeast(24000))
                val altJa = formatAltitudeJa(selectedFlight.altitudeFeet.coerceAtLeast(24000))
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_1",
                    speakerRole = AtcSpeakerRole.PILOT,
                    stationOrCallsign = callsignCode,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "${facility.facilityName}, $callsignSpoken, maintaining $altEn, heading $headingSpoken.",
                    japaneseTranslation = "${facility.facilityName}、こちら [$callsignCode]、$altJa を維持、ヘディング ${heading3}度で巡航中。",
                    isHelicopterPilot = selectedIsHelicopter
                )
                transmissions += AtcTransmission(
                    id = "${selectedFlight.icao24}_2",
                    speakerRole = AtcSpeakerRole.CONTROLLER,
                    stationOrCallsign = facility.facilityName,
                    frequencyMhz = facility.frequencyMhz,
                    englishText = "$callsignSpoken, ${facility.facilityName}, roger, radar contact, maintain $altEn, altimeter QNH $qnhSpoken.",
                    japaneseTranslation = "[$callsignCode] こちら ${facility.facilityName}、了解、レーダー確認。引き続き $altJa を維持、QNH $qnhVal。"
                )
            }
        }

        // Weave in 1 real nearby aircraft currently in the same sector for realistic VHF frequency atmosphere
        val sectorPeer = nearbyFlights.firstOrNull {
            it.icao24 != selectedFlight.icao24 &&
                it.callsign.isNotBlank() &&
                FlightGeodesic.haversineNm(
                    selectedFlight.latitude,
                    selectedFlight.longitude,
                    it.latitude,
                    it.longitude
                ) <= 180.0
        }
        if (sectorPeer != null) {
            val peerSpoken = formatRadioCallsign(sectorPeer.displayCallsign)
            val peerAltEn = formatAltitudeEnglish(sectorPeer.altitudeFeet.coerceAtLeast(4000))
            val peerAltJa = formatAltitudeJa(sectorPeer.altitudeFeet.coerceAtLeast(4000))
            val peerHdg = String.format(Locale.US, "%03d", (sectorPeer.headingDeg.roundToInt() % 360 + 360) % 360)
            transmissions += AtcTransmission(
                id = "${sectorPeer.icao24}_sector_3",
                speakerRole = AtcSpeakerRole.CONTROLLER,
                stationOrCallsign = facility.facilityName,
                frequencyMhz = facility.frequencyMhz,
                englishText = "$peerSpoken, traffic advisory, maintain $peerAltEn, continue heading ${spellAviationDigits(peerHdg)}.",
                japaneseTranslation = "[周辺機 ${sectorPeer.displayCallsign}] トラフィック情報、$peerAltJa を維持しヘディング ${peerHdg}度を継続してください。",
                isSelectedAircraft = false
            )
            transmissions += AtcTransmission(
                id = "${sectorPeer.icao24}_sector_4",
                speakerRole = AtcSpeakerRole.PILOT,
                stationOrCallsign = sectorPeer.displayCallsign,
                frequencyMhz = facility.frequencyMhz,
                englishText = "Maintain $peerAltEn, heading ${spellAviationDigits(peerHdg)}, $peerSpoken.",
                japaneseTranslation = "$peerAltJa 維持、ヘディング ${peerHdg}度。 [${sectorPeer.displayCallsign}]",
                isSelectedAircraft = false,
                isHelicopterPilot = AircraftCategoryCatalog.isHelicopter(sectorPeer)
            )
        }

        return transmissions
    }
}
