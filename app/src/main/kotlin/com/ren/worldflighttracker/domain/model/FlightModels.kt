package com.ren.worldflighttracker.domain.model

import java.util.Locale
import kotlinx.serialization.Serializable

enum class UiLanguage(val code: String) {
    JA("ja"),
    EN("en")
}

@Serializable
data class GeoPoint(
    val latitude: Double,
    val longitude: Double
)

@Serializable
data class TrackPoint(
    val timestampSec: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeFeet: Int = 0,
    val headingDeg: Float? = null
)

/**
 * Represents a detected landing, helipad shift break, refueling stop, or airport turnaround
 * between two consecutive flight legs of the same airframe (`icao24`).
 */
@Serializable
data class FlightStopoverBreak(
    val latitude: Double,
    val longitude: Double,
    val startEpochSec: Long,
    val endEpochSec: Long,
    val durationMinutes: Int
) {
    fun radarBadgeLabel(lang: UiLanguage): String =
        if (durationMinutes >= 60) {
            val h = durationMinutes / 60
            val m = durationMinutes % 60
            if (lang == UiLanguage.EN) {
                if (m == 0) "⏸ ${h}h stop" else "⏸ ${h}h${m}m stop"
            } else {
                if (m == 0) "⏸ ${h}時間待機" else "⏸ ${h}時間${m}分待機"
            }
        } else {
            if (lang == UiLanguage.EN) "⏸ ${durationMinutes}m stop" else "⏸ ${durationMinutes}分待機"
        }

    fun durationSummary(lang: UiLanguage): String =
        if (durationMinutes >= 60) {
            val h = durationMinutes / 60
            val m = durationMinutes % 60
            if (lang == UiLanguage.EN) {
                if (m == 0) "~${h} hr" else "~${h}h ${m}m"
            } else {
                if (m == 0) "約${h}時間" else "約${h}時間${m}分間"
            }
        } else {
            if (lang == UiLanguage.EN) "~${durationMinutes} min" else "約${durationMinutes}分間"
        }

    /**
     * Formats `(startEpochSec .. endEpochSec)` in [zoneId] as `"HH:mm 〜 HH:mm"` when timestamps
     * are genuine wall-clock Unix epochs (`>= 2000-01-01 UTC`), or `null` for synthetic test epochs.
     */
    fun formatLocalTimeWindow(zoneId: java.time.ZoneId): String? {
        if (startEpochSec < 946_684_800L || endEpochSec < startEpochSec) return null
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.US)
        val startLocal = java.time.Instant.ofEpochSecond(startEpochSec).atZone(zoneId)
        val endLocal = java.time.Instant.ofEpochSecond(endEpochSec).atZone(zoneId)
        return "${fmt.format(startLocal)} 〜 ${fmt.format(endLocal)}"
    }
}

/**
 * Result of splitting a multi-leg historical ADS-B GPS stream into completed prior legs,
 * intermediate stopovers/shift breaks, and the active current flight leg.
 */
data class PartitionedFlightTrack(
    val allCleanPoints: List<TrackPoint>,
    val activeLegPoints: List<TrackPoint>,
    val priorLegTracks: List<List<TrackPoint>>,
    val stopoverBreaks: List<FlightStopoverBreak>
)

@Serializable
data class AirportHub(
    val icao: String,
    val iata: String,
    val nameEn: String,
    val nameJa: String,
    val countryCode: String,
    val latitude: Double,
    val longitude: Double,
    val towerFreqMhz: String,
    val approachFreqMhz: String,
    val centerName: String,
    val centerFreqMhz: String,
    val liveAtcFeedId: String? = null,
    val radioRestrictionNoticeJa: String? = null,
    val tier: Int = 3
) {
    val isLiveAtcAvailable: Boolean
        get() = !liveAtcFeedId.isNullOrBlank()

    val liveAtcUrl: String?
        get() = liveAtcFeedId?.takeIf { it.isNotBlank() }?.let {
            "https://www.liveatc.net/search/?icao=${icao.lowercase(Locale.US)}"
        }

    val displayNameWithCodes: String
        get() = displayNameWithCodes(UiLanguage.JA)

    fun displayName(lang: UiLanguage): String =
        if (lang == UiLanguage.EN) nameEn.ifBlank { nameJa } else nameJa.ifBlank { nameEn }

    fun displayNameWithCodes(lang: UiLanguage): String {
        val base = displayName(lang)
        val codeLabel = if (iata.isNotBlank() && iata != icao) "$iata / $icao" else icao
        return if (base.contains(icao)) base else "$base ($codeLabel)"
    }
}

