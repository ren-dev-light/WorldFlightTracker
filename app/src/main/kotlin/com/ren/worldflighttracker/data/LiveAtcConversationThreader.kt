package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.TranscriptThreadFilter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Reconstructs a single aircraft <-> ATC conversation thread from an interleaved multi-aircraft VHF log.
 *
 * Uses strict Option-A aircraft identity resolution:
 * 1. Matches explicit radar-verified callsigns & ICAO24 hex IDs (`VOZ834`, `JST564`, `SH834`).
 * 2. Matches NATO phonetic tail-number phrases (`"Whiskey Zulu"`, `"Sierra Hotel"`) and spoken
 *    pseudo-callsigns (`"Los Angelina twenty one ten"` -> `"Los Angelina 2110"`), while excluding
 *    telemetry numbers (altitudes, flight levels, headings, runways, QNH, frequencies).
 * 3. Pairs adjacent (`<= 7s`) opposite-role (`CONTROLLER` <-> `PILOT`) unbadged readbacks/replies
 *    only when the turn is a genuine continuation (rejecting new facility check-ins such as
 *    `"Sydney approach, ..."` or conflicting flight numbers).
 */
object LiveAtcConversationThreader {

    data class ConversationThreadView(
        val topicLabel: String,
        val entries: List<LiveAtcTranscriptEntry>,
        val contextPairedEntryIds: Set<String>
    )

    internal data class PseudoCallsignInfo(
        val displayLabel: String,
        val prefixWordLower: String?,
        val digits: String
    )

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

    private val telemetryPreWords = setOf(
        "descend", "descent", "descending", "climb", "climbing", "maintain", "maintaining",
        "reaching", "passing", "leaving", "level", "fl", "altitude", "heading", "turn",
        "left", "right", "degrees", "speed", "reduce", "increase", "runway", "rwys", "rwy", "ry",
        "short", "hold", "holding", "qnh", "altimeter", "squawk", "squawking", "transponder",
        "contact", "frequency", "monitor", "decimal", "point", "wind", "visibility",
        "overhead", "miles", "minute", "minutes", "meeting", "via", "star", "sid",
        "at", "to", "above", "below", "cleared", "expect", "cross", "crossing",
        "land", "landing", "final", "vector", "vectors", "direct", "proceed",
        "line", "wait", "vacate", "taxi", "taxiway", "gate", "stand", "ramp", "apron",
        "approach", "tower", "departure", "center", "centre", "ground", "control",
        "delivery", "director", "radar", "radio"
    )

    private val telemetryPostWords = setOf(
        "feet", "ft", "knots", "kt", "decimal", "point", "degrees", "miles", "nm",
        "minutes", "minute", "seconds", "thousand", "hundred", "left", "right", "center", "centre"
    )

    private val nonCallsignPrefixWords = telemetryPreWords + setOf(
        "the", "for", "and", "with", "from", "into", "onto", "over", "under", "until",
        "about", "another", "look", "looking", "traffic", "good", "day", "morning",
        "afternoon", "evening", "hello", "roger", "wilco", "affirm", "negative",
        "thank", "thanks", "heavy", "super"
    )

    private val pilotInitialFacilityHailRegex = Regex(
        "^\\s*(?:[a-z]{3,14}\\s+){0,2}(?:approach|tower|center|centre|departure|ground|control|delivery|director|radar)\\b",
        RegexOption.IGNORE_CASE
    )

