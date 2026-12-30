package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AirportRunway
import com.ren.worldflighttracker.domain.model.FlightState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Spoken aviation digit normalizer and 85 NM live radar callsign matcher.
 *
 * Converts ICAO spoken digit & compound-number sequences (e.g. `"twenty one ten"` -> `"2110"`,
 * `"five sixty four"` -> `"564"`, `"tree fower zero"` -> `"340"`) while respecting punctuation
 * clause boundaries so adjacent altitude and flight-number phrases never merge across commas.
 */
internal object AtcCallsignMatcher {

    fun buildNearbyCallsignCandidates(
        airport: AirportHub?,
        allFlights: List<FlightState>,
        maxResults: Int = Int.MAX_VALUE
    ): List<LiveAtcAiTranscriber.NearbyCandidate> {
        if (airport == null || maxResults <= 0) return emptyList()
        val runways = WorldAirportCatalog.runwaysForAirport(airport.icao)
        return allFlights.asSequence()
            .filter { it.callsign.isNotBlank() }
            .mapNotNull { f ->
                val d = FlightGeodesic.haversineNm(airport.latitude, airport.longitude, f.latitude, f.longitude)
                // Include 0 kt aircraft within 4.5 NM of the airport so flights holding short / lined up on runways
                // (e.g. ASA702 waiting at 0 kt for takeoff clearance) are always available to the AI transcriber!
                if (d > 85.0 || (f.onGround && f.groundSpeedKnots < 2 && d > 4.5)) {
                    null
                } else {
                    val rwyHint = if (d <= 10.0 && runways.isNotEmpty()) {
                        resolveAircraftRunwayPositionHint(f, runways)
                    } else {
                        null
                    }
                    Triple(f, d, rwyHint)
                }
            }
            .sortedWith(
                compareBy<Triple<FlightState, Double, String?>> { (f, d, rwyHint) ->
                    // Prioritize runway-aligned, active approach/departure, and moving taxi traffic ahead of 0 kt gate-parked aircraft
                    when {
                        rwyHint != null -> 0
                        !f.onGround && d <= 30.0 && f.altitudeFeet <= 14_000 -> 1
                        f.onGround && f.groundSpeedKnots >= 2 && d <= 5.0 -> 2
                        !f.onGround && d <= 55.0 -> 3
                        f.onGround && d <= 4.5 -> 4
                        else -> 5
                    }
                }.thenBy { it.second }
            )
            .take(maxResults)
            .map { (f, _, rwyHint) ->
                val code = f.displayCallsign.uppercase(Locale.US)
                val spoken = AtcPhraseologyEngine.formatRadioCallsign(code)
                val digits = code.filter { it.isDigit() }
                LiveAtcAiTranscriber.NearbyCandidate(
                    icao24 = f.icao24,
                    callsignCode = code,
                    spokenEnglish = spoken,
                    digitsOnly = digits,
                    runwayHint = rwyHint,
                    onGround = f.onGround,
                    isHelicopter = AircraftCategoryCatalog.isHelicopter(f)
                )
            }
            .toList()
    }