@Serializable
data class AirportRunway(
    val airportIcao: String,
    val leIdent: String,
    val leLat: Double,
    val leLon: Double,
    val heIdent: String,
    val heLat: Double,
    val heLon: Double,
    val lengthFeet: Int,
    val widthFeet: Int = 150
) {
    val pairLabel: String
        get() = "$leIdent/$heIdent"
}

@Serializable
data class MetarWeather(
    val icao: String,
    val windDirDeg: Int?,
    val windSpeedKt: Int?,
    val tempCelsius: Int?,
    val qnhHpa: Int?,
    val rawMetar: String
)

enum class FlightPhase(val labelJa: String, val labelEn: String) {
    GROUND("地上走行中", "On Ground"),
    TAKEOFF_CLIMB("離陸・上昇中", "Climbing"),
    CRUISE("巡航中", "Cruising"),
    DESCENT_APPROACH("降下・進入中", "Descending"),
    FINAL_APPROACH("最終進入中", "Final Approach");

    fun label(lang: UiLanguage): String = if (lang == UiLanguage.EN) labelEn else labelJa
}

@Serializable
data class FlightState(
    val icao24: String,
    val callsign: String,
    val originCountry: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeFeet: Int,
    val groundSpeedKnots: Int,
    val headingDeg: Float,
    val verticalRateFpm: Int,
    val onGround: Boolean,
    val squawk: String? = null,
    val registration: String? = null,
    val aircraftType: String? = null,
    val aircraftDescription: String? = null,
    val registeredOwner: String? = null,
    val isMilitaryOrGovFlag: Boolean = false,
    val navTargetAltitudeFeet: Int? = null,
    val navTargetHeadingDeg: Float? = null,
    val navQnhHpa: Double? = null,
    val rollDeg: Float? = null,
    val trackRateDegPerSec: Float? = null,
    val magneticHeadingDeg: Float? = null,
    val trueNoseHeadingDeg: Float? = null,
    val trueAirspeedKnots: Int? = null,
    val indicatedAirspeedKnots: Int? = null,
    val originAirportIcao: String? = null,
    val destinationAirportIcao: String? = null,
    val lastContactSec: Long = 0L,
    val positionTimestampSec: Long = 0L,
    val recentWake: List<GeoPoint> = emptyList()
) {
    val displayCallsign: String
        get() = callsign.trim().ifEmpty { icao24.uppercase(Locale.US) }

    val flightPhase: FlightPhase
        get() = when {
            onGround || (altitudeFeet < 250 && kotlin.math.abs(verticalRateFpm) < 250 && groundSpeedKnots < 75) ->
                FlightPhase.GROUND
            verticalRateFpm >= 350 -> FlightPhase.TAKEOFF_CLIMB
            verticalRateFpm <= -350 && altitudeFeet < 4500 -> FlightPhase.FINAL_APPROACH
            verticalRateFpm <= -350 -> FlightPhase.DESCENT_APPROACH
            altitudeFeet < 4000 -> FlightPhase.DESCENT_APPROACH
            else -> FlightPhase.CRUISE
        }
}

/**
 * Airframe ownership, manufacturer, and full model metadata retrieved from zero-key public
 * Mode-S / registration databases (`ADSBdb` and `HexDB`).
 */
@Serializable
data class AircraftRegistryProfile(
    val icao24: String,
    val registration: String? = null,
    val icaoType: String? = null,
    val manufacturer: String? = null,
    val modelName: String? = null,
    val registeredOwner: String? = null,
    val isOwnerRedactedPrivate: Boolean = false,
    val countryNameEn: String? = null
)

enum class AtcSpeakerRole(val badgeLabelJa: String, val badgeLabelEn: String) {
    CONTROLLER("管制官 (ATC)", "Controller (ATC)"),
    PILOT("パイロット (航空機)", "Pilot (Aircraft)");

