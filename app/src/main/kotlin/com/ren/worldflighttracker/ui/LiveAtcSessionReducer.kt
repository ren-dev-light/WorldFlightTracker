package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.domain.atc.AtcPhraseologyEngine
import com.ren.worldflighttracker.domain.geo.FlightGeodesic
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.LiveAtcChannelOption
import com.ren.worldflighttracker.domain.model.LiveAtcMiniSession
import com.ren.worldflighttracker.domain.model.LiveAtcPlaybackStatus

/**
 * Pure state-transition reducer for the in-pane LiveATC.net stream player.
 *
 * Guarantees two key invariants verified by UI & ViewModel tests:
 * 1. Explicit user Stop/Pause (`isPausedByUser == true`) is never overridden by delayed WebView
 *    channel-discovery or audio events.
 * 2. Explicit user channel selection (`activeChannelId`) is never reset back to Channel 1 when
 *    background DOM polling re-emits discovered feeds.
 */
internal object LiveAtcSessionReducer {

    fun openSession(state: FlightTrackerUiState, airport: AirportHub, url: String): FlightTrackerUiState {
        val distNm = state.selectedFlight?.let { sel ->
            FlightGeodesic.haversineNm(sel.latitude, sel.longitude, airport.latitude, airport.longitude)
        } ?: 10.0
        val hint = AtcPhraseologyEngine.recommendLiveAtcChannelHint(state.selectedFlight, distNm, state.uiLanguage)
        val sectorRole = AtcPhraseologyEngine.recommendLiveAtcSectorRole(state.selectedFlight, distNm)
        val nextNonce = (state.liveAtcSession?.reloadNonce ?: 0) + 1
        return state.copy(
            activeRadioMode = ActiveRadioMode.LIVE_ATC_EXTERNAL,
            liveAtcSession = LiveAtcMiniSession(
                airportIcao = airport.icao,
                airportDisplayName = airport.displayNameWithCodes(state.uiLanguage),
                url = url,
                recommendedChannelHintJa = hint,
                targetSectorRole = sectorRole,
                playbackStatus = LiveAtcPlaybackStatus.SCANNING_CHANNELS,
                isPausedByUser = false,
                showWebFrameDetails = false,
                isMinimized = false,
                reloadNonce = nextNonce,
                airportHub = airport
            )
        )
    }

    fun onChannelsDiscovered(
        state: FlightTrackerUiState,
        airportIcao: String,
        rawChannels: List<LiveAtcChannelOption>
    ): Pair<FlightTrackerUiState, LiveAtcChannelOption?> {
        val current = state.liveAtcSession ?: return state to null
        if (!current.airportIcao.equals(airportIcao, ignoreCase = true)) return state to null

        val ranked = AtcPhraseologyEngine.rankAndSelectBestLiveAtcChannels(
            rawChannels = rawChannels,
            targetSectorRole = current.targetSectorRole
        )
        val best = ranked.firstOrNull { it.isRecommended && it.isUp } ?: ranked.firstOrNull { it.isUp }
        if (best == null) {
            return state.copy(
                activeRadioMode = ActiveRadioMode.NONE,
                liveAtcSession = current.copy(
                    channels = ranked,
                    playbackStatus = if (current.isPausedByUser) {
                        LiveAtcPlaybackStatus.PAUSED
                    } else {
                        LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT
                    }
                )
            ) to null
        }

        val preservedActive = current.activeChannelId?.let { existingId ->
            ranked.firstOrNull { it.id == existingId }
        }
        val targetChannel = preservedActive ?: best

        if (current.isPausedByUser) {
            return state.copy(
                activeRadioMode = ActiveRadioMode.NONE,
                liveAtcSession = current.copy(
                    channels = ranked,
                    activeChannelId = targetChannel.id,
                    activeChannelTitle = targetChannel.title,
                    playbackStatus = LiveAtcPlaybackStatus.PAUSED,
                    isPausedByUser = true
                )
            ) to null
        }

        if (preservedActive != null) {
            return state.copy(
                liveAtcSession = current.copy(channels = ranked)
            ) to null
        }

        return state.copy(
            activeRadioMode = ActiveRadioMode.LIVE_ATC_EXTERNAL,
            liveAtcSession = current.copy(
                channels = ranked,
                activeChannelId = targetChannel.id,
                activeChannelTitle = targetChannel.title,
                playbackStatus = LiveAtcPlaybackStatus.BUFFERING,
                isPausedByUser = false
            )
        ) to targetChannel
    }

    fun onPlaybackStatusChanged(
        state: FlightTrackerUiState,
        status: LiveAtcPlaybackStatus
    ): FlightTrackerUiState {
        val session = state.liveAtcSession ?: return state
        if (session.isPausedByUser && status != LiveAtcPlaybackStatus.PAUSED) {
            return state
        }
        val autoCollapseVerifiedFrame =
            status == LiveAtcPlaybackStatus.PLAYING &&
                session.playbackStatus == LiveAtcPlaybackStatus.VERIFICATION_REQUIRED
        return state.copy(
            activeRadioMode = if (
                status == LiveAtcPlaybackStatus.PAUSED ||
                status == LiveAtcPlaybackStatus.NO_FEED_AT_AIRPORT
            ) {
                ActiveRadioMode.NONE
            } else {
                ActiveRadioMode.LIVE_ATC_EXTERNAL
            },
            liveAtcSession = session.copy(
                playbackStatus = status,
                showWebFrameDetails = if (autoCollapseVerifiedFrame) false else session.showWebFrameDetails
            )
        )
    }
}
