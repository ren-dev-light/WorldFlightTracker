package com.ren.worldflighttracker.domain.model

import kotlinx.serialization.Serializable

/**
 * Operational health classification for a live or scheduled flight.
 *
 * Distinguishes verified timetable on-time performance ([ON_TIME_SMOOTH]) from telemetry-only
 * smooth flight pace ([FLIGHT_PACE_SMOOTH]), delay cautions/disruptions, pre-flight planning
 * for unflown or future-date (e.g. 1-month-ahead) searches ([PRE_FLIGHT_PLANNING]), and
 * incomplete data states ([CHECKING_OR_LIMITED_DATA]) so the UI never fabricates an "On Time" status.
 */
enum class FlightScheduleHealthStatus(
    val defaultBadgeJa: String,
    val defaultBadgeEn: String
) {
    ON_TIME_SMOOTH("順調（定刻通り）", "On Time · Smooth"),
    FLIGHT_PACE_SMOOTH("飛行順調", "Smooth Flight Pace"),
    CAUTION_POSSIBLE_DELAY("遅延注意", "Delay Caution"),
    DELAYED_OR_DISRUPTED("遅延・運航乱れ", "Delayed / Disrupted"),
    PRE_FLIGHT_PLANNING("事前フライト計画", "Pre-Flight Plan"),
    CHECKING_OR_LIMITED_DATA("運航データ確認中", "Checking Flight Status");

    fun defaultBadge(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) defaultBadgeEn else defaultBadgeJa
}

/**
 * Origin of optional BYOK schedule data:
 * - [LIVE_TODAY_SCHEDULE]: Today's operational window (AirLabs `/flight` or `/schedules`, up to ~10h ahead)
 *   carrying live delays, revised times, gate assignments, and tail numbers.
 * - [RECURRING_TIMETABLE]: Regular airline timetable (AirLabs `/routes`) used for future flights
 *   outside today's window (such as trips 1 month ahead).
 */
enum class ByokScheduleSource {
    LIVE_TODAY_SCHEDULE,
    RECURRING_TIMETABLE
}

/**
 * Normalized schedule & gate snapshot returned by an optional free-tier BYOK provider (e.g. AirLabs v9).
 */
@Serializable
data class ByokFlightScheduleSnapshot(
    val source: ByokScheduleSource,
    val flightIata: String? = null,
    val flightIcao: String? = null,
    val airlineIata: String? = null,
    val airlineIcao: String? = null,
    val depIcao: String? = null,
    val depIata: String? = null,
    val arrIcao: String? = null,
    val arrIata: String? = null,
    val depTerminal: String? = null,
    val depGate: String? = null,
    val arrTerminal: String? = null,
    val arrGate: String? = null,
    val arrBaggage: String? = null,
    val scheduledDepLocal: String? = null,
    val estimatedDepLocal: String? = null,
    val scheduledArrLocal: String? = null,
    val estimatedArrLocal: String? = null,
    val scheduledDepEpochSec: Long? = null,
    val estimatedDepEpochSec: Long? = null,
    val scheduledArrEpochSec: Long? = null,
    val estimatedArrEpochSec: Long? = null,
    val delayMinutes: Int? = null,
    val depDelayMinutes: Int? = null,
    val arrDelayMinutes: Int? = null,
    val statusRaw: String? = null,
    val assignedAircraftReg: String? = null,
    val aircraftIcaoType: String? = null,
    val operatingDays: List<String> = emptyList(),
    val durationMinutes: Int? = null
)

/**
 * Airport terminal, security-to-gate walking time, inter-terminal transit guide, and timezone profile.
 */
data class AirportTerminalMobilityInfo(
    val airportIcao: String,
    val airportDisplayJa: String,
    val airportDisplayEn: String,
    val zoneIdId: String,
    val utcOffsetLabel: String,
    val currentLocalClockHHmm: String,
    val terminalSummaryJa: String,
    val terminalSummaryEn: String,
    val securityToFarGateWalkMin: Int,
    val interTerminalTransferJa: String,
    val interTerminalTransferEn: String,
    val isCuratedHubData: Boolean
) {
    fun airportDisplay(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) airportDisplayEn else airportDisplayJa

    fun terminalSummary(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) terminalSummaryEn else terminalSummaryJa

    fun interTerminalTransfer(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) interTerminalTransferEn else interTerminalTransferJa
}