    fun buildFilterForClickedEntry(
        clicked: LiveAtcTranscriptEntry,
        allEntriesNewestFirst: List<LiveAtcTranscriptEntry>
    ): TranscriptThreadFilter {
        val chronological = allEntriesNewestFirst.asReversed()
        val clickedIdx = chronological.indexOfFirst { it.id == clicked.id }

        // 1. Direct radar-matched callsign / ICAO24 on clicked card
        if (!clicked.matchedCallsign.isNullOrBlank() || !clicked.matchedIcao24.isNullOrBlank()) {
            val codeUpper = clicked.matchedCallsign?.uppercase(Locale.US)
            val hasCatalogAirline = codeUpper?.let { AtcPhraseologyEngine.extractAirlineSpokenPrefix(it) != null } == true
            val digits = codeUpper?.filter { it.isDigit() }?.takeIf {
                it.length >= 2 || (it.length == 1 && hasCatalogAirline)
            }
            return TranscriptThreadFilter(
                anchorEntryId = clicked.id,
                targetCallsign = codeUpper,
                targetIcao24 = clicked.matchedIcao24,
                phoneticSignature = extractNatoPhoneticPhrase(clicked.englishText),
                extractedCallsignDigits = digits,
                anchorSnapshot = clicked
            )
        }

        // 2. NATO phonetic tail-number phrase (e.g. "Whiskey Zulu")
        val phonetic = extractNatoPhoneticPhrase(clicked.englishText)
        if (phonetic != null) {
            val linkedIdentified = chronological.firstOrNull { cand ->
                val code = cand.matchedCallsign ?: return@firstOrNull false
                val spoken = AtcPhraseologyEngine.formatRadioCallsign(code).lowercase(Locale.US)
                spoken.contains(phonetic.lowercase(Locale.US))
            }
            if (linkedIdentified != null) {
                return TranscriptThreadFilter(
                    anchorEntryId = clicked.id,
                    targetCallsign = linkedIdentified.matchedCallsign?.uppercase(Locale.US),
                    targetIcao24 = linkedIdentified.matchedIcao24,
                    phoneticSignature = phonetic,
                    extractedCallsignDigits = linkedIdentified.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.length >= 2 },
                    anchorSnapshot = clicked
                )
            }
            return TranscriptThreadFilter(
                anchorEntryId = clicked.id,
                phoneticSignature = phonetic,
                anchorSnapshot = clicked
            )
        }

        // 3. Spoken pseudo-callsign + flight number in an unbadged card
        val pseudo = extractPseudoCallsignInfo(clicked.englishText)
        if (pseudo != null) {
            val matchingIdentified = chronological.firstOrNull { cand ->
                val code = cand.matchedCallsign ?: return@firstOrNull false
                code.filter { it.isDigit() } == pseudo.digits &&
                    (pseudo.prefixWordLower == null ||
                        AtcPhraseologyEngine.formatRadioCallsign(code).lowercase(Locale.US).contains(pseudo.prefixWordLower))
            }
            if (matchingIdentified != null) {
                return TranscriptThreadFilter(
                    anchorEntryId = clicked.id,
                    targetCallsign = matchingIdentified.matchedCallsign?.uppercase(Locale.US),
                    targetIcao24 = matchingIdentified.matchedIcao24,
                    extractedCallsignDigits = pseudo.digits,
                    extractedDisplayLabel = pseudo.displayLabel,
                    anchorSnapshot = clicked
                )
            }
            return TranscriptThreadFilter(
                anchorEntryId = clicked.id,
                extractedCallsignDigits = pseudo.digits,
                extractedDisplayLabel = pseudo.displayLabel,
                anchorSnapshot = clicked
            )
        }

