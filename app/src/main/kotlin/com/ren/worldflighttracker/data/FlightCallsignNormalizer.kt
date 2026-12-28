package com.ren.worldflighttracker.data

import java.util.Locale

/**
 * Parsed representation of a commercial airline flight number or ATC callsign query
 * (e.g. `"JL6"`, `"JL 006"`, `"JAL006"`, `"NH110"`, `"ANA110"`, `"7C1102"`).
 */
data class NormalizedFlightDesignator(
    val rawInput: String,
    val airlineIcao: String,
    val airlineIata: String?,
    val flightNumber: String,
    val canonicalIcaoCallsign: String,
    val paddedIcaoCallsign: String,
    val canonicalIataFlight: String?
) {
    /** Candidate ICAO callsigns ordered by likelihood for ADSBdb / HexDB / live ADS-B matching. */
    val candidateIcaoCallsigns: List<String>
        get() = listOf(canonicalIcaoCallsign, paddedIcaoCallsign).distinct()

    /**Formatted dual label such as `"JAL6 (JL6)"` or `"ANA110 (NH110)"`. */
    val dualDisplayLabel: String
        get() = if (!canonicalIataFlight.isNullOrBlank() && canonicalIataFlight != canonicalIcaoCallsign) {
            "$canonicalIcaoCallsign ($canonicalIataFlight)"
        } else {
            canonicalIcaoCallsign
        }
}

/**
 * Bidirectional IATA (2-char ticket flight number) <-> ICAO (3-letter ATC radar callsign) normalizer.
 *
 * Bridges passenger flight numbers (`"JL6"`, `"NH110"`, `"DL402"`, `"BA7"`) and ATC transponder
 * callsigns (`"JAL6"`, `"JAL006"`, `"ANA110"`, `"DAL402"`, `"BAW7"`) so users can search using
 * whichever code appears on their boarding pass or itinerary.
 */
object FlightCallsignNormalizer {

    // Bidirectional IATA (2-char) to ICAO (3-letter) table covering major global airlines
    private val iataToIcaoPairs: List<Pair<String, String>> = listOf(
        // Japan
        "NH" to "ANA", "JL" to "JAL", "NU" to "JTA", "JC" to "JAC",
        "BC" to "SKY", "HD" to "ADO", "7G" to "SFJ", "6J" to "SNJ",
        "MM" to "APJ", "GK" to "JJP", "ZG" to "TZP", "IJ" to "SJO",
        "JH" to "FDA", "FW" to "IBX", "NQ" to "AJX", "EH" to "AKX",
        "KZ" to "NCA", "MZ" to "AHX", "BV" to "TOK",
        // South Korea
        "KE" to "KAL", "OZ" to "AAR", "7C" to "JJA", "LJ" to "JNA",
        "TW" to "TWB", "ZE" to "ESR", "BX" to "ABL", "RS" to "ASV",
        "RF" to "EOK", "YP" to "APZ", "KJ" to "AIH",
        // Taiwan, Hong Kong & Mainland China
        "CI" to "CAL", "BR" to "EVA", "JX" to "SJX", "IT" to "TTW",
        "CX" to "CPA", "UO" to "HKE", "HX" to "CRK", "LD" to "AHK",
        "CA" to "CCA", "MU" to "CES", "CZ" to "CSN", "HU" to "CHH",
        "ZH" to "CSZ", "MF" to "CXA", "9C" to "CQH", "HO" to "DKH",
        "3U" to "CSC", "SC" to "CDG", "FM" to "CSH",
        // Southeast Asia, South Asia & Oceania
        "SQ" to "SIA", "TR" to "TGW", "TG" to "THA", "MH" to "MAS",
        "AK" to "AXM", "D7" to "XAX", "VN" to "HVN", "VJ" to "VJC",
        "PR" to "PAL", "5J" to "CEB", "GA" to "GAR", "AI" to "AIC",
        "6E" to "IGO", "QF" to "QFA", "JQ" to "JST", "VA" to "VOZ",
        "NZ" to "ANZ",
        // Middle East
        "EK" to "UAE", "QR" to "QTR", "EY" to "ETD", "TK" to "THY",
        "SV" to "SVA", "WY" to "OMA", "GF" to "GFA", "RJ" to "RJA",
        // North & Latin America + Cargo
        "UA" to "UAL", "AA" to "AAL", "DL" to "DAL", "WN" to "SWA",
        "B6" to "JBU", "AS" to "ASA", "HA" to "HAL", "AC" to "ACA",
        "WS" to "WJA", "NK" to "NKS", "F9" to "FFT", "AM" to "AMX",
        "LA" to "LAN", "CM" to "CMP", "AV" to "AVA", "G3" to "GLO",
        "AD" to "AZU", "5X" to "UPS", "FX" to "FDX", "5Y" to "GTI",
        "K4" to "CKS", "PO" to "PAC",
        // Europe
        "BA" to "BAW", "VS" to "VIR", "AF" to "AFR", "LH" to "DLH",
        "KL" to "KLM", "LX" to "SWR", "AY" to "FIN", "SK" to "SAS",
        "OS" to "AUA", "SN" to "BEL", "IB" to "IBE", "AZ" to "ITY",
        "LO" to "LOT", "EI" to "EIN", "FR" to "RYR", "U2" to "EZY",
        "W6" to "WZZ", "TP" to "TAP", "A3" to "AEE", "DY" to "NOZ",
        "FI" to "ICE", "CV" to "CLX"
    )

