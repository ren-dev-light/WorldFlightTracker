package com.ren.worldflighttracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ren.worldflighttracker.data.AirlineCatalog
import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.ui.LocalUiLanguage
import com.ren.worldflighttracker.ui.tr

/**
 * Nearby 85 NM Radio Callsign Cheat-Sheet embedded inside [AtcRadioConsolePane].
 *
 * Maps live ADS-B aircraft within `85 NM` of the tuned ATC airport to their ICAO spoken English
 * radio callsign (`"All Nippon Eight Five Two"`, `"Speedbird Seven"`), allowing 1-tap selection on
 * the radar map without interrupting live audio playback.
 */
@Composable
internal fun NearbyRadioCallsignGuideSection(
    referenceAirport: AirportHub,
    selectedIcao24: String?,
    allFlights: List<FlightState>,
    onSelectFlight: (String) -> Unit,
    onTextFocusChanged: (Boolean) -> Unit
) {
    val lang = LocalUiLanguage.current
    var callsignFilter by rememberSaveable(referenceAirport.icao) { mutableStateOf("") }

    val nearbyEntries = remember(allFlights, referenceAirport.icao, selectedIcao24, callsignFilter) {
        val q = callsignFilter.trim().lowercase()
        allFlights
            .asSequence()
            .filter { it.callsign.isNotBlank() }
            .map { f ->
                val dist = FlightGeodesic.haversineNm(
                    f.latitude,
                    f.longitude,
                    referenceAirport.latitude,
                    referenceAirport.longitude
                )
                Triple(f, dist, AtcPhraseologyEngine.formatRadioCallsign(f.displayCallsign))
            }
            .filter { (f, dist, spoken) ->
                val inSector = dist <= 85.0 || f.icao24 == selectedIcao24
                if (!inSector) return@filter false
                if (q.isEmpty()) {
                    true
                } else {
                    val airline = AirlineCatalog.resolveFromCallsign(f.displayCallsign, f.registration)
                    f.displayCallsign.lowercase().contains(q) ||
                        spoken.lowercase().contains(q) ||
                        airline?.nameJa.orEmpty().lowercase().contains(q) ||
                        airline?.nameEn.orEmpty().lowercase().contains(q)
                }
            }
            .sortedWith(
                compareByDescending<Triple<FlightState, Double, String>> { it.first.icao24 == selectedIcao24 }
                    .thenBy { it.first.onGround && it.first.groundSpeedKnots < 3 }
                    .thenBy { it.second }
            )
            .take(10)
            .toList()
    }

    if (allFlights.isEmpty()) return

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nearby_callsign_guide_section")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            Text(
                text = tr(
                    "周辺機の無線コールサイン早見表 (${referenceAirport.icao} 85NM圏内)",
                    "Nearby Radio Callsign Guide (${referenceAirport.icao} · 85 NM)"
                ),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = tr(
                    "無線で聞こえた英語呼出名や便名番号から機体を特定し、タップすると音声を止めずに地図上で追跡できます。",
                    "Match spoken English callsigns or flight numbers heard on the radio, and tap any row to track it on the map without stopping audio."
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = callsignFilter,
                onValueChange = { callsignFilter = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = {
                    Text(
                        text = tr(
                            "聞こえた番号・呼出名で絞込 (例: 402, Speedbird)",
                            "Filter by flight number or callsign (e.g. 402, Speedbird)"
                        ),
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onTextFocusChanged(it.isFocused) }
                    .testTag("callsign_guide_filter_input")
            )

            if (nearbyEntries.isEmpty()) {
                Text(
                    text = tr("条件に一致する周辺機が見つかりません。", "No nearby aircraft match your filter."),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                nearbyEntries.forEach { (flight, distNm, spokenEn) ->
                    val isCurrent = flight.icao24 == selectedIcao24
                    val airlineLabel = AirlineCatalog.resolveFromCallsign(
                        flight.displayCallsign,
                        flight.registration
                    )?.name(lang)
                    Surface(
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectFlight(flight.icao24) }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .testTag("callsign_guide_item_${flight.icao24}")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "\"$spokenEn\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = flight.displayCallsign,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = buildString {
                                    if (!airlineLabel.isNullOrBlank()) append("$airlineLabel · ")
                                    if (flight.onGround) {
                                        append("GND (${flight.groundSpeedKnots} kt)")
                                    } else {
                                        append("${"%,d".format(flight.altitudeFeet)} ft · ${flight.flightPhase.label(lang)}")
                                    }
                                    append(" · ${"%.1f".format(distNm)} NM")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
