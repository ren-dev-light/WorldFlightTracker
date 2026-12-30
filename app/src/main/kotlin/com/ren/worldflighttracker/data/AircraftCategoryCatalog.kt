package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.util.Locale

enum class AirframeCategory {
    FIXED_WING,
    ROTORCRAFT_HELICOPTER
}

/**
 * Classifies live ADS-B targets into fixed-wing aircraft vs. rotorcraft/helicopters using
 * official **ICAO Doc 8643** 4-character equipment designators and callsign/registration patterns.
 *
 * Used by:
 * - **Radar & Collection Renderers**: Draws a top-down rotorcraft silhouette with a 4-blade main rotor
 *   instead of a swept-wing jetliner icon.
 * - **Route & ETA Solvers**: Prevents low-altitude patrolling/orbiting helicopters (e.g. `N826PD` `AS50`
 *   at `1,075 ft` / `58 kt`) from being assigned bogus 20+ NM commercial airline destinations.
 */
object AircraftCategoryCatalog {

    /** Official ICAO Doc 8643 rotorcraft & tiltrotor equipment type codes commonly transmitted via ADS-B. */
    private val rotorcraftIcaoTypes: Set<String> = setOf(
        // Airbus Helicopters / Eurocopter / Aerospatiale
        "AS50", "AS55", "AS32", "AS3B", "AS65",
        "EC20", "EC25", "EC30", "EC35", "EC45", "EC55", "EC75",
        "H125", "H130", "H135", "H145", "H160", "H175", "H215", "H225",
        "BO05", "BK17", "ALO2", "ALO3", "ALOU", "SA30", "GAZL", "PUMA", "TIGR", "NH90",
        // Bell Textron
        "B06", "B06T", "B12", "B212", "B214", "B222", "B230",
        "B407", "B412", "B427", "B429", "B430", "B47G", "B47J", "B505", "B525",
        "UH1", "UH1N", "UH1Y", "AH1", "V22",
        // Robinson
        "R22", "R44", "R66",
        // Sikorsky
        "S55P", "S58P", "S61", "S61R", "S64", "S70", "S76", "S92",
        "H60", "H53", "H53S",
        // Leonardo / AgustaWestland
        "A109", "A119", "A129", "A139", "A149", "A169", "A189",
        "AW09", "EH10", "LYNX", "AB18",
        // MD Helicopters / Hughes / Schweizer
        "H500", "MD52", "MD60", "EXPL", "H269", "S300", "AH64",
        // Boeing / Kawasaki / Enstrom / Guimbal / Kaman / Mil / Kamov
        "H47", "H46", "KV07", "KH4", "CABR", "EN28", "EN48", "KMAX", "SH4", "EXEC",
        "MI8", "MI17", "MI24", "MI26", "MI28", "MI35", "KA27", "KA32", "KA52"
    )

    private val explicitHeliCallsignPrefixes = listOf(
        "COPTER", "HELIMED", "MEDEVAC", "LIFEFLT", "AIRMED", "ANGEL", "STARCARE",
        "CHRISTOPH", "LIFELINER", "REGA", "RESCUE", "SAMU", "DRAGON", "UKP", "POLIZEI"
    )