    private val iataToIcaoMap: Map<String, String> =
        iataToIcaoPairs.toMap()

    private val icaoToIataMap: Map<String, String> =
        iataToIcaoPairs.associate { (iata, icao) -> icao to iata }

    // Matches either 3-letter ICAO prefix + 1..4 digits + optional 1 ATC letter suffix,
    // or 2-char alphanumeric IATA prefix (at least one letter) + 1..4 digits.
    private val cleanFlightRegex = Regex("^([A-Z]{3}|[A-Z0-9]{2})([0-9]{1,4})([A-Z]?)$")
    private val usTailRegex = Regex("^N[1-9][0-9]{0,4}[A-Z]{0,2}$")
    private val jpTailRegex = Regex("^JA[0-9]{2,4}[A-Z0-9]{0,2}$")

    fun icaoForIataAirline(iata: String?): String? =
        iata?.trim()?.uppercase(Locale.US)?.let { iataToIcaoMap[it] }

    fun iataForIcaoAirline(icao: String?): String? =
        icao?.trim()?.uppercase(Locale.US)?.let { icaoToIataMap[it] }

    /**
     * Parses a user search query or ADS-B callsign into a [NormalizedFlightDesignator],
     * returning `null` if [rawQuery] is not a commercial flight designator (e.g., airport name,
     * aircraft type `"B788"` / `"A320"` / `"A350"`, general text with punctuation like `"DAL?"`,
     * or civil registration tails like `"N172SP"` / `"JA841J"`).
     */
    fun parse(rawQuery: String?): NormalizedFlightDesignator? {
        if (rawQuery.isNullOrBlank()) return null
        val trimmed = rawQuery.trim()
        // Reject queries containing non-designator punctuation (such as '?', '/', '.')
        if (trimmed.any { !it.isLetterOrDigit() && it != ' ' && it != '-' }) return null

        val compact = trimmed.uppercase(Locale.US).replace(" ", "").replace("-", "")
        if (compact.length !in 3..8) return null

        // Exclude common aircraft equipment codes & private registration tails
        if (isCommonAircraftTypeToken(compact) || usTailRegex.matches(compact) || jpTailRegex.matches(compact)) {
            return null
        }

        // 1. Try 3-letter ICAO airline prefix first (e.g. "JAL6", "JAL006", "ANA110", "BAW12A")
        if (compact.length >= 4 && compact.substring(0, 3).all { it in 'A'..'Z' } && compact[3].isDigit()) {
            val prefix3 = compact.substring(0, 3)
            val rest = compact.substring(3)
            val trailingLetter = if (rest.last().isLetter()) rest.last().toString() else ""
            val digitsRaw = if (trailingLetter.isNotEmpty()) rest.dropLast(1) else rest
            if (digitsRaw.length in 1..4 && digitsRaw.all { it.isDigit() }) {
                val strippedDigits = digitsRaw.trimStart('0').ifEmpty { "0" }
                if (strippedDigits == "0") return null
                // Require either a known airline prefix or standard commercial callsign pattern
                val mappedIata = icaoToIataMap[prefix3]
                val isKnownCatalogIcao = mappedIata != null || AirlineCatalog.resolveByCode(prefix3) != null
                if (isKnownCatalogIcao || trailingLetter.isEmpty()) {
                    val paddedDigits = if (strippedDigits.length < 3) strippedDigits.padStart(3, '0') else strippedDigits
                    val canonicalIcao = "$prefix3$strippedDigits$trailingLetter"
                    val paddedIcao = "$prefix3$paddedDigits$trailingLetter"
                    val canonicalIata = mappedIata?.let { "$it$strippedDigits" }
                    return NormalizedFlightDesignator(
                        rawInput = trimmed,
                        airlineIcao = prefix3,
                        airlineIata = mappedIata,
                        flightNumber = strippedDigits,
                        canonicalIcaoCallsign = canonicalIcao,
                        paddedIcaoCallsign = paddedIcao,
                        canonicalIataFlight = canonicalIata
                    )
                }
            }
        }

        // 2. Try 2-character IATA airline prefix (e.g. "JL6", "JL006", "NH110", "7C1102", "B6123")
        val match = cleanFlightRegex.matchEntire(compact) ?: return null
        val prefix = match.groupValues[1]
        val digitsRaw = match.groupValues[2]
        val suffix = match.groupValues[3]
        if (prefix.length != 2 || prefix.none { it in 'A'..'Z' } || suffix.isNotEmpty()) return null

        val mappedIcao = iataToIcaoMap[prefix] ?: return null
        val strippedDigits = digitsRaw.trimStart('0').ifEmpty { "0" }
        if (strippedDigits == "0") return null
        val paddedDigits = if (strippedDigits.length < 3) strippedDigits.padStart(3, '0') else strippedDigits

        return NormalizedFlightDesignator(
            rawInput = trimmed,
            airlineIcao = mappedIcao,
            airlineIata = prefix,
            flightNumber = strippedDigits,
            canonicalIcaoCallsign = "$mappedIcao$strippedDigits",
            paddedIcaoCallsign = "$mappedIcao$paddedDigits",
            canonicalIataFlight = "$prefix$strippedDigits"
        )
    }