    fun badgeLabel(lang: UiLanguage, isHelicopter: Boolean = false): String = when (this) {
        CONTROLLER -> if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
        PILOT -> if (isHelicopter) {
            if (lang == UiLanguage.EN) "Pilot (Helicopter)" else "パイロット (ヘリコプター)"
        } else {
            if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
        }
    }
}

@Serializable
data class AtcTransmission(
    val id: String,
    val speakerRole: AtcSpeakerRole,
    val stationOrCallsign: String,
    val frequencyMhz: String,
    val englishText: String,
    val japaneseTranslation: String,
    val isSelectedAircraft: Boolean = true,
    val isHelicopterPilot: Boolean = false
)

@Serializable
data class AtcFacilityContext(
    val airport: AirportHub,
    val facilityName: String,
    val frequencyMhz: String,
    val distanceNm: Double,
    val isLiveAtcAvailable: Boolean,
    val liveAtcUrl: String?,
    val restrictionNoticeJa: String?
)

enum class ActiveRadioMode(val badgeLabelJa: String, val badgeLabelEn: String) {
    NONE("停止中", "Idle"),
    SIMULATED_ATC("再現ATC再生中 (アプリ内シミュレート音声)", "Simulated ATC Playing (In-App VHF Synth)"),
    LIVE_ATC_EXTERNAL("LiveATC実物配信 受信中", "LiveATC Real Stream Active"),
    LOCAL_SDR_STREAM("ローカルSDR無線 受信中", "Local SDR Stream Active");

    fun badgeLabel(lang: UiLanguage): String = if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
}

/**
 * User-configured experimental home LAN / VPN SDR receiver endpoints (e.g., Raspberry Pi or PC
 * running `readsb` / `dump1090` for 1090 MHz ADS-B JSON and/or `RTLSDR-Airband` Icecast audio).
 */
@Serializable
data class LocalSdrConfig(
    val enabled: Boolean = false,
    val adsbJsonUrl: String = "",
    val airbandStreamUrl: String = "",
    val airbandAirportIcao: String = ""
) {
    val normalizedAirportIcao: String
        get() = airbandAirportIcao.trim().uppercase(Locale.US)

    val hasActiveAdsbJson: Boolean
        get() = enabled && adsbJsonUrl.isNotBlank()

    val hasActiveAirbandStream: Boolean
        get() = enabled && airbandStreamUrl.isNotBlank()
}

enum class LocalSdrPlaybackStatus(val badgeLabelJa: String, val badgeLabelEn: String) {
    IDLE("待機中", "Standby"),
    CONNECTING("ローカルSDR無線に接続中...", "Connecting to local SDR stream..."),
    PLAYING("ローカルSDR無線 受信中", "Local SDR Radio Streaming"),
    PAUSED("停止中", "Stopped"),
    ERROR("ローカルSDR接続エラー (URL・同一Wi-Fiを確認)", "Local SDR unreachable (check URL / Wi-Fi)");

    fun badgeLabel(lang: UiLanguage): String = if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
}

/**
 * Active or standby playback state for the user's local SDR VHF airband audio stream.
 */
data class LocalSdrRadioSession(
    val streamUrl: String,
    val airportIcao: String,
    val airportDisplayName: String,
    val airportHub: AirportHub? = null,
    val status: LocalSdrPlaybackStatus = LocalSdrPlaybackStatus.IDLE,
    val errorDetail: String? = null
)

enum class LiveAtcPlaybackStatus(val badgeLabelJa: String, val badgeLabelEn: String) {
    IDLE("待機中", "Standby"),
    SCANNING_CHANNELS("担当管制チャンネルを自動選局中...", "Auto-selecting ATC sector feed..."),
    BUFFERING("ライブ無線ストリーム接続中...", "Connecting to live ATC stream..."),
    PLAYING("ライブ無線 再生中", "Live ATC Streaming"),
    PAUSED("一時停止中", "Paused"),
    VERIFICATION_REQUIRED("初回アクセス確認待ち", "One-time access check required"),
    NO_FEED_AT_AIRPORT("この空港の公開フィードなし", "No public feed at this airport"),
    ERROR("接続待機・プレーヤー画面で操作可", "Standby · Use inline player frame");

    fun badgeLabel(lang: UiLanguage): String = if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
}