    /** Offline human-readable model names for common ICAO Doc 8643 rotorcraft designators. */
    private val rotorcraftModelNamesByIcaoType: Map<String, String> = mapOf(
        "AS50" to "Airbus / Aerospatiale AS350 Écureuil (H125)",
        "H125" to "Airbus Helicopters H125 Écureuil",
        "AS55" to "Aerospatiale AS355 Écureuil 2",
        "EC20" to "Airbus / Eurocopter EC120 Colibri",
        "EC30" to "Airbus H130 (EC130)",
        "H130" to "Airbus Helicopters H130",
        "EC35" to "Airbus H135 (EC135)",
        "H135" to "Airbus Helicopters H135",
        "EC45" to "Airbus H145 (EC145 / BK117)",
        "H145" to "Airbus Helicopters H145",
        "BK17" to "Kawasaki / MBB BK117",
        "AS65" to "Airbus AS365 Dauphin",
        "EC55" to "Airbus EC155 Dauphin",
        "H160" to "Airbus Helicopters H160",
        "H175" to "Airbus Helicopters H175",
        "AS32" to "Airbus AS332 Super Puma",
        "EC25" to "Airbus H225 Super Puma (EC225)",
        "H225" to "Airbus Helicopters H225 Super Puma",
        "NH90" to "NHIndustries NH90",
        "TIGR" to "Airbus Eurocopter Tiger",
        "R22" to "Robinson R22",
        "R44" to "Robinson R44 Raven",
        "R66" to "Robinson R66 Turbine",
        "B06" to "Bell 206 JetRanger",
        "B407" to "Bell 407",
        "B412" to "Bell 412",
        "B429" to "Bell 429 GlobalRanger",
        "B505" to "Bell 505 Jet Ranger X",
        "UH1" to "Bell UH-1 Iroquois (Huey)",
        "V22" to "Bell Boeing V-22 Osprey",
        "A109" to "Leonardo / AgustaWestland AW109",
        "A119" to "Leonardo AW119 Koala",
        "A139" to "Leonardo AW139",
        "A169" to "Leonardo AW169",
        "A189" to "Leonardo AW189",
        "EH10" to "Leonardo AW101 Merlin",
        "S76" to "Sikorsky S-76",
        "S92" to "Sikorsky S-92",
        "S70" to "Sikorsky S-70 / UH-60 Black Hawk",
        "H60" to "Sikorsky H-60 / UH-60 Black Hawk",
        "H53" to "Sikorsky CH-53 Sea Stallion",
        "H47" to "Boeing CH-47 Chinook",
        "AH64" to "Boeing AH-64 Apache",
        "H500" to "MD Helicopters MD 500",
        "MD52" to "MD Helicopters MD 520N",
        "EXPL" to "MD Helicopters MD 902 Explorer",
        "CABR" to "Guimbal Cabri G2",
        "KMAX" to "Kaman K-MAX",
        "KA32" to "Kamov Ka-32",
        "MI8" to "Mil Mi-8",
        "MI17" to "Mil Mi-17"
    )

    private val militaryOnlyRotorcraftTypes: Set<String> = setOf(
        "AH64", "AH1", "TIGR", "NH90", "UH1Y", "V22", "H53", "H53S", "MI24", "MI28", "MI35", "KA52"
    )

    private val policeOwnerKeywords = listOf(
        "POLICE", "LAPD", "NYPD", "CHP", "SHERIFF", "HIGHWAY PATROL", "STATE TROOPER",
        "PUBLIC SAFETY", "LAW ENFORCEMENT", "GENDARMERIE", "POLIZEI", "BUNDESPOLIZEI",
        "POLITIE", "POLICIA", "CARABINIERI", "GUARDIA DI FINANZA", "GARDA", "PREFECTURE"
    )

    private val medevacRescueOwnerKeywords = listOf(
        "MEDEVAC", "MEDICAL", "HOSPITAL", "AMBULANCE", "LIFE FLIGHT", "LIFEFLIGHT",
        "AIR METHODS", "REACH AIR", "PHI AIR", "METRO AVIATION", "MERCY", "CAREFLIGHT",
        "ADAC", "DRF", "LUFTRETTUNG", "REGA", "ANWB", "SAMU", "SECURITE CIVILE",
        "RESCUE", "SEARCH AND RESCUE", "COAST GUARD", "FIRE DEPT", "FIRE DEPARTMENT", "CAL FIRE"
    )

    private val mediaBroadcastKeywords = listOf(
        "SKYFOX", "AIRWATCH", "NEWS", "BROADCAST", "TELEVISION", "NHK", "ASAHI", "YOMIURI", "MAINICHI"
    )

    private val militaryGovOwnerKeywords = listOf(
        "AIR FORCE", "ARMY", "NAVY", "MARINE CORPS", "SELF-DEFENSE", "DEFENCE", "DEFENSE",
        "BUNDESWEHR", "ROYAL AIR FORCE", "MINISTRY OF", "GOVERNMENT", "DEPARTMENT OF", "STATE OF"
    )

    // Civil law-enforcement / fire / EMS US N-number suffixes frequently used on public-safety helicopters
    private val usPublicSafetyTailRegex = Regex("^N[1-9][0-9]{1,3}(?:PD|SD|FD|HP|LA|CH)$")
    // German/Austrian CHXxx (Christoph) & UK Police UKPxx tactical callsigns
    private val europeanMedevacCallsignRegex = Regex("^(?:CHX|CHRISTOPH|LIFELINER|REGA|HELIMED|SAMU|DRAGON|RESCUE)[0-9A-Z]*$")
    private val europeanPoliceCallsignRegex = Regex("^(?:UKP|POL|POLICE|POLIZEI|GARDA)[0-9A-Z]+$")