    /**
     * Returns `true` when a live aircraft's [flightCallsign] corresponds to the same airline
     * and flight number as [parsedQuery] (e.g., user searched `"JL6"` or `"JL 006"` and the
     * aircraft is transmitting `"JAL6"` or `"JAL006"`).
     */
    fun matchesLiveCallsign(flightCallsign: String, parsedQuery: NormalizedFlightDesignator): Boolean {
        val cleanLive = flightCallsign.trim().uppercase(Locale.US)
        if (cleanLive.isEmpty()) return false
        if (cleanLive == parsedQuery.canonicalIcaoCallsign ||
            cleanLive == parsedQuery.paddedIcaoCallsign ||
            cleanLive == parsedQuery.canonicalIataFlight
        ) {
            return true
        }
        val parsedLive = parse(cleanLive) ?: return false
        return parsedLive.airlineIcao == parsedQuery.airlineIcao &&
            parsedLive.flightNumber == parsedQuery.flightNumber
    }

    private fun isCommonAircraftTypeToken(compact: String): Boolean {
        if (compact.length != 4) return false
        return (compact.startsWith("B7") && compact[2].isDigit()) ||
            (compact.startsWith("A3") && compact[2].isDigit()) ||
            (compact.startsWith("A2") && compact[2].isDigit()) ||
            (compact.startsWith("E1") && compact[2].isDigit()) ||
            (compact.startsWith("CRJ") && compact[3].isDigit()) ||
            (compact.startsWith("DH8"))
    }
}