data class LiveAtcChannelOption(
    val id: String,
    val title: String,
    val mount: String?,
    val playerUrl: String?,
    val domListenIndex: Int = -1,
    val isUp: Boolean = true,
    val listeners: Int = 0,
    val frequenciesSummary: String = "",
    val isRecommended: Boolean = false
)

data class LiveAtcMiniSession(
    val airportIcao: String,
    val airportDisplayName: String,
    val url: String,
    val recommendedChannelHintJa: String,
    val targetSectorRole: String = "TOWER",
    val playbackStatus: LiveAtcPlaybackStatus = LiveAtcPlaybackStatus.SCANNING_CHANNELS,
    val channels: List<LiveAtcChannelOption> = emptyList(),
    val activeChannelId: String? = null,
    val activeChannelTitle: String? = null,
    val isPausedByUser: Boolean = false,
    val showWebFrameDetails: Boolean = false,
    val isMinimized: Boolean = false,
    val reloadNonce: Int = 0,
    val airportHub: AirportHub? = null
)

enum class AiProvider(
    val displayLabel: String,
    val displayLabelEn: String,
    val keyPlaceholder: String,
    val keyHelpJa: String,
    val keyHelpEn: String
) {
    GEMINI(
        displayLabel = "Google Gemini (最新 Flash 自動選択 · 無料枠あり・推奨)",
        displayLabelEn = "Google Gemini (Auto-select latest Flash · Free Tier available · Recommended)",
        keyPlaceholder = "AIzaSy...",
        keyHelpJa = "Google AI Studio (aistudio.google.com) で無料発行できる API キー。利用可能な最新 Flash モデルを自動検出して音声認識と翻訳を行います。",
        keyHelpEn = "Free API key from Google AI Studio (aistudio.google.com). Automatically selects the fastest available Flash-Lite / Flash model for speech recognition & translation."
    ),
    OPENAI(
        displayLabel = "OpenAI (Whisper + GPT-4o-mini)",
        displayLabelEn = "OpenAI (Whisper + GPT-4o-mini)",
        keyPlaceholder = "sk-...",
        keyHelpJa = "OpenAI Platform (platform.openai.com) の API キー。Whisper 音声認識と GPT-4o-mini 対訳を使用します。",
        keyHelpEn = "API key from OpenAI Platform (platform.openai.com). Uses Whisper speech recognition with GPT-4o-mini aviation translation."
    ),
    GROQ(
        displayLabel = "Groq (Whisper Large v3 Turbo + Llama 3.3 · 高速)",
        displayLabelEn = "Groq (Whisper Large v3 Turbo + Llama 3.3 · Ultra-Fast)",
        keyPlaceholder = "gsk_...",
        keyHelpJa = "Groq Console (console.groq.com) の API キー。超高速 Whisper Large v3 Turbo を使用します。",
        keyHelpEn = "API key from Groq Console (console.groq.com). Uses ultra-low-latency Whisper Large v3 Turbo."
    );

    fun label(lang: UiLanguage): String = if (lang == UiLanguage.EN) displayLabelEn else displayLabel
    fun keyHelp(lang: UiLanguage): String = if (lang == UiLanguage.EN) keyHelpEn else keyHelpJa
}

enum class AiTargetLanguage(
    val displayLabel: String,
    val promptLanguageNameEn: String
) {
    JA("日本語 (Japanese)", "Japanese"),
    EN_PLAIN("English (Plain Aviation Explanation)", "plain everyday English"),
    KO("한국어 (Korean)", "Korean"),
    ZH_TW("繁體中文 (Traditional Chinese)", "Traditional Chinese"),
    ZH_CN("简体中文 (Simplified Chinese)", "Simplified Chinese"),
    ES("Español (Spanish)", "Spanish"),
    FR("Français (French)", "French"),
    DE("Deutsch (German)", "German")
}

enum class AiTranscriberState(val statusLabelJa: String, val statusLabelEn: String) {
    OFF("AI文字起こし OFF", "AI Transcription OFF"),
    LISTENING_SQUELCH("無線待機中 (交信が入ると自動認識)", "Monitoring Squelch (Auto-detects speech)"),
    CAPTURING_VOICE("交信音声を検出・録音中...", "Voice detected · Capturing..."),
    TRANSCRIBING_AI("AIで文字起こし・翻訳中...", "Transcribing & translating with AI..."),
    ERROR("APIまたは音声キャプチャ設定を確認してください", "Check API key or audio capture settings");