    private val uppercaseManufacturerWords = mapOf(
        "AEROSPATIALE" to "Aerospatiale",
        "AIRBUS" to "Airbus",
        "HELICOPTERS" to "Helicopters",
        "EUROCOPTER" to "Eurocopter",
        "ROBINSON" to "Robinson",
        "SIKORSKY" to "Sikorsky",
        "BELL" to "Bell",
        "LEONARDO" to "Leonardo",
        "AGUSTAWESTLAND" to "AgustaWestland",
        "AGUSTA" to "Agusta",
        "BOEING" to "Boeing",
        "KAWASAKI" to "Kawasaki",
        "MITSUBISHI" to "Mitsubishi",
        "TEXTRON" to "Textron",
        "CESSNA" to "Cessna",
        "BEECHCRAFT" to "Beechcraft",
        "BOMBARDIER" to "Bombardier",
        "EMBRAER" to "Embraer",
        "GULFSTREAM" to "Gulfstream",
        "DASSAULT" to "Dassault",
        "PILATUS" to "Pilatus",
        "DIAMOND" to "Diamond",
        "PIPER" to "Piper",
        "CIRRUS" to "Cirrus"
    )

    fun isRotorcraftType(aircraftType: String?): Boolean {
        if (aircraftType.isNullOrBlank()) return false
        return aircraftType.trim().uppercase(Locale.US) in rotorcraftIcaoTypes
    }

    fun isHelicopterCallsign(rawCallsign: String?): Boolean {
        if (rawCallsign.isNullOrBlank()) return false
        val cs = rawCallsign.trim().uppercase(Locale.US)
        return explicitHeliCallsignPrefixes.any { cs.startsWith(it) } ||
            europeanMedevacCallsignRegex.matches(cs) ||
            europeanPoliceCallsignRegex.matches(cs)
    }

    fun classify(flight: FlightState): AirframeCategory {
        if (isRotorcraftType(flight.aircraftType) || isHelicopterCallsign(flight.displayCallsign)) {
            return AirframeCategory.ROTORCRAFT_HELICOPTER
        }
        return AirframeCategory.FIXED_WING
    }

    fun isHelicopter(flight: FlightState): Boolean =
        classify(flight) == AirframeCategory.ROTORCRAFT_HELICOPTER

    /**
     * Produces a clean human-readable aircraft manufacturer + model name (e.g. `"Eurocopter AS-350 Ecureuil"`,
     * `"Robinson R44 II"`, `"Boeing 787-8"`), falling back to the built-in ICAO Doc 8643 rotorcraft table
     * when only a 4-letter type designator (`"AS50"`) is present.
     */
    fun formatCleanModelDescription(
        aircraftType: String?,
        rawDescription: String? = null,
        manufacturer: String? = null,
        modelName: String? = null
    ): String? {
        val cleanMfg = manufacturer?.trim()?.takeIf { it.isNotEmpty() }
        val cleanModel = modelName?.trim()?.takeIf { it.isNotEmpty() }
        val combinedRegistry = when {
            cleanMfg != null && cleanModel != null -> {
                if (cleanModel.startsWith(cleanMfg, ignoreCase = true)) cleanModel else "$cleanMfg $cleanModel"
            }
            cleanModel != null -> cleanModel
            else -> null
        }
        val raw = combinedRegistry ?: rawDescription?.trim()?.takeIf { it.isNotEmpty() }
        if (raw != null) {
            return raw.split(Regex("\\s+")).joinToString(" ") { token ->
                uppercaseManufacturerWords[token.uppercase(Locale.US)] ?: token
            }
        }
        val code = aircraftType?.trim()?.uppercase(Locale.US) ?: return null
        return rotorcraftModelNamesByIcaoType[code]
    }