        // 4. Bare clearance/readback with no callsign: check immediate 1-hop (<= 7s) or 2-hop (<= 6s + <= 7s, <= 12s total)
        //    alternating-role conversational neighbor
        if (clickedIdx >= 0) {
            val hop1Candidate = listOf(
                chronological.getOrNull(clickedIdx + 1) to +1,
                chronological.getOrNull(clickedIdx - 1) to -1
            ).filter { (nb, dir) ->
                nb != null &&
                    areCompatibleChannels(clicked, nb) &&
                    nb.speakerRole != clicked.speakerRole &&
                    (!nb.matchedCallsign.isNullOrBlank() || !nb.matchedIcao24.isNullOrBlank()) &&
                    secondsBetweenTimestamps(clicked.timestampLabel, nb.timestampLabel) <= 7 &&
                    isCleanConversationalTurnPair(
                        earlier = if (dir > 0) clicked else nb,
                        later = if (dir > 0) nb else clicked,
                        expectedDigits = nb.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() },
                        expectedPhonetic = null
                    ) &&
                    !hasConflictingAircraftReference(
                        candidateText = clicked.englishText,
                        expectedDigits = nb.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() },
                        expectedAirlineLower = nb.matchedCallsign?.let {
                            AtcPhraseologyEngine.extractAirlineSpokenPrefix(it)?.lowercase(Locale.US)
                        },
                        expectedPhoneticLower = null
                    )
            }.minByOrNull { (nb, _) ->
                secondsBetweenTimestamps(clicked.timestampLabel, nb!!.timestampLabel)
            }?.first

            if (hop1Candidate != null) {
                return TranscriptThreadFilter(
                    anchorEntryId = clicked.id,
                    targetCallsign = hop1Candidate.matchedCallsign?.uppercase(Locale.US),
                    targetIcao24 = hop1Candidate.matchedIcao24,
                    extractedCallsignDigits = hop1Candidate.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.length >= 2 },
                    anchorSnapshot = clicked
                )
            }

            // 2-hop parent/child lookup for 3-turn exchanges (e.g. ATC [EVA622] -> Pilot readback -> ATC follow-up)
            val hop2Candidate = listOf(-1, +1).mapNotNull { step ->
                val mid = chronological.getOrNull(clickedIdx + step) ?: return@mapNotNull null
                val far = chronological.getOrNull(clickedIdx + 2 * step) ?: return@mapNotNull null
                if (!areCompatibleChannels(clicked, mid) || !areCompatibleChannels(mid, far)) return@mapNotNull null
                if (!mid.matchedCallsign.isNullOrBlank() || !mid.matchedIcao24.isNullOrBlank()) return@mapNotNull null
                if (far.matchedCallsign.isNullOrBlank() && far.matchedIcao24.isNullOrBlank()) return@mapNotNull null
                if (mid.speakerRole == clicked.speakerRole || far.speakerRole == mid.speakerRole) return@mapNotNull null

                val gapClickedToMid = secondsBetweenTimestamps(clicked.timestampLabel, mid.timestampLabel)
                val gapMidToFar = secondsBetweenTimestamps(mid.timestampLabel, far.timestampLabel)
                val totalSpan = secondsBetweenTimestamps(clicked.timestampLabel, far.timestampLabel)
                if (gapClickedToMid > 6 || gapMidToFar > 7 || totalSpan > 12) return@mapNotNull null

                val farDigits = far.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
                val farAirline = far.matchedCallsign?.let {
                    AtcPhraseologyEngine.extractAirlineSpokenPrefix(it)?.lowercase(Locale.US)
                }
                val pair1Ok = isCleanConversationalTurnPair(
                    earlier = if (step < 0) mid else clicked,
                    later = if (step < 0) clicked else mid,
                    expectedDigits = farDigits,
                    expectedPhonetic = null
                )
                val pair2Ok = isCleanConversationalTurnPair(
                    earlier = if (step < 0) far else mid,
                    later = if (step < 0) mid else far,
                    expectedDigits = farDigits,
                    expectedPhonetic = null
                )
                if (!pair1Ok || !pair2Ok) return@mapNotNull null
                if (hasConflictingAircraftReference(clicked.englishText, farDigits, farAirline, null)) return@mapNotNull null
                if (hasConflictingAircraftReference(mid.englishText, farDigits, farAirline, null)) return@mapNotNull null
                far to totalSpan
            }.minByOrNull { it.second }?.first

            if (hop2Candidate != null) {
                return TranscriptThreadFilter(
                    anchorEntryId = clicked.id,
                    targetCallsign = hop2Candidate.matchedCallsign?.uppercase(Locale.US),
                    targetIcao24 = hop2Candidate.matchedIcao24,
                    extractedCallsignDigits = hop2Candidate.matchedCallsign?.filter { it.isDigit() }?.takeIf { it.length >= 2 },
                    anchorSnapshot = clicked
                )
            }
        }

        // 5. Standalone unbadged message
        return TranscriptThreadFilter(
            anchorEntryId = clicked.id,
            anchorSnapshot = clicked
        )
    }

    fun isSameThread(current: TranscriptThreadFilter?, clicked: LiveAtcTranscriptEntry): Boolean {
        if (current == null) return false
        if (current.anchorEntryId == clicked.id) return true
        if (!current.targetCallsign.isNullOrBlank() &&
            current.targetCallsign.equals(clicked.matchedCallsign, ignoreCase = true)
        ) {
            return true
        }
        if (!current.targetIcao24.isNullOrBlank() && current.targetIcao24 == clicked.matchedIcao24) {
            return true
        }
        if (clicked.matchedCallsign.isNullOrBlank() && clicked.matchedIcao24.isNullOrBlank()) {
            if (!current.phoneticSignature.isNullOrBlank()) {
                val clickedPhonetic = extractNatoPhoneticPhrase(clicked.englishText)
                if (clickedPhonetic != null && clickedPhonetic.equals(current.phoneticSignature, ignoreCase = true)) {
                    return true
                }
            }
            if (!current.extractedDisplayLabel.isNullOrBlank()) {
                val clickedPseudo = extractPseudoCallsignInfo(clicked.englishText)
                if (clickedPseudo != null && clickedPseudo.displayLabel.equals(current.extractedDisplayLabel, ignoreCase = true)) {
                    return true
                }
            }
        }
        return false
    }

    fun filterConversation(
        allEntriesNewestFirst: List<LiveAtcTranscriptEntry>,
        filter: TranscriptThreadFilter
    ): ConversationThreadView {
        if (allEntriesNewestFirst.isEmpty()) {
            return ConversationThreadView(
                topicLabel = resolveTopicLabel(filter),
                entries = emptyList(),
                contextPairedEntryIds = emptySet()
            )
        }

        val chronological = allEntriesNewestFirst.asReversed()
        val directIndices = HashSet<Int>()
        val contextPairedIds = HashSet<String>()

        val callsign = filter.targetCallsign?.uppercase(Locale.US)
        val icao24 = filter.targetIcao24
        val spokenCallsignLower = callsign?.let {
            AtcPhraseologyEngine.formatRadioCallsign(it).lowercase(Locale.US)
        }
        val catalogAirlineLower = callsign?.let {
            AtcPhraseologyEngine.extractAirlineSpokenPrefix(it)?.lowercase(Locale.US)
        }
        val airlinePrefixLower = catalogAirlineLower
            ?: spokenCallsignLower?.substringBefore(' ')
                ?.takeIf { it.length >= 4 && it !in natoPhoneticWords && it !in spokenDigitWords }
            ?: filter.extractedDisplayLabel?.let { label ->
                label.trim().split(Regex("\\s+"))
                    .dropLastWhile { tok -> tok.all { it.isDigit() } }
                    .joinToString(" ")
                    .lowercase(Locale.US)
                    .takeIf { it.length >= 3 && it !in natoPhoneticWords }
            }
            ?: extractPseudoCallsignInfo(filter.anchorSnapshot.englishText)
                ?.displayLabel
                ?.substringBeforeLast(' ')
                ?.lowercase(Locale.US)
                ?.takeIf { it.length >= 3 && it !in natoPhoneticWords }
        val rawDigits = callsign?.filter { it.isDigit() } ?: filter.extractedCallsignDigits
        val flightDigits = rawDigits?.takeIf {
            it.length >= 2 || (it.length == 1 && airlinePrefixLower != null)
        }
        val phoneticTailLower = filter.phoneticSignature?.lowercase(Locale.US)
            ?: spokenCallsignLower?.split(' ')
                ?.filter { it in natoPhoneticWords }
                ?.takeLast(2)
                ?.takeIf { it.size >= 2 }
                ?.joinToString(" ")

        val hasSpecificAircraftIdentity = callsign != null ||
            icao24 != null ||
            flightDigits != null ||
            phoneticTailLower != null

        val callsignBoundaryRegex = callsign?.takeIf { it.length >= 3 }?.let {
            Regex("(?<![A-Z0-9])${Regex.escape(it)}(?![A-Z0-9])")
        }

        // Pass 1: Direct aircraft identity matches
        for (i in chronological.indices) {
            val e = chronological[i]
            if (e.id == filter.anchorEntryId) {
                directIndices.add(i)
                continue
            }
            if (icao24 != null && e.matchedIcao24 == icao24) {
                directIndices.add(i)
                continue
            }
            if (callsign != null && e.matchedCallsign.equals(callsign, ignoreCase = true)) {
                directIndices.add(i)
                continue
            }
            if (e.matchedCallsign.isNullOrBlank() && e.matchedIcao24.isNullOrBlank() && hasSpecificAircraftIdentity) {
                val upperEn = e.englishText.uppercase(Locale.US)
                if (callsignBoundaryRegex != null && callsignBoundaryRegex.containsMatchIn(upperEn)) {
                    directIndices.add(i)
                    continue
                }
                val normText = LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers(e.englishText)
                val normLower = normText.lowercase(Locale.US)
                if (phoneticTailLower != null && containsPhraseOnBoundary(normLower, phoneticTailLower)) {
                    directIndices.add(i)
                    continue
                }
                if (airlinePrefixLower != null && containsPhraseOnBoundary(normLower, airlinePrefixLower)) {
                    if (flightDigits != null && containsFlightDigitsWithAirline(normText, flightDigits)) {
                        directIndices.add(i)
                        continue
                    }
                }
                if (flightDigits != null && flightDigits.length >= 3 &&
                    containsNonTelemetryFlightNumber(normText, flightDigits) &&
                    !hasConflictingAircraftReference(
                        candidateText = e.englishText,
                        expectedDigits = flightDigits,
                        expectedAirlineLower = airlinePrefixLower,
                        expectedPhoneticLower = phoneticTailLower
                    )
                ) {
                    directIndices.add(i)
                    continue
                }
            }
        }

        // Pass 2: Strict Option-A adjacent Q&A turn pairing (1-hop <= 7s, plus controlled 2-hop <= 6s / <= 12s total
        // for 3-turn exchanges such as ATC instruction -> Pilot readback -> ATC follow-up on the same channel)
        val pairedIndices = HashSet<Int>()
        if (hasSpecificAircraftIdentity) {
            data class Hop1Link(val baseIdx: Int, val hop1Idx: Int, val step: Int)
            val hop1Links = ArrayList<Hop1Link>()

            for (idx in directIndices) {
                val baseEntry = chronological[idx]
                for (step in intArrayOf(-1, +1)) {
                    val neighborIdx = idx + step
                    val nb = chronological.getOrNull(neighborIdx) ?: continue
                    if (neighborIdx in directIndices) continue
                    if (!areCompatibleChannels(baseEntry, nb)) continue
                    if (!nb.matchedCallsign.isNullOrBlank() || !nb.matchedIcao24.isNullOrBlank()) continue
                    if (nb.speakerRole == baseEntry.speakerRole) continue
                    if (secondsBetweenTimestamps(baseEntry.timestampLabel, nb.timestampLabel) > 7) continue

                    val earlier = if (step < 0) nb else baseEntry
                    val later = if (step < 0) baseEntry else nb
                    if (!isCleanConversationalTurnPair(
                            earlier = earlier,
                            later = later,
                            expectedDigits = flightDigits,
                            expectedPhonetic = phoneticTailLower
                        )
                    ) {
                        continue
                    }
                    if (hasConflictingAircraftReference(
                            candidateText = nb.englishText,
                            expectedDigits = flightDigits,
                            expectedAirlineLower = airlinePrefixLower,
                            expectedPhoneticLower = phoneticTailLower
                        )
                    ) {
                        continue
                    }
                    pairedIndices.add(neighborIdx)
                    contextPairedIds.add(nb.id)
                    hop1Links.add(Hop1Link(baseIdx = idx, hop1Idx = neighborIdx, step = step))
                }
            }

            // Controlled 2nd hop for 3-turn alternating back-and-forth (e.g. ATC [EVA622] -> Pilot -> ATC follow-up)
            for (link in hop1Links) {
                val baseEntry = chronological[link.baseIdx]
                val hop1Entry = chronological[link.hop1Idx]
                val hop2Idx = link.hop1Idx + link.step
                val hop2Entry = chronological.getOrNull(hop2Idx) ?: continue
                if (hop2Idx in directIndices || hop2Idx in pairedIndices) continue
                if (!areCompatibleChannels(hop1Entry, hop2Entry)) continue
                if (!hop2Entry.matchedCallsign.isNullOrBlank() || !hop2Entry.matchedIcao24.isNullOrBlank()) continue
                if (hop2Entry.speakerRole == hop1Entry.speakerRole) continue

                val hop2GapSec = secondsBetweenTimestamps(hop1Entry.timestampLabel, hop2Entry.timestampLabel)
                val totalSpanSec = secondsBetweenTimestamps(baseEntry.timestampLabel, hop2Entry.timestampLabel)
                if (hop2GapSec > 6 || totalSpanSec > 12) continue

                val earlier = if (link.step < 0) hop2Entry else hop1Entry
                val later = if (link.step < 0) hop1Entry else hop2Entry
                if (!isCleanConversationalTurnPair(
                        earlier = earlier,
                        later = later,
                        expectedDigits = flightDigits,
                        expectedPhonetic = phoneticTailLower
                    )
                ) {
                    continue
                }
                if (hasConflictingAircraftReference(
                        candidateText = hop2Entry.englishText,
                        expectedDigits = flightDigits,
                        expectedAirlineLower = airlinePrefixLower,
                        expectedPhoneticLower = phoneticTailLower
                    )
                ) {
                    continue
                }

                // Never steal an unbadged opening prompt/reply that belongs more tightly to an adjacent different aircraft
                val beyond = chronological.getOrNull(hop2Idx + link.step)
                if (beyond != null &&
                    areCompatibleChannels(hop2Entry, beyond) &&
                    beyond.speakerRole != hop2Entry.speakerRole &&
                    secondsBetweenTimestamps(hop2Entry.timestampLabel, beyond.timestampLabel) <= hop2GapSec &&
                    isExplicitlyDifferentAircraft(
                        entry = beyond,
                        expectedCallsign = callsign,
                        expectedIcao24 = icao24,
                        expectedDigits = flightDigits,
                        expectedAirlineLower = airlinePrefixLower,
                        expectedPhoneticLower = phoneticTailLower
                    )
                ) {
                    continue
                }

                pairedIndices.add(hop2Idx)
                contextPairedIds.add(hop2Entry.id)
            }
        }

        val combined = (directIndices + pairedIndices).sorted()
        return ConversationThreadView(
            topicLabel = resolveTopicLabel(filter),
            entries = combined.map { chronological[it] }.asReversed(),
            contextPairedEntryIds = contextPairedIds
        )
    }

    private fun isCleanConversationalTurnPair(
        earlier: LiveAtcTranscriptEntry,
        later: LiveAtcTranscriptEntry,
        expectedDigits: String?,
        expectedPhonetic: String?
    ): Boolean {
        if (earlier.speakerRole == AtcSpeakerRole.CONTROLLER && later.speakerRole == AtcSpeakerRole.PILOT) {
            if (isPilotNewFacilityCallIn(later.englishText)) {
                val normLater = LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers(later.englishText).lowercase(Locale.US)
                val mentionsExpectedDigits = expectedDigits != null &&
                    containsNonTelemetryFlightNumber(normLater, expectedDigits)
                val mentionsExpectedPhonetic = expectedPhonetic != null && normLater.contains(expectedPhonetic)
                if (!mentionsExpectedDigits && !mentionsExpectedPhonetic) {
                    return false
                }
            }
        }
        return true
    }

    internal fun isPilotNewFacilityCallIn(englishText: String): Boolean =
        pilotInitialFacilityHailRegex.containsMatchIn(englishText.trim())

    private fun areCompatibleChannels(a: LiveAtcTranscriptEntry, b: LiveAtcTranscriptEntry): Boolean {
        if (a.airportIcao != null && b.airportIcao != null && a.airportIcao != b.airportIcao) return false
        if (a.channelTitle.isNotBlank() && b.channelTitle.isNotBlank() && a.channelTitle != b.channelTitle) return false
        return true
    }

    private fun containsPhraseOnBoundary(haystackLower: String, phraseLower: String): Boolean {
        if (phraseLower.isBlank()) return false
        return Regex("(?<![a-z0-9])${Regex.escape(phraseLower)}(?![a-z0-9])").containsMatchIn(haystackLower)
    }

    private fun containsFlightDigitsWithAirline(normalizedText: String, targetDigits: String): Boolean {
        val tokens = normalizedText.split(Regex("[^A-Za-z0-9.]+")).filter { it.isNotBlank() }
        for (i in tokens.indices) {
            if (tokens[i] != targetDigits) continue
            val prevLower = tokens.getOrNull(i - 1)?.lowercase(Locale.US)
            val nextLower = tokens.getOrNull(i + 1)?.lowercase(Locale.US)
            if (prevLower != null && prevLower in telemetryPreWords) continue
            if (nextLower != null && nextLower in telemetryPostWords) continue
            return true
        }
        return false
    }

    private fun hasConflictingAircraftReference(
        candidateText: String,
        expectedDigits: String?,
        expectedAirlineLower: String?,
        expectedPhoneticLower: String?
    ): Boolean {
        val candPhonetic = extractNatoPhoneticPhrase(candidateText)?.lowercase(Locale.US)
        if (candPhonetic != null && candPhonetic != expectedPhoneticLower) {
            return true
        }
        val candPseudo = extractPseudoCallsignInfo(candidateText)
        if (candPseudo != null) {
            if (expectedDigits != null && candPseudo.digits != expectedDigits) return true
            if (expectedDigits == null) return true
            val candLabelPrefixLower = candPseudo.displayLabel.substringBeforeLast(' ').lowercase(Locale.US)
            if (expectedAirlineLower != null &&
                candPseudo.prefixWordLower != null &&
                !expectedAirlineLower.contains(candPseudo.prefixWordLower) &&
                !candLabelPrefixLower.contains(expectedAirlineLower)
            ) {
                return true
            }
        }
        if (AtcCallsignMatcher.hasConflictingSpokenAirlineName(candidateText, expectedAirlineLower)) {
            return true
        }
        val otherFlightNums = extractAllNonTelemetryFlightNumbers(candidateText)
        if (otherFlightNums.isNotEmpty()) {
            if (expectedDigits == null) return true
            if (otherFlightNums.any { it != expectedDigits }) return true
        }
        return false
    }

    private fun isExplicitlyDifferentAircraft(
        entry: LiveAtcTranscriptEntry,
        expectedCallsign: String?,
        expectedIcao24: String?,
        expectedDigits: String?,
        expectedAirlineLower: String?,
        expectedPhoneticLower: String?
    ): Boolean {
        if (!entry.matchedIcao24.isNullOrBlank() && expectedIcao24 != null && entry.matchedIcao24 != expectedIcao24) {
            return true
        }
        if (!entry.matchedCallsign.isNullOrBlank()) {
            if (expectedCallsign == null || !entry.matchedCallsign.equals(expectedCallsign, ignoreCase = true)) {
                return true
            }
        }
        return hasConflictingAircraftReference(
            candidateText = entry.englishText,
            expectedDigits = expectedDigits,
            expectedAirlineLower = expectedAirlineLower,
            expectedPhoneticLower = expectedPhoneticLower
        )
    }

    internal fun extractPseudoCallsignInfo(englishText: String): PseudoCallsignInfo? {
        val normalized = LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers(englishText)
        // Preserve '.' during tokenization so VHF frequencies like "118.9" stay intact and are never misread as flight "118"
        val tokens = normalized.split(Regex("[^A-Za-z0-9.]+")).filter { it.isNotBlank() }
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!tok.all { it.isDigit() } || tok.length !in 2..4) continue
            val prev1 = tokens.getOrNull(i - 1) ?: continue
            val prev1Lower = prev1.lowercase(Locale.US)
            val next1Lower = tokens.getOrNull(i + 1)?.lowercase(Locale.US)

            if (prev1Lower in nonCallsignPrefixWords || prev1Lower in natoPhoneticWords) continue
            if (next1Lower != null && next1Lower in telemetryPostWords) continue
            if (!prev1.all { it.isLetter() } || prev1.length < 3) continue

            val prev2 = tokens.getOrNull(i - 2)
            val prev2Valid = prev2 != null &&
                prev2.all { it.isLetter() } &&
                prev2.length >= 3 &&
                prev2.lowercase(Locale.US) !in nonCallsignPrefixWords &&
                prev2.lowercase(Locale.US) !in natoPhoneticWords
            val labelPrefix = if (prev2 != null && prev2Valid) {
                "${titleCaseWord(prev2)} ${titleCaseWord(prev1)}"
            } else {
                titleCaseWord(prev1)
            }
            return PseudoCallsignInfo(
                displayLabel = "$labelPrefix $tok",
                prefixWordLower = prev1Lower,
                digits = tok
            )
        }
        return null
    }

    private fun containsNonTelemetryFlightNumber(normalizedText: String, targetDigits: String): Boolean =
        targetDigits in extractAllNonTelemetryFlightNumbers(normalizedText)

    private fun extractAllNonTelemetryFlightNumbers(rawOrNormalizedText: String): Set<String> {
        val normalized = LiveAtcAiTranscriber.normalizeSpokenDigitsToNumbers(rawOrNormalizedText)
        val tokens = normalized.split(Regex("[^A-Za-z0-9.]+")).filter { it.isNotBlank() }
        val result = HashSet<String>(2)
        for (i in tokens.indices) {
            val tok = tokens[i]
            if (!tok.all { it.isDigit() } || tok.length !in 3..4) continue
            val prevLower = tokens.getOrNull(i - 1)?.lowercase(Locale.US)
            val prev2Lower = tokens.getOrNull(i - 2)?.lowercase(Locale.US)
            val nextLower = tokens.getOrNull(i + 1)?.lowercase(Locale.US)

            if (prevLower != null && prevLower in telemetryPreWords) continue
            if (prevLower in setOf("to", "of", "at", "for", "level", "short") &&
                prev2Lower != null &&
                prev2Lower in telemetryPreWords
            ) {
                continue
            }
            if (nextLower != null && nextLower in telemetryPostWords) continue
            if (tok.length == 4 && tok.endsWith("00") && (prevLower == null || prevLower in nonCallsignPrefixWords)) continue

            result.add(tok)
        }
        return result
    }

    private fun titleCaseWord(w: String): String =
        w.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }

    private fun resolveTopicLabel(filter: TranscriptThreadFilter): String = when {
        !filter.targetCallsign.isNullOrBlank() -> filter.targetCallsign
        !filter.extractedDisplayLabel.isNullOrBlank() -> filter.extractedDisplayLabel
        !filter.phoneticSignature.isNullOrBlank() -> filter.phoneticSignature
        else -> filter.anchorSnapshot.timestampLabel
    }

    internal fun extractNatoPhoneticPhrase(englishText: String): String? {
        val words = englishText.split(Regex("[^A-Za-z-]+")).filter { it.isNotBlank() }
        val run = ArrayList<String>(4)
        var bestRun: List<String>? = null
        for (w in words) {
            if (w.lowercase(Locale.US) in natoPhoneticWords) {
                run.add(w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() })
                if (run.size >= 2 && (bestRun == null || run.size >= bestRun.size)) {
                    bestRun = run.toList()
                }
            } else {
                run.clear()
            }
        }
        return bestRun?.takeLast(3)?.joinToString(" ")
    }

    internal fun secondsBetweenTimestamps(t1: String, t2: String): Int {
        val s1 = parseHhMmSsToSeconds(t1) ?: return 9999
        val s2 = parseHhMmSsToSeconds(t2) ?: return 9999
        val rawDiff = abs(s1 - s2)
        return min(rawDiff, 86400 - rawDiff)
    }

    private fun parseHhMmSsToSeconds(label: String): Int? {
        val parts = label.trim().split(':')
        if (parts.size != 3) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts[2].toIntOrNull() ?: return null
        return h * 3600 + m * 60 + s
    }
}
