package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.data.AircraftCategoryCatalog
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.data.FlightCallsignNormalizer
import com.ren.worldflighttracker.domain.model.FlightSessionSnapshot
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.RegionFilter
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Stateless helpers for flight list filtering, JSON session snapshot export/import, and
 * human-friendly bilingual AI error formatting.
 */
internal object FlightFilterAndSnapshotCodec {

    private val snapshotJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun applyFilters(
        flights: List<FlightState>,
        query: String,
        region: RegionFilter,
        selectedIcao24: String?
    ): List<FlightState> {
        val q = query.trim().lowercase(Locale.ROOT)
        val parsedFlightQuery = FlightCallsignNormalizer.parse(query)
        return flights.filter { f ->
            if (q.isEmpty() && f.icao24 == selectedIcao24) return@filter true

            val matchesRegion = when (region) {
                RegionFilter.WORLD -> true
                RegionFilter.EAST_ASIA -> f.latitude in 18.0..50.0 && f.longitude in 110.0..155.0
                RegionFilter.NORTH_AMERICA -> f.latitude in 15.0..68.0 && f.longitude in -165.0..-52.0
                RegionFilter.EUROPE -> f.latitude in 34.0..71.0 && f.longitude in -15.0..42.0
                RegionFilter.ASIA_PACIFIC -> f.latitude in -48.0..22.0 && (f.longitude >= 92.0 || f.longitude <= -165.0)
            }
            val matchesQuery = if (q.isEmpty()) {
                true
            } else {
                val airline = AirlineCatalog.resolveFromCallsign(f.displayCallsign, f.registration)
                val isHeli = AircraftCategoryCatalog.isHelicopter(f)
                val heliSearchMatch = isHeli && (
                    "ヘリコプター".contains(q) ||
                        "回転翼".contains(q) ||
                        "helicopter".contains(q) ||
                        "rotorcraft".contains(q) ||
                        AircraftCategoryCatalog.resolveHelicopterRoleLabel(f, UiLanguage.JA).orEmpty().lowercase(Locale.ROOT).contains(q) ||
                        AircraftCategoryCatalog.resolveHelicopterRoleLabel(f, UiLanguage.EN).orEmpty().lowercase(Locale.ROOT).contains(q)
                    )
                f.displayCallsign.lowercase(Locale.ROOT).contains(q) ||
                    (parsedFlightQuery != null && FlightCallsignNormalizer.matchesLiveCallsign(f.displayCallsign, parsedFlightQuery)) ||
                    heliSearchMatch ||
                    f.icao24.lowercase(Locale.ROOT).contains(q) ||
                    f.originCountry.lowercase(Locale.ROOT).contains(q) ||
                    f.aircraftType.orEmpty().lowercase(Locale.ROOT).contains(q) ||
                    f.aircraftDescription.orEmpty().lowercase(Locale.ROOT).contains(q) ||
                    f.registeredOwner.orEmpty().lowercase(Locale.ROOT).contains(q) ||
                    f.registration.orEmpty().lowercase(Locale.ROOT).contains(q) ||
                    airline?.nameJa.orEmpty().lowercase(Locale.ROOT).contains(q) ||
                    airline?.nameEn.orEmpty().lowercase(Locale.ROOT).contains(q)
            }
            matchesRegion && matchesQuery
        }
    }

    fun encodeSnapshot(state: FlightTrackerUiState): String {
        val snapshot = FlightSessionSnapshot(
            exportedAtEpochSec = System.currentTimeMillis() / 1000L,
            selectedIcao24 = state.selectedFlight?.icao24,
            selectedCallsign = state.selectedFlight?.displayCallsign,
            traveledTrack = state.traveledTrack,
            plannedWaypoints = state.plannedSegments.flatten(),
            transcripts = state.atcTransmissions
        )
        return snapshotJson.encodeToString(snapshot)
    }

    fun decodeSnapshot(rawJson: String): FlightSessionSnapshot? {
        if (rawJson.isBlank()) return null
        val raw = runCatching { snapshotJson.decodeFromString<FlightSessionSnapshot>(rawJson) }.getOrNull()
            ?: return null
        val hadAnyRawData = raw.exportedAtEpochSec > 0L ||
            !raw.selectedIcao24.isNullOrBlank() ||
            !raw.selectedCallsign.isNullOrBlank() ||
            raw.traveledTrack.isNotEmpty() ||
            raw.plannedWaypoints.isNotEmpty() ||
            raw.transcripts.isNotEmpty()
        if (!hadAnyRawData) return null

        val validTrack = raw.traveledTrack.filter { tp ->
            tp.latitude.isFinite() && tp.longitude.isFinite() &&
                tp.latitude in -90.0..90.0 && tp.longitude in -180.0..180.0 &&
                (tp.headingDeg == null || tp.headingDeg.isFinite())
        }
        val validPlanned = raw.plannedWaypoints.filter { gp ->
            gp.latitude.isFinite() && gp.longitude.isFinite() &&
                gp.latitude in -90.0..90.0 && gp.longitude in -180.0..180.0
        }
        if ((raw.traveledTrack.isNotEmpty() && validTrack.isEmpty()) ||
            (raw.plannedWaypoints.isNotEmpty() && validPlanned.isEmpty())
        ) {
            return null
        }
        return raw.copy(
            traveledTrack = validTrack,
            plannedWaypoints = validPlanned
        )
    }

    fun formatFriendlyAiError(raw: String, lang: UiLanguage): String {
        val modelBadge = Regex("^\\[([^\\]]+)]").find(raw)?.value?.let { "$it " }.orEmpty()
        val lower = raw.lowercase(Locale.US)
        return when {
            lower.contains("timeout") || lower.contains("timed out") ->
                tr(
                    lang,
                    "${modelBadge}AI応答がタイムアウトしました（次の交信で自動再試行します）",
                    "${modelBadge}AI request timed out (will retry automatically on next call)"
                )
            lower.contains("http 429") || lower.contains("resource_exhausted") || lower.contains("quota") ->
                tr(
                    lang,
                    "${modelBadge}無料枠の通信頻度上限(429)に達しました（軽量モデル切替・間隔調整で自動続行します）",
                    "${modelBadge}Free-tier rate limit (429) reached (pacing & model fallback active)"
                )
            lower.contains("http 401") || lower.contains("http 403") || lower.contains("api_key_invalid") ->
                tr(
                    lang,
                    "APIキーが無効または権限不足です（歯車アイコンからAPIキーを確認してください）",
                    "Invalid or unauthorized API key (check your key via the gear icon)"
                )
            else ->
                tr(
                    lang,
                    "AI文字起こしエラー: ${raw.take(120)}",
                    "AI transcription error: ${raw.take(120)}"
                )
        }
    }
}
