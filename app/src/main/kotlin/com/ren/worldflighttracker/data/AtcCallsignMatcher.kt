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
        allFlights: List<FlightState>
    ): List<LiveAtcAiTranscriber.NearbyCandidate> {
        if (airport == null) return emptyList()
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
                    // Prioritize runway-aligned / moving / approach traffic ahead of 0 kt gate-parked aircraft
                    when {
                        rwyHint != null -> 0
                        !f.onGround && d <= 20.0 -> 1
                        f.groundSpeedKnots >= 2 && d <= 5.0 -> 2
                        d <= 4.5 -> 3
                        else -> 4
                    }
                }.thenBy { it.second }
            )
            .take(24)
            .map { (f, _, rwyHint) ->
                val code = f.displayCallsign.uppercase(Locale.US)
                val spoken = AtcPhraseologyEngine.formatRadioCallsign(code)
                val digits = code.filter { it.isDigit() }
                LiveAtcAiTranscriber.NearbyCandidate(
                    icao24 = f.icao24,
                    callsignCode = code,
                    spokenEnglish = spoken,
                    digitsOnly = digits,
                    runwayHint = rwyHint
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
                val hintSuffix = c.runwayHint?.let { " [$it]" }.orEmpty()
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

    fun resolveSpeakingRadarAircraft(
        englishText: String,
        modelCallsign: String,
        candidates: List<LiveAtcAiTranscriber.NearbyCandidate>
    ): LiveAtcAiTranscriber.NearbyCandidate? {
        if (candidates.isEmpty()) return null
        val cleanModel = modelCallsign.replace(" ", "").uppercase(Locale.US)
        if (cleanModel.isNotEmpty()) {
            candidates.firstOrNull { it.callsignCode == cleanModel }?.let { return it }
        }

        val upperEn = englishText.uppercase(Locale.US)
        // Sort longest codes first and enforce non-alphanumeric boundaries so "ANA10" never matches "ANA106"
        for (cand in candidates.sortedByDescending { it.callsignCode.length }) {
            if (cand.callsignCode.length >= 3) {
                val codeRegex = Regex("(?<![A-Z0-9])${Regex.escape(cand.callsignCode)}(?![A-Z0-9])")
                if (codeRegex.containsMatchIn(upperEn)) {
                    return cand
                }
            }
        }

        val normalizedEn = normalizeSpokenDigitsToNumbers(englishText).lowercase(Locale.US)
        for (cand in candidates) {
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
                    containsDigitsOnBoundary(normalizedEn, cand.digitsOnly)
                ) {
                    return cand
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