    /**
     * Formats the registered owner / operating agency for display, distinguishing verified agencies/companies
     * from GDPR / privacy-redacted `"Private"` civilian registrations.
     */
    fun formatRegisteredOwnerDisplay(flight: FlightState, lang: UiLanguage): String? {
        val rawOwner = flight.registeredOwner?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (rawOwner.equals("Private", ignoreCase = true) || rawOwner.equals("Unknown", ignoreCase = true)) {
            return if (lang == UiLanguage.EN) {
                "Private Civil Registry (Owner name unlisted)"
            } else {
                "民間登録機（規定により所有者名非公開）"
            }
        }
        return rawOwner
    }

    /**
     * Returns a concise bilingual category / mission label for a helicopter combining callsign patterns,
     * registered owner / agency names (`LAPD`, `ADAC`, `Sportinvest`, `"Private"`), and military `dbFlags`.
     */
    fun resolveHelicopterRoleLabel(flight: FlightState, lang: UiLanguage): String? {
        if (!isHelicopter(flight)) return null
        val reg = (flight.registration ?: flight.displayCallsign).trim().uppercase(Locale.US)
        val cs = flight.displayCallsign.trim().uppercase(Locale.US)
        val ownerUpper = flight.registeredOwner?.trim()?.uppercase(Locale.US).orEmpty()
        val acTypeUpper = flight.aircraftType?.trim()?.uppercase(Locale.US).orEmpty()

        return when {
            usPublicSafetyTailRegex.matches(reg) ||
                europeanPoliceCallsignRegex.matches(cs) ||
                cs.startsWith("ANGEL") ||
                policeOwnerKeywords.any { ownerUpper.contains(it) } ->
                if (lang == UiLanguage.EN) {
                    "Police / Public Safety Helicopter"
                } else {
                    "警察・防災パトロールヘリ (回転翼機)"
                }

            europeanMedevacCallsignRegex.matches(cs) ||
                cs.contains("MED") ||
                cs.contains("LIFE") ||
                cs.contains("RESCUE") ||
                reg.endsWith("DH") ||
                medevacRescueOwnerKeywords.any { ownerUpper.contains(it) } ->
                if (lang == UiLanguage.EN) {
                    "Medevac / Rescue Helicopter"
                } else {
                    "ドクターヘリ・救難ヘリ (回転翼機)"
                }

            mediaBroadcastKeywords.any { cs.contains(it) || ownerUpper.contains(it) } ->
                if (lang == UiLanguage.EN) {
                    "News / Broadcast Helicopter"
                } else {
                    "報道・空撮ヘリ (回転翼機)"
                }

            flight.isMilitaryOrGovFlag ||
                acTypeUpper in militaryOnlyRotorcraftTypes ||
                militaryGovOwnerKeywords.any { ownerUpper.contains(it) } ->
                if (lang == UiLanguage.EN) {
                    "Military / Government Helicopter"
                } else {
                    "軍用・官公庁ヘリ (回転翼機)"
                }

            ownerUpper == "PRIVATE" ->
                if (lang == UiLanguage.EN) {
                    "Civil Helicopter (Private Registry)"
                } else {
                    "民間登録ヘリ（所有者非公開）"
                }

            ownerUpper.isNotEmpty() ->
                if (lang == UiLanguage.EN) {
                    "Commercial / Corporate Helicopter"
                } else {
                    "民間・法人運航ヘリ (回転翼機)"
                }

            else ->
                if (lang == UiLanguage.EN) {
                    "Helicopter (Rotorcraft)"
                } else {
                    "ヘリコプター (回転翼機)"
                }
        }
    }

    /**
     * Describes a helicopter's live flight regime more accurately than fixed-wing climb/descent thresholds
     * (e.g., `58 kt` at `1,075 ft` is low-altitude patrol/orbiting rather than "descending to land").
     */
    fun resolveHelicopterActivityLabel(flight: FlightState, lang: UiLanguage): String {
        return when {
            flight.onGround || (flight.altitudeFeet < 80 && flight.groundSpeedKnots < 20) ->
                if (lang == UiLanguage.EN) "On Helipad / Ground" else "ヘリパッド・地上駐機中"
            flight.groundSpeedKnots < 22 ->
                if (lang == UiLanguage.EN) "Hovering / Station-Keeping" else "ホバリング・定点滞空中"
            flight.groundSpeedKnots <= 82 && flight.altitudeFeet <= 3_500 ->
                if (lang == UiLanguage.EN) "Low-Alt Patrol / Orbiting" else "低空パトロール・旋回中"
            else ->
                flight.flightPhase.label(lang)
        }
    }
}