    /**
     * Resolves an aircraft's exact physical runway alignment (e.g. `"on/at RWY 25R"` or `"approaching RWY 25L"`)
     * using sub-0.11 NM cross-track geometry capable of separating closely spaced parallel runways (such as
     * LAX `25R` vs `25L` separated by ~0.15 NM).
     */
    internal fun resolveAircraftRunwayPositionHint(
        flight: FlightState,
        runways: List<AirportRunway>
    ): String? {
        if (runways.isEmpty() || flight.altitudeFeet > 3_800) return null
        var bestLabel: String? = null
        var bestCrossTrackNm = Double.MAX_VALUE

        for (rwy in runways) {
            val midLatRad = Math.toRadians((rwy.leLat + rwy.heLat) * 0.5)
            val cosLat = cos(midLatRad).coerceAtLeast(0.05)
            val dxRwyNm = FlightGeodesic.wrapLongitudeDelta(rwy.heLon - rwy.leLon) * cosLat * 60.0
            val dyRwyNm = (rwy.heLat - rwy.leLat) * 60.0
            val lenNm = hypot(dxRwyNm, dyRwyNm)
            if (lenNm < 0.25) continue
            val ux = dxRwyNm / lenNm
            val uy = dyRwyNm / lenNm

            val pxNm = FlightGeodesic.wrapLongitudeDelta(flight.longitude - rwy.leLon) * cosLat * 60.0
            val pyNm = (flight.latitude - rwy.leLat) * 60.0
            val alongFromLeNm = pxNm * ux + pyNm * uy
            val crossTrackNm = abs(pxNm * uy - pyNm * ux)

            val leBearing = FlightGeodesic.initialBearingDeg(rwy.leLat, rwy.leLon, rwy.heLat, rwy.heLon)
            val heBearing = (leBearing + 180.0) % 360.0

            // 1. Surface / Takeoff Roll / Hold-Short right at runway strip (cross-track <= 0.105 NM = ~635 ft)
            if ((flight.onGround || flight.altitudeFeet <= 400) &&
                crossTrackNm <= 0.105 &&
                alongFromLeNm in -0.30..(lenNm + 0.30) &&
                crossTrackNm < bestCrossTrackNm
            ) {
                val diffLe = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), leBearing)
                val diffHe = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), heBearing)
                val ident = when {
                    flight.groundSpeedKnots >= 8 && diffLe <= 40.0 && diffLe < diffHe -> rwy.leIdent
                    flight.groundSpeedKnots >= 8 && diffHe <= 40.0 && diffHe < diffLe -> rwy.heIdent
                    alongFromLeNm >= lenNm * 0.5 -> rwy.heIdent
                    else -> rwy.leIdent
                }
                bestCrossTrackNm = crossTrackNm
                bestLabel = "on/at RWY $ident"
            }

            // 2. Short Final Approach along extended centerline (0.05..8.0 NM out, cross-track <= 0.115 NM)
            if (!flight.onGround && flight.altitudeFeet in 40..3_800 && crossTrackNm <= 0.115 && crossTrackNm < bestCrossTrackNm) {
                val diffLe = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), leBearing)
                val diffHe = FlightGeodesic.angularHeadingDifference(flight.headingDeg.toDouble(), heBearing)
                if (alongFromLeNm in -8.0..-0.05 && diffLe <= 18.0) {
                    bestCrossTrackNm = crossTrackNm
                    bestLabel = "approaching RWY ${rwy.leIdent}"
                } else if (alongFromLeNm in (lenNm + 0.05)..(lenNm + 8.0) && diffHe <= 18.0) {
                    bestCrossTrackNm = crossTrackNm
                    bestLabel = "approaching RWY ${rwy.heIdent}"
                }
            }
        }
        return bestLabel
    }

    fun buildRadarContextPrompt(
        airport: AirportHub?,
        channelTitle: String,
        candidates: List<LiveAtcAiTranscriber.NearbyCandidate>
    ): String {
        val airportLine = if (airport != null) {
            val rwyPairs = WorldAirportCatalog.runwaysForAirport(airport.icao).map { it.pairLabel }
            val rwyClause = if (rwyPairs.isNotEmpty()) " | Runways: ${rwyPairs.joinToString(", ")}" else ""
            "Airport: ${airport.icao} (${airport.nameEn}), Feed: $channelTitle$rwyClause"
        } else {
            "Feed: $channelTitle"
        }
        val callsignsBlock = if (candidates.isEmpty()) {
            "None"
        } else {
            candidates.joinToString("; ") { c ->
                val tags = buildList {
                    if (c.isHelicopter) add("HELICOPTER")
                    c.runwayHint?.let { add(it) }
                }
                val hintSuffix = if (tags.isNotEmpty()) " [${tags.joinToString(", ")}]" else ""
                "${c.callsignCode}=\"${c.spokenEnglish}\"$hintSuffix"
            }
        }
        return "$airportLine\nNearby radar callsigns: $callsignsBlock"
    }

    private val natoPhoneticWords = setOf(
        "alpha", "alfa", "bravo", "charlie", "delta", "echo", "foxtrot", "golf",
        "hotel", "india", "juliet", "juliett", "kilo", "lima", "mike", "november",
        "oscar", "papa", "quebec", "romeo", "sierra", "tango", "uniform", "victor",
        "whiskey", "xray", "x-ray", "yankee", "zulu"
    )

    private val spokenDigitWords = setOf(
        "zero", "oh", "one", "two", "three", "tree", "four", "fower",
        "five", "fife", "six", "seven", "eight", "niner", "nine", "decimal"
    )

    private val pauseDashSplitRegex = Regex("(?:[—–/]+|--+)")
    private val clauseEndPunct = setOf(',', '.', ';', ':', '?', '!', ')', ']', '、', '。')
    private val clauseSplitRegex = Regex("[,.;:?!()\\[\\]、。]+")
    private val airborneLandingClearanceRegex = Regex(
        "\\b(?:cleared\\s+to\\s+land|clear\\s+to\\s+land|on\\s+the\\s+visual|miles?\\s+final|continue\\s+approach)\\b",
        RegexOption.IGNORE_CASE
    )
    private val taxiwayPrepositionsBeforeDelta = setOf(
        "taxiway", "taxi", "via", "on", "onto", "at", "of", "short", "turn",
        "left", "right", "exit", "vacate", "hold", "holding", "cross", "crossing", "into", "intersection"
    )
    private val nonFlightNumberUnitWords = setOf(
        "feet", "ft", "knots", "kt", "decimal", "point", "degrees", "miles", "nm", "thousand", "hundred"
    )
    private val runwaySideWords = setOf("left", "right", "center", "centre")
    private val ambiguousSingleWordAirlineNames = setOf(
        "delta", "easy", "velocity", "commuter", "lot", "rex", "thai", "swiss", "virgin"
    )
    private val explicitRotorcraftWordRegex = Regex(
        "\\b(?:helicopter|copter|chopper|helimed|medevac|lifeflight|life\\s+flight|mercy\\s+air|air\\s+taxi|hover\\s+taxi|hovering|helipad)\\b",
        RegexOption.IGNORE_CASE
    )
    private val tacticalRotorcraftUnitRegex = Regex(
        "\\b(?:sheriff|trooper|polizei|christoph|air\\s+support|duke|angel|fire\\s+copter)\\s+\\d{1,3}\\b",
        RegexOption.IGNORE_CASE
    )
    private val rotorcraftOwnRiskRampRegex = Regex(
        "\\b(?:from|to)\\s+the\\s+(?:ramp|pad|helipad|spot)\\b.*\\bat\\s+your\\s+own\\s+risk\\b|\\bat\\s+your\\s+own\\s+risk\\b.*\\b(?:ramp|pad|helipad)\\b",
        RegexOption.IGNORE_CASE
    )

    /**
     * Determines whether an ATC transmission involves a rotorcraft / helicopter so the UI can display
     * `"パイロット (ヘリコプター)"` (`"Pilot (Helicopter)"`) instead of generic `"パイロット (航空機)"`.
     *
     * Priority:
     * 1. Live ADS-B airframe match ([matched]) is authoritative (`matched.isHelicopter`).
     * 2. Known commercial scheduled airlines (`UAL`, `ANA`, `QFA`, etc.) are strictly fixed-wing (`false`).
     * 3. Unmatched calls require unmistakable rotorcraft callsigns (`"Copter 2"`, `"Sheriff 21"`, `"Medevac"`)
     *    or helicopter-only ATC clearances (`"air taxi"`, `"hover"`, `"departure from the ramp at your own risk"`),
     *    leaving ambiguous misheard text (e.g. `"Tower, shift 21"`) safely as generic `"パイロット (航空機)"`.
     */
    fun isRotorcraftTransmission(
        englishText: String,
        matched: LiveAtcAiTranscriber.NearbyCandidate?,
        resolvedCallsign: String?
    ): Boolean {
        if (matched != null) {
            return matched.isHelicopter
        }
        if (!resolvedCallsign.isNullOrBlank()) {
            if (AircraftCategoryCatalog.isHelicopterCallsign(resolvedCallsign)) return true
            val airline = AirlineCatalog.resolveFromCallsign(resolvedCallsign)
            if (airline != null && airline.code != "GA") return false
        }
        val norm = normalizeSpokenDigitsToNumbers(englishText)
        return explicitRotorcraftWordRegex.containsMatchIn(norm) ||
            tacticalRotorcraftUnitRegex.containsMatchIn(norm) ||
            rotorcraftOwnRiskRampRegex.containsMatchIn(norm)
    }

    fun resolveSpeakingRadarAircraft(
        englishText: String,
        modelCallsign: String,
        candidates: List<LiveAtcAiTranscriber.NearbyCandidate>
    ): LiveAtcAiTranscriber.NearbyCandidate? {
        if (candidates.isEmpty()) return null
        val spokenAirlineCodes = extractSpokenAirlineCallsigns(englishText)
        val cleanModel = modelCallsign.replace(" ", "").uppercase(Locale.US)
        if (cleanModel.isNotEmpty()) {
            val modelCand = candidates.firstOrNull { it.callsignCode == cleanModel }
            if (modelCand != null && !isModelCallsignContradictedByTranscript(modelCand, englishText, spokenAirlineCodes)) {
                return modelCand
            }
        }

        // Direct match against extracted spoken airline + flight number (e.g. "United 229" -> "UAL229",
        // or "Air France 19" -> "AFR19" matching leading-zero ADS-B transponder "AFR019")
        for (spokenCode in spokenAirlineCodes) {
            val spokenPrefix3 = spokenCode.take(3)
            val spokenDigitsNorm = spokenCode.drop(3).trimStart('0').ifEmpty { "0" }
            val cand = candidates.firstOrNull { it.callsignCode == spokenCode }
                ?: candidates.firstOrNull { c ->
                    c.callsignCode.length >= 4 &&
                        c.callsignCode.take(3) == spokenPrefix3 &&
                        c.digitsOnly.isNotEmpty() &&
                        c.digitsOnly.trimStart('0').ifEmpty { "0" } == spokenDigitsNorm
                }
            if (cand != null && !isGroundCandidateContradictedByLandingClearance(cand, englishText, spokenAirlineCodes)) {
                return cand
            }
        }

        val upperEn = englishText.uppercase(Locale.US)
        // Sort longest codes first and enforce non-alphanumeric boundaries so "ANA10" never matches "ANA106"
        for (cand in candidates.sortedByDescending { it.callsignCode.length }) {
            if (cand.callsignCode.length >= 3) {
                val codeRegex = Regex("(?<![A-Z0-9])${Regex.escape(cand.callsignCode)}(?![A-Z0-9])")
                if (codeRegex.containsMatchIn(upperEn) &&
                    !isGroundCandidateContradictedByLandingClearance(cand, englishText, spokenAirlineCodes)
                ) {
                    return cand
                }
            }
        }

        val normalizedEn = normalizeSpokenDigitsToNumbers(englishText).lowercase(Locale.US)
        for (cand in candidates.sortedByDescending { it.digitsOnly.length }) {
            val catalogPrefix = AtcPhraseologyEngine.extractAirlineSpokenPrefix(cand.callsignCode)
                ?.lowercase(Locale.US)
            val firstSpokenWord = cand.spokenEnglish.substringBefore(' ').lowercase(Locale.US)
            val fallbackAirlineWord = firstSpokenWord.takeIf {
                it.length >= 3 && it !in natoPhoneticWords && it !in spokenDigitWords
            }
            val airlinePhrase = catalogPrefix ?: fallbackAirlineWord

            if (airlinePhrase != null) {
                if (cand.digitsOnly.isNotEmpty() &&
                    containsPhraseOnWordBoundary(normalizedEn, airlinePhrase) &&
                    containsDigitsOnBoundary(normalizedEn, cand.digitsOnly) &&
                    !isGroundCandidateContradictedByLandingClearance(cand, englishText, spokenAirlineCodes)
                ) {
                    // When spokenAirlineCodes explicitly extracted a flight number for this airline, require exact match
                    // so ground "QFA12" never steals a transmission for "Qantas 369" just because "12" appeared elsewhere!
                    val candPrefix3 = cand.callsignCode.take(3)
                    val sameAirlineSpoken = spokenAirlineCodes.filter { it.startsWith(candPrefix3) }
                    if (sameAirlineSpoken.isEmpty() || cand.callsignCode in sameAirlineSpoken) {
                        return cand
                    }
                }
            } else {
                // General Aviation / NATO-spelled tail numbers (e.g. N182SP -> "November One Eight Two Sierra Papa"):
                // Never match on a lone "November" + unrelated telemetry digits; require either the full
                // normalized spoken tail or >= 2 consecutive NATO phonetic tail words + exact digit group.
                val normCandSpoken = normalizeSpokenDigitsToNumbers(cand.spokenEnglish).lowercase(Locale.US)
                if (normCandSpoken.length >= 5 && containsPhraseOnWordBoundary(normalizedEn, normCandSpoken)) {
                    return cand
                }
                val natoPairs = extractConsecutiveNatoPairs(cand.spokenEnglish)
                if (natoPairs.isNotEmpty()) {
                    val hasNatoPair = natoPairs.any { pair -> containsPhraseOnWordBoundary(normalizedEn, pair) }
                    val digitsMatch = cand.digitsOnly.isEmpty() || containsDigitsOnBoundary(normalizedEn, cand.digitsOnly)
                    if (hasNatoPair && digitsMatch) {
                        return cand
                    }
                }
            }
        }
        return null
    }

    /**
     * Resolves a fallback ICAO callsign badge (e.g. `"United 229"` -> `"UAL229"`, `"Qantas 369 heavy"` -> `"QFA369"`)
     * when the aircraft is not yet visible in the local ADS-B feed, while rejecting any LLM `modelCallsign`
     * that contradicts the flight number actually spoken in [englishText].
     */
    fun resolveFallbackDisplayCallsign(
        englishText: String,
        modelCallsign: String,
        candidates: List<LiveAtcAiTranscriber.NearbyCandidate>
    ): String? {
        val spokenCodes = extractSpokenAirlineCallsigns(englishText)
        val cleanModel = modelCallsign.replace(" ", "").uppercase(Locale.US)
        val rejectedGroundCodes = candidates
            .filter { it.onGround && isGroundCandidateContradictedByLandingClearance(it, englishText, spokenCodes) }
            .map { it.callsignCode }
            .toSet()

        val validSpoken = spokenCodes.firstOrNull { it !in rejectedGroundCodes }
        if (validSpoken != null) return validSpoken

        if (cleanModel.length >= 3 && cleanModel !in rejectedGroundCodes) {
            val modelCand = candidates.firstOrNull { it.callsignCode == cleanModel }
            if (modelCand == null || !isModelCallsignContradictedByTranscript(modelCand, englishText, spokenCodes)) {
                return cleanModel
            }
        }
        return null
    }

    private fun isModelCallsignContradictedByTranscript(
        cand: LiveAtcAiTranscriber.NearbyCandidate,
        englishText: String,
        spokenAirlineCodes: List<String>
    ): Boolean {
        if (isGroundCandidateContradictedByLandingClearance(cand, englishText, spokenAirlineCodes)) {
            return true
        }
        if (spokenAirlineCodes.isNotEmpty() && cand.callsignCode !in spokenAirlineCodes) {
            val sharesSpokenDigits = cand.digitsOnly.isNotEmpty() &&
                spokenAirlineCodes.any { it.filter(Char::isDigit) == cand.digitsOnly }
            if (!sharesSpokenDigits) {
                return true
            }
        }
        return false
    }

    private fun isGroundCandidateContradictedByLandingClearance(
        cand: LiveAtcAiTranscriber.NearbyCandidate,
        englishText: String,
        spokenAirlineCodes: List<String>
    ): Boolean {
        if (!cand.onGround || !airborneLandingClearanceRegex.containsMatchIn(englishText)) {
            return false
        }
        // If another distinct spoken flight code (or "<number> heavy") is in the same landing clearance,
        // e.g. malformed "Clear to land 25 left, Qantas 12, 369 heavy" while QFA12 is taxiing on the ground,
        // reject the ground taxiing aircraft!
        if (spokenAirlineCodes.any { it != cand.callsignCode }) return true
        val norm = normalizeSpokenDigitsToNumbers(englishText)
        val heavyNumMatch = Regex("\\b(\\d{2,4})\\s+(?:heavy|super)\\b", RegexOption.IGNORE_CASE).findAll(norm)
        return heavyNumMatch.any { it.groupValues[1] != cand.digitsOnly }
    }

    /**
     * Extracts explicit `<ICAO Prefix><Flight Digits>` callsigns spoken in [englishText]
     * (e.g. `"United 229"` -> `"UAL229"`, `"Qantas 369 heavy"` -> `"QFA369"`), respecting clause
     * boundaries and guarding against Taxiway `"Delta <n>"` or runway `"25 Left"` false positives.
     */
    fun extractSpokenAirlineCallsigns(englishText: String): List<String> {
        if (englishText.isBlank()) return emptyList()
        val phraseEntries = AtcPhraseologyEngine.spokenPhraseToIcaoMap
        val results = ArrayList<String>(2)

        for (rawClause in englishText.split(clauseSplitRegex)) {
            if (rawClause.isBlank()) continue
            val normClause = normalizeSpokenDigitsToNumbers(rawClause)
            val tokens = normClause.split(Regex("[^A-Za-z0-9.]+")).filter { it.isNotBlank() }
            if (tokens.size < 2) continue

            var i = 0
            while (i < tokens.size - 1) {
                var matchedIcao: String? = null
                var phraseWordCount = 0

                for ((phraseLower, icao) in phraseEntries) {
                    val pWords = phraseLower.split(' ')
                    if (i + pWords.size >= tokens.size) continue
                    var allMatch = true
                    for (k in pWords.indices) {
                        if (!tokens[i + k].equals(pWords[k], ignoreCase = true)) {
                            allMatch = false
                            break
                        }
                    }
                    if (!allMatch) continue

                    if (phraseLower == "delta") {
                        val prevInClause = tokens.getOrNull(i - 1)?.lowercase(Locale.US)
                        val candidateNum = tokens.getOrNull(i + 1)
                        if (prevInClause != null &&
                            (prevInClause in taxiwayPrepositionsBeforeDelta || prevInClause in natoPhoneticWords)
                        ) {
                            continue
                        }
                        if (candidateNum != null && candidateNum.length == 1 && prevInClause != null) {
                            continue
                        }
                    }
                    matchedIcao = icao
                    phraseWordCount = pWords.size
                    break
                }

                if (matchedIcao != null) {
                    var numIdx = i + phraseWordCount
                    if (tokens.getOrNull(numIdx)?.equals("flight", ignoreCase = true) == true) {
                        numIdx++
                    }
                    val numTok = tokens.getOrNull(numIdx)
                    if (numTok != null && numTok.length in 1..4 && numTok.all { it.isDigit() }) {
                        val nextLower = tokens.getOrNull(numIdx + 1)?.lowercase(Locale.US)
                        val numVal = numTok.toIntOrNull() ?: 0
                        val isRunwayDesignator = nextLower in runwaySideWords && numVal in 1..36
                        val isTelemetryUnit = nextLower != null && nextLower in nonFlightNumberUnitWords
                        if (!isRunwayDesignator && !isTelemetryUnit) {
                            val code = "$matchedIcao$numTok"
                            if (code !in results) results.add(code)
                            i = numIdx + 1
                            continue
                        }
                    }
                }
                i++
            }
        }

        // Also capture malformed "<Airline> <num1>, <num2> heavy" splits where the real landing flight number
        // sits in the trailing "<num2> heavy" clause (normalizeSpokenDigitsToNumbers strips commas, so inspect raw clauses)
        if (results.size == 1) {
            val primaryPrefix = results[0].take(3)
            val primaryDigits = results[0].drop(3)
            val trailingHeavyRegex = Regex("^(\\d{2,4})\\s+(?:heavy|super)\\b", RegexOption.IGNORE_CASE)
            for (rawClause in englishText.split(clauseSplitRegex)) {
                val normClause = normalizeSpokenDigitsToNumbers(rawClause).trim()
                val m = trailingHeavyRegex.find(normClause) ?: continue
                val trailingDigits = m.groupValues[1]
                if (trailingDigits != primaryDigits) {
                    val altCode = "$primaryPrefix$trailingDigits"
                    if (altCode !in results) results.add(altCode)
                }
            }
        }
        return results
    }

    /**
     * Checks whether [englishText] explicitly addresses an unambiguous airline telephony name
     * (e.g. `"Asiana"`, `"Qantas"`, `"Southwest"`) that conflicts with [expectedAirlineLower].
     */
    fun hasConflictingSpokenAirlineName(
        englishText: String,
        expectedAirlineLower: String?
    ): Boolean {
        if (englishText.isBlank()) return false
        val lower = englishText.lowercase(Locale.US)
        val expectedClean = expectedAirlineLower?.trim()?.lowercase(Locale.US)
        for ((phraseLower, _) in AtcPhraseologyEngine.spokenPhraseToIcaoMap) {
            if (phraseLower.length < 3 || phraseLower in ambiguousSingleWordAirlineNames) continue
            if (!containsPhraseOnWordBoundary(lower, phraseLower)) continue
            if (phraseLower == "united" && containsPhraseOnWordBoundary(lower, "united states")) continue
            if (expectedClean == null) return true
            if (expectedClean.contains(phraseLower) || phraseLower.contains(expectedClean)) continue
            // Check if both phrases map to the exact same ICAO airline (e.g. "Frontier" vs "Frontier Flight" -> FFT)
            val expectedIcao = AtcPhraseologyEngine.spokenPhraseToIcaoMap
                .firstOrNull { it.first == expectedClean }?.second
            val foundIcao = AtcPhraseologyEngine.spokenPhraseToIcaoMap
                .firstOrNull { it.first == phraseLower }?.second
            if (expectedIcao != null && expectedIcao == foundIcao) continue
            return true
        }
        return false
    }

    private fun containsPhraseOnWordBoundary(haystackLower: String, phraseLower: String): Boolean {
        if (phraseLower.isBlank()) return false
        return Regex("(?<![a-z0-9])${Regex.escape(phraseLower)}(?![a-z0-9])").containsMatchIn(haystackLower)
    }

    private fun containsDigitsOnBoundary(haystackLower: String, digits: String): Boolean {
        if (digits.isEmpty()) return false
        return Regex("(?<!\\d)${Regex.escape(digits)}(?!\\d)").containsMatchIn(haystackLower)
    }

    private fun extractConsecutiveNatoPairs(spokenEnglish: String): List<String> {
        val tokens = spokenEnglish.lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        val pairs = ArrayList<String>(3)
        var run = ArrayList<String>(3)
        for (tok in tokens) {
            if (tok in natoPhoneticWords) {
                run.add(tok)
                if (run.size >= 2) {
                    pairs.add("${run[run.size - 2]} ${run[run.size - 1]}")
                }
            } else {
                run = ArrayList(3)
            }
        }
        return pairs
    }

    fun normalizeSpokenDigitsToNumbers(text: String): String {
        val singleMap = mapOf(
            "zero" to "0", "oh" to "0", "one" to "1", "two" to "2", "three" to "3",
            "tree" to "3", "four" to "4", "fower" to "4", "five" to "5", "fife" to "5",
            "six" to "6", "seven" to "7", "eight" to "8", "niner" to "9", "nine" to "9"
        )
        val teenMap = mapOf(
            "ten" to "10", "eleven" to "11", "twelve" to "12", "thirteen" to "13",
            "fourteen" to "14", "fifteen" to "15", "sixteen" to "16", "seventeen" to "17",
            "eighteen" to "18", "nineteen" to "19"
        )
        val tensPrefixMap = mapOf(
            "twenty" to "2", "thirty" to "3", "forty" to "4", "fifty" to "5",
            "sixty" to "6", "seventy" to "7", "eighty" to "8", "ninety" to "9"
        )
        val nonZeroOnes = setOf("1", "2", "3", "4", "5", "6", "7", "8", "9")

        data class RawWord(val clean: String, val breaksNumberGroupAfter: Boolean)
        val words = ArrayList<RawWord>()
        for (spaceChunk in text.trim().split(Regex("\\s+"))) {
            if (spaceChunk.isBlank()) continue
            val pauseSegments = spaceChunk.split(pauseDashSplitRegex)
            for ((pauseIdx, pauseSeg) in pauseSegments.withIndex()) {
                val hasPauseDashAfter = pauseIdx < pauseSegments.lastIndex
                val subParts = pauseSeg.split('-')
                var addedInSegment = false
                for ((subIdx, part) in subParts.withIndex()) {
                    val hasClausePunct = part.any { it in clauseEndPunct }
                    val stripped = part.trim { !it.isLetterOrDigit() }
                    if (stripped.isNotEmpty()) {
                        val breaksAfter = hasClausePunct ||
                            (hasPauseDashAfter && subIdx == subParts.lastIndex)
                        words.add(RawWord(stripped, breaksNumberGroupAfter = breaksAfter))
                        addedInSegment = true
                    } else if ((hasClausePunct || hasPauseDashAfter) && words.isNotEmpty()) {
                        val last = words.last()
                        if (!last.breaksNumberGroupAfter) {
                            words[words.lastIndex] = last.copy(breaksNumberGroupAfter = true)
                        }
                    }
                }
                if (!addedInSegment && hasPauseDashAfter && words.isNotEmpty()) {
                    val last = words.last()
                    if (!last.breaksNumberGroupAfter) {
                        words[words.lastIndex] = last.copy(breaksNumberGroupAfter = true)
                    }
                }
            }
        }

        val sb = StringBuilder()
        var prevWasSpokenNumber = false
        var currentDigitRunLen = 0
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val lower = w.clean.lowercase(Locale.US)

            val tensPrefix = tensPrefixMap[lower]
            if (tensPrefix != null) {
                val nextWord = if (!w.breaksNumberGroupAfter) words.getOrNull(i + 1) else null
                val nextOnes = nextWord?.clean?.lowercase(Locale.US)?.let { singleMap[it] }
                    ?.takeIf { it in nonZeroOnes }
                var groupBreak = w.breaksNumberGroupAfter
                val chunk = if (nextOnes != null) {
                    groupBreak = nextWord.breaksNumberGroupAfter
                    i++
                    tensPrefix + nextOnes
                } else {
                    tensPrefix + "0"
                }
                if ((!prevWasSpokenNumber || currentDigitRunLen + chunk.length > 4) && sb.isNotEmpty()) {
                    sb.append(' ')
                    currentDigitRunLen = 0
                }
                sb.append(chunk)
                currentDigitRunLen += chunk.length
                prevWasSpokenNumber = !groupBreak
                if (groupBreak) currentDigitRunLen = 0
                i++
                continue
            }

            val teen = teenMap[lower]
            if (teen != null) {
                if ((!prevWasSpokenNumber || currentDigitRunLen + teen.length > 4) && sb.isNotEmpty()) {
                    sb.append(' ')
                    currentDigitRunLen = 0
                }
                sb.append(teen)
                currentDigitRunLen += teen.length
                prevWasSpokenNumber = !w.breaksNumberGroupAfter
                if (w.breaksNumberGroupAfter) currentDigitRunLen = 0
                i++
                continue
            }

            val single = singleMap[lower]
            if (single != null) {
                if ((!prevWasSpokenNumber || currentDigitRunLen + 1 > 4) && sb.isNotEmpty()) {
                    sb.append(' ')
                    currentDigitRunLen = 0
                }
                sb.append(single)
                currentDigitRunLen += 1
                prevWasSpokenNumber = !w.breaksNumberGroupAfter
                if (w.breaksNumberGroupAfter) currentDigitRunLen = 0
                i++
                continue
            }

            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(w.clean)
            prevWasSpokenNumber = false
            currentDigitRunLen = 0
            i++
        }
        return sb.toString()
    }
}