enum class DiagnosticFactorTone {
    POSITIVE,
    CAUTION,
    ALERT,
    INFO
}

/**
 * One grounded piece of operational evidence explaining why a flight is smooth or delayed
 * (e.g., favorable METAR weather, 12 queued departure aircraft on taxiway, thunderstorm gusts,
 * or inbound turnaround aircraft delay).
 */
data class DelayDiagnosticFactor(
    val tone: DiagnosticFactorTone,
    val titleJa: String,
    val titleEn: String,
    val detailJa: String,
    val detailEn: String
) {
    fun title(lang: UiLanguage): String = if (lang == UiLanguage.EN) titleEn else titleJa
    fun detail(lang: UiLanguage): String = if (lang == UiLanguage.EN) detailEn else detailJa
}

/**
 * Complete view-ready practical flight & travel briefing rendered in the console and search pane.
 *
 * Covers both:
 * 1. **Live Today Mode** (`isPreFlightPlanningMode == false`): active airborne flights or today's
 *    pre-departure scheduled flights.
 * 2. **Pre-Flight Planning Mode** (`isPreFlightPlanningMode == true`): unflown or future-date
 *    flight number searches (such as checking a flight 1 month ahead).
 */
data class FlightPracticalBriefing(
    val isPreFlightPlanningMode: Boolean,
    val isLookupLoading: Boolean = false,
    val callsignHeaderDisplay: String,
    val airlineDisplayJa: String? = null,
    val airlineDisplayEn: String? = null,
    val healthStatus: FlightScheduleHealthStatus,
    val badgeTextJa: String,
    val badgeTextEn: String,
    val summaryTextJa: String,
    val summaryTextEn: String,
    val originAirport: AirportHub? = null,
    val destinationAirport: AirportHub? = null,
    val greatCircleTotalNm: Int? = null,
    val remainingNm: Int? = null,
    val estimatedRemainingMinutes: Int? = null,
    val standardBlockDurationMinutes: Int? = null,
    val liveEtaDestLocalFormattedJa: String? = null,
    val liveEtaDestLocalFormattedEn: String? = null,
    val timeDifferenceSummaryJa: String? = null,
    val timeDifferenceSummaryEn: String? = null,
    val byokSchedule: ByokFlightScheduleSnapshot? = null,
    val inboundTurnaroundFlight: FlightState? = null,
    val originMetar: MetarWeather? = null,
    val destinationMetar: MetarWeather? = null,
    val diagnosticFactors: List<DelayDiagnosticFactor> = emptyList(),
    val originMobilityGuide: AirportTerminalMobilityInfo? = null,
    val destMobilityGuide: AirportTerminalMobilityInfo? = null,
    val showCommercialScheduleControls: Boolean = true,
    val officialScheduleLookupUrl: String
) {
    fun badgeText(lang: UiLanguage): String = if (lang == UiLanguage.EN) badgeTextEn else badgeTextJa
    fun summaryText(lang: UiLanguage): String = if (lang == UiLanguage.EN) summaryTextEn else summaryTextJa
    fun airlineDisplay(lang: UiLanguage): String? =
        if (lang == UiLanguage.EN) airlineDisplayEn ?: airlineDisplayJa else airlineDisplayJa ?: airlineDisplayEn

    fun liveEtaDestLocalFormatted(lang: UiLanguage): String? =
        if (lang == UiLanguage.EN) liveEtaDestLocalFormattedEn else liveEtaDestLocalFormattedJa

    fun timeDifferenceSummary(lang: UiLanguage): String? =
        if (lang == UiLanguage.EN) timeDifferenceSummaryEn else timeDifferenceSummaryJa
}