    fun statusLabel(lang: UiLanguage): String = if (lang == UiLanguage.EN) statusLabelEn else statusLabelJa
}

@Serializable
data class LiveAtcTranscriptEntry(
    val id: String,
    val timestampLabel: String,
    val speakerRole: AtcSpeakerRole,
    val matchedCallsign: String? = null,
    val matchedIcao24: String? = null,
    val englishText: String,
    val translatedText: String,
    val targetLanguageCode: String = "JA",
    val channelTitle: String = "",
    val airportIcao: String? = null,
    val isHelicopterPilot: Boolean = false
)

data class TranscriptThreadFilter(
    val anchorEntryId: String,
    val targetCallsign: String? = null,
    val targetIcao24: String? = null,
    val phoneticSignature: String? = null,
    val extractedCallsignDigits: String? = null,
    val extractedDisplayLabel: String? = null,
    val anchorSnapshot: LiveAtcTranscriptEntry
)

data class SpokenFlightHighlight(
    val icao24: String,
    val callsign: String,
    val transcriptSnippet: String,
    val triggeredAtMonoMs: Long
)

enum class RegionFilter(
    val labelJa: String,
    val labelEn: String,
    val centerLat: Double,
    val centerLon: Double,
    val defaultZoom: Float
) {
    WORLD("全世界", "World", 25.0, 15.0, 1.35f),
    EAST_ASIA("日本・東アジア", "East Asia", 35.5, 137.0, 4.2f),
    NORTH_AMERICA("北米", "North America", 39.0, -98.0, 3.2f),
    EUROPE("欧州", "Europe", 49.5, 9.5, 3.8f),
    ASIA_PACIFIC("東南アジア・豪州", "Asia-Pacific", -5.0, 122.0, 2.6f);

    fun label(lang: UiLanguage): String = if (lang == UiLanguage.EN) labelEn else labelJa
}

enum class FormFactorPosture(val badgeLabelJa: String, val badgeLabelEn: String) {
    PHONE_OR_FOLD_CLOSED("スマートフォン / Foldable閉", "Phone / Foldable Closed"),
    FOLDABLE_TABLETOP("Foldable テーブルトップ (半開・横ヒンジ)", "Foldable Tabletop (Half-Open · Horizontal Hinge)"),
    FOLDABLE_BOOK("Foldable ブック (半開・縦ヒンジ)", "Foldable Book (Half-Open · Vertical Hinge)"),
    FOLDABLE_OR_TABLET_DUAL("Foldable全開 / タブレット (2ペイン)", "Foldable Unfolded / Tablet (2 Panes)"),
    ANDROID_LAPTOP_DESKTOP("Android Laptop / デスクトップ (3ペイン)", "Android Laptop / Desktop (3 Panes)");

    fun badgeLabel(lang: UiLanguage): String = if (lang == UiLanguage.EN) badgeLabelEn else badgeLabelJa
}

enum class NavTab(val labelJa: String, val labelEn: String) {
    RADAR("レーダー", "Radar"),
    FLIGHTS("便一覧", "Flights"),
    RADIO("無線", "Radio");

    fun label(lang: UiLanguage): String = if (lang == UiLanguage.EN) labelEn else labelJa
}

enum class FlightCollectionViewMode {
    LIST,
    GRID
}

@Serializable
data class FlightRouteInfo(
    val callsign: String,
    val callsignIata: String? = null,
    val airlineNameEn: String? = null,
    val airlineIcao: String? = null,
    val airlineIata: String? = null,
    val origin: AirportHub?,
    val destination: AirportHub?,
    val isConfirmedSchedule: Boolean
)

@Serializable
data class FlightSessionSnapshot(
    val exportedAtEpochSec: Long = 0L,
    val selectedIcao24: String? = null,
    val selectedCallsign: String? = null,
    val traveledTrack: List<TrackPoint> = emptyList(),
    val plannedWaypoints: List<GeoPoint> = emptyList(),
    val transcripts: List<AtcTransmission> = emptyList()
)
