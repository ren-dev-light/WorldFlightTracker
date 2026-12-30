package com.ren.worldflighttracker.data

import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTargetLanguage
import com.ren.worldflighttracker.domain.model.AirportHub
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.FlightState
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Multi-provider (`Google Gemini`, `OpenAI`, `Groq`) BYOK radar-contextualized ATC speech
 * transcriber and multilingual translator.
 *
 * - Injects the live 85 NM ADS-B radar callsigns (`SWA2411="Southwest Two Four One One"`, etc.)
 *   into the system prompt so noisy VHF transmissions resolve directly to map aircraft.
 * - For **Gemini**, dynamically discovers active models via `/v1beta/models`, prioritizing
 *   `Flash-Lite` (`15–30 RPM` Free-Tier quota + minimal latency) with generation-appropriate
 *   `thinkingConfig` (`thinkingBudget: 0` for 2.5, `thinkingLevel: "MINIMAL"` for 3+/4+).
 */
class LiveAtcAiTranscriber(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    @Volatile
    private var activeGeminiKeyHash: Int = 0

    @Volatile
    private var cachedGeminiModelsForKeyHash: Pair<Int, List<String>>? = null

    @Volatile
    private var lastWorkingGeminiModelForKeyHash: Pair<Int, String>? = null

    @Volatile
    var lastUsedModelId: String? = null
        private set

    private val permanentlySkippedGeminiModels: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val modelsWithoutThinkingConfig: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val cooldownUntilEpochMs: ConcurrentHashMap<String, Long> = ConcurrentHashMap()

    data class NearbyCandidate(
        val icao24: String,
        val callsignCode: String,
        val spokenEnglish: String,
        val digitsOnly: String,
        val runwayHint: String? = null,
        val onGround: Boolean = false,
        val isHelicopter: Boolean = false
    )

    suspend fun transcribeUtterance(
        wavBytes: ByteArray,
        provider: AiProvider,
        apiKey: String,
        targetLanguage: AiTargetLanguage,
        airport: AirportHub?,
        channelTitle: String,
        nearbyFlights: List<FlightState>
    ): Result<List<LiveAtcTranscriptEntry>> = withContext(ioDispatcher) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("APIキーが未設定です"))
        }
        // Empty or RIFF-header-only WAV clip (<= 44 bytes): short-circuit cleanly without network call
        if (wavBytes.size <= 44) {
            return@withContext Result.success(emptyList())
        }

        // Match against ALL live ADS-B aircraft within 85 NM (no 24-aircraft truncation!) while passing
        // the top 40 prioritized active runway/approach/taxi aircraft in the LLM text prompt.
        val allRadarCandidates = AtcCallsignMatcher.buildNearbyCallsignCandidates(airport, nearbyFlights)
        val promptCandidates = allRadarCandidates.take(MAX_PROMPT_RADAR_CANDIDATES)
        val radarContextPrompt = AtcCallsignMatcher.buildRadarContextPrompt(airport, channelTitle, promptCandidates)
        val airportIcao = airport?.icao

        runCatching {
            when (provider) {
                AiProvider.GEMINI -> transcribeViaGemini(
                    wavBytes = wavBytes,
                    apiKey = apiKey,
                    targetLanguage = targetLanguage,
                    channelTitle = channelTitle,
                    radarContextPrompt = radarContextPrompt,
                    candidates = allRadarCandidates,
                    airportIcao = airportIcao
                )
                AiProvider.OPENAI -> transcribeViaOpenAiCompatible(
                    wavBytes = wavBytes,
                    apiKey = apiKey,
                    audioEndpoint = "https://api.openai.com/v1/audio/transcriptions",
                    whisperModel = "whisper-1",
                    chatEndpoint = "https://api.openai.com/v1/chat/completions",
                    chatModel = "gpt-4o-mini",
                    targetLanguage = targetLanguage,
                    channelTitle = channelTitle,
                    radarContextPrompt = radarContextPrompt,
                    candidates = allRadarCandidates,
                    airportIcao = airportIcao
                )
                AiProvider.GROQ -> transcribeViaOpenAiCompatible(
                    wavBytes = wavBytes,
                    apiKey = apiKey,
                    audioEndpoint = "https://api.groq.com/openai/v1/audio/transcriptions",
                    whisperModel = "whisper-large-v3-turbo",
                    chatEndpoint = "https://api.groq.com/openai/v1/chat/completions",
                    chatModel = "llama-3.3-70b-versatile",
                    targetLanguage = targetLanguage,
                    channelTitle = channelTitle,
                    radarContextPrompt = radarContextPrompt,
                    candidates = allRadarCandidates,
                    airportIcao = airportIcao
                )
            }
        }
    }

    private fun buildSystemJsonInstruction(
        targetLanguage: AiTargetLanguage,
        radarContextPrompt: String
    ): String = """
        You are an expert ICAO Aviation Air Traffic Control (ATC) VHF radio transcriber and translator.
        $radarContextPrompt

        Task:
        1. Real VHF aviation radio frequently contains background static hiss, compressed audio, rapid delivery, or clipped words.
           Always transcribe whatever English aviation words, numbers, clearances, runways, altitudes, or callsigns are audible (even brief acknowledgments like "Roger", "Wilco", or partial phrases).
           Return {"transmissions":[]} ONLY when the clip contains zero human voice at all (pure static hiss, tone, or dead silence).
        2. The audio may contain 1 to 4 consecutive radio transmissions separated by brief pauses; split EVERY distinct Controller or Pilot transmission into its own item in chronological order.
        3. Match a spoken aircraft callsign to the live radar callsigns list ONLY when BOTH the airline/telephony name AND the exact flight/tail number match (return exact ICAO code like "SWA2411" in "callsign"). If an airline + flight number is spoken (e.g. "Qantas 369" or "United 229") that is NOT in the nearby list, convert it to standard ICAO prefix + spoken digits (e.g. "QFA369", "UAL229") — NEVER substitute or merge a different flight number from the list (never turn "Qantas 369" into "QFA12" or "Qantas 12, 369")! If a direct Controller-Pilot reply within the same clip omits the callsign, inherit the other speaker's callsign.
        4. Runway numbers are strictly 01 through 36 (optionally L, R, or C). Numbers above 36 (e.g. "six two", "622") are flight/tail numbers or taxiways, NEVER runways. When Left / Right / Center sounds ambiguous under VHF static, cross-check against the airport's valid Runways list and any [on/at RWY ...] or [approaching RWY ...] GPS position hint for that exact flight.
        5. Law-enforcement, fire, EMS, and news helicopters often use tactical VHF voice callsigns such as "Copter <n>", "Helicopter <n>", "Sheriff <n>" (do NOT mishear "Sheriff" as "shift"), "Trooper <n>", "Air Support", "Medevac", "Helimed", "LifeFlight", "Mercy Air", or helicopter-only ATC clearances ("air taxi", "hover taxi", "departure from the ramp/pad at your own risk"). Transcribe those rotorcraft callsigns accurately.
        6. Provide a clear, natural aviation translation/explanation in ${targetLanguage.promptLanguageNameEn} in "translation".

        Respond ONLY with valid JSON matching this exact root object schema:
        {"transmissions":[{"role":"CONTROLLER" or "PILOT","callsign":"CODE_OR_EMPTY","english":"...","translation":"..."}]}
    """.trimIndent()

    private fun transcribeViaGemini(
        wavBytes: ByteArray,
        apiKey: String,
        targetLanguage: AiTargetLanguage,
        channelTitle: String,
        radarContextPrompt: String,
        candidates: List<NearbyCandidate>,
        airportIcao: String? = null
    ): List<LiveAtcTranscriptEntry> {
        val b64Audio = Base64.getEncoder().encodeToString(wavBytes)
        val prompt = buildSystemJsonInstruction(targetLanguage, radarContextPrompt)

        val keyHash = apiKey.hashCode()
        if (activeGeminiKeyHash != keyHash) {
            activeGeminiKeyHash = keyHash
            permanentlySkippedGeminiModels.clear()
            modelsWithoutThinkingConfig.clear()
            cooldownUntilEpochMs.clear()
        }

        val nowMs = System.currentTimeMillis()
        val discoveredModels = resolveActiveGeminiFlashModels(apiKey)
        val pinnedWorking = lastWorkingGeminiModelForKeyHash?.takeIf { it.first == keyHash }?.second
        val baseCandidates = (listOfNotNull(pinnedWorking) + discoveredModels).distinct()
        var orderedCandidates = baseCandidates.filterNot { it in permanentlySkippedGeminiModels }
        if (orderedCandidates.isEmpty()) {
            permanentlySkippedGeminiModels.clear()
            orderedCandidates = baseCandidates
        }

        val readyModels = orderedCandidates.filter { m ->
            val until = cooldownUntilEpochMs[m] ?: 0L
            until <= nowMs
        }.ifEmpty { orderedCandidates }

        var lastErr: Exception? = null
        var networkCallsAttempted = 0
        for (model in readyModels) {
            if (networkCallsAttempted >= 2 && lastErr != null) break
            networkCallsAttempted++
            val useThinkingCfg = model !in modelsWithoutThinkingConfig
            val perCallReadTimeoutMs = if (model.contains("lite", ignoreCase = true)) 16_000 else 23_000
            val payload = buildGeminiGeneratePayload(
                prompt = prompt,
                b64Audio = b64Audio,
                modelId = model,
                includeThinkingConfig = useThinkingCfg
            )
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val rawResp = try {
                    AiHttpTransport.postJsonHttps(
                        urlStr = url,
                        jsonBody = payload,
                        headers = mapOf("x-goog-api-key" to apiKey),
                        connectTimeoutMs = 8_000,
                        readTimeoutMs = perCallReadTimeoutMs
                    )
                } catch (firstErr: Exception) {
                    val msg = firstErr.message.orEmpty()
                    if (useThinkingCfg && msg.contains("HTTP 400") && msg.contains("thinking", ignoreCase = true)) {
                        modelsWithoutThinkingConfig.add(model)
                        val fallbackPayload = buildGeminiGeneratePayload(
                            prompt = prompt,
                            b64Audio = b64Audio,
                            modelId = model,
                            includeThinkingConfig = false
                        )
                        AiHttpTransport.postJsonHttps(
                            urlStr = url,
                            jsonBody = fallbackPayload,
                            headers = mapOf("x-goog-api-key" to apiKey),
                            connectTimeoutMs = 8_000,
                            readTimeoutMs = perCallReadTimeoutMs
                        )
                    } else {
                        throw firstErr
                    }
                }
                lastWorkingGeminiModelForKeyHash = keyHash to model
                lastUsedModelId = model
                cooldownUntilEpochMs.remove(model)

                val root = lenientJson.parseToJsonElement(rawResp).jsonObject
                val parts = root["candidates"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                val answerPart = parts?.lastOrNull { elem ->
                    val obj = elem as? JsonObject ?: return@lastOrNull false
                    obj["thought"]?.jsonPrimitive?.booleanOrNull != true &&
                        obj["text"]?.jsonPrimitive?.contentOrNull != null
                }
                val textContent = answerPart?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
                return parseStructuredTransmissionsJson(
                    rawJson = textContent,
                    targetLanguage = targetLanguage,
                    channelTitle = channelTitle,
                    candidates = candidates,
                    airportIcao = airportIcao
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message.orEmpty()
                lastErr = IllegalStateException("[$model] $errMsg", e)
                if (lastWorkingGeminiModelForKeyHash?.second == model) {
                    lastWorkingGeminiModelForKeyHash = null
                }
                if (errMsg.contains("HTTP 401") || errMsg.contains("HTTP 403")) {
                    throw lastErr
                }
                if (errMsg.contains("HTTP 404") ||
                    errMsg.contains("no longer available", ignoreCase = true) ||
                    errMsg.contains("not found", ignoreCase = true)
                ) {
                    permanentlySkippedGeminiModels.add(model)
                    networkCallsAttempted = (networkCallsAttempted - 1).coerceAtLeast(0)
                } else {
                    // Use a crisp 30s cooldown so ultra-fast Flash-Lite recovers promptly after per-minute RPM windows roll over
                    cooldownUntilEpochMs[model] = System.currentTimeMillis() + 30_000L
                    if (errMsg.contains("HTTP 429")) {
                        networkCallsAttempted = (networkCallsAttempted - 1).coerceAtLeast(0)
                    }
                }
            }
        }
        throw lastErr ?: IllegalStateException("Gemini API request failed")
    }

    private fun resolveActiveGeminiFlashModels(apiKey: String): List<String> {
        val keyHash = apiKey.hashCode()
        cachedGeminiModelsForKeyHash?.let { (cachedHash, cachedList) ->
            if (cachedHash == keyHash && cachedList.isNotEmpty()) return cachedList
        }

        val fallbackActiveModels = listOf(
            "gemini-2.5-flash-lite",
            "gemini-flash-lite-latest",
            "gemini-2.5-flash",
            "gemini-3-flash-preview",
            "gemini-flash-latest"
        )

        val discovered = runCatching {
            val raw = AiHttpTransport.getHttps(
                urlStr = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100",
                headers = mapOf("x-goog-api-key" to apiKey)
            )
            val root = lenientJson.parseToJsonElement(raw).jsonObject
            val arr = root["models"]?.jsonArray ?: return@runCatching emptyList()
            val candidateIds = ArrayList<String>()
            for (elem in arr) {
                val obj = elem.jsonObject
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/").orEmpty()
                val methods = obj["supportedGenerationMethods"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
                if (name.isNotEmpty() && "generateContent" in methods) {
                    candidateIds.add(name)
                }
            }
            rankDiscoveredGeminiFlashModels(candidateIds)
        }.getOrDefault(emptyList())

        return if (discovered.isNotEmpty()) {
            val merged = (discovered + fallbackActiveModels).distinct()
            cachedGeminiModelsForKeyHash = keyHash to merged
            merged
        } else {
            fallbackActiveModels
        }
    }

    private fun transcribeViaOpenAiCompatible(
        wavBytes: ByteArray,
        apiKey: String,
        audioEndpoint: String,
        whisperModel: String,
        chatEndpoint: String,
        chatModel: String,
        targetLanguage: AiTargetLanguage,
        channelTitle: String,
        radarContextPrompt: String,
        candidates: List<NearbyCandidate>,
        airportIcao: String? = null
    ): List<LiveAtcTranscriptEntry> {
        val whisperHint = "Air Traffic Control VHF radio. Callsigns: " +
            candidates.take(15).joinToString(", ") { "${it.spokenEnglish} (${it.callsignCode})" }
        val whisperJson = AiHttpTransport.postMultipartAudioHttps(
            urlStr = audioEndpoint,
            bearerKey = apiKey,
            model = whisperModel,
            promptHint = whisperHint,
            wavBytes = wavBytes
        )
        val rawEnglish = runCatching {
            lenientJson.parseToJsonElement(whisperJson).jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        }.getOrDefault("")

        if (rawEnglish.length < 3 || isHallucinatedSilencePhrase(rawEnglish)) {
            return emptyList()
        }

        val chatBody = buildJsonObject {
            put("model", chatModel)
            put("temperature", 0.1)
            put("response_format", buildJsonObject { put("type", "json_object") })
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", buildSystemJsonInstruction(targetLanguage, radarContextPrompt))
                        }
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", "Raw Whisper ATC transcript:\n$rawEnglish")
                        }
                    )
                }
            )
        }.toString()

        val chatResp = AiHttpTransport.postJsonHttps(
            urlStr = chatEndpoint,
            jsonBody = chatBody,
            headers = mapOf("Authorization" to "Bearer $apiKey")
        )
        val contentJson = lenientJson.parseToJsonElement(chatResp).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()?.jsonObject?.get("message")
            ?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()

        return parseStructuredTransmissionsJson(
            rawJson = contentJson,
            targetLanguage = targetLanguage,
            channelTitle = channelTitle,
            candidates = candidates,
            airportIcao = airportIcao
        )
    }

    internal fun parseStructuredTransmissionsJson(
        rawJson: String,
        targetLanguage: AiTargetLanguage,
        channelTitle: String,
        candidates: List<NearbyCandidate>,
        airportIcao: String? = null
    ): List<LiveAtcTranscriptEntry> {
        val cleaned = AiHttpTransport.extractBalancedJsonPayload(rawJson)
        if (cleaned.isEmpty()) return emptyList()

        val rootElement = runCatching { lenientJson.parseToJsonElement(cleaned) }.getOrNull()
            ?: return emptyList()

        val arr: List<JsonObject> = when (rootElement) {
            is JsonArray -> rootElement.mapNotNull { it as? JsonObject }
            is JsonObject -> {
                val listField = (rootElement["transmissions"]
                    ?: rootElement["items"]
                    ?: rootElement["messages"]
                    ?: rootElement["results"]
                    ?: rootElement["data"]) as? JsonArray
                if (listField != null) {
                    listField.mapNotNull { it as? JsonObject }
                } else if (
                    rootElement["english"] != null ||
                    rootElement["transcript"] != null ||
                    rootElement["text"] != null ||
                    rootElement["transcription"] != null
                ) {
                    listOf(rootElement)
                } else {
                    emptyList()
                }
            }
            else -> emptyList()
        }
        if (arr.isEmpty()) return emptyList()

        val nowLabel = LocalTime.now().format(timeFmt)
        val entries = ArrayList<LiveAtcTranscriptEntry>(arr.size)
        for (obj in arr) {
            val english = ((obj["english"]
                ?: obj["transcript"]
                ?: obj["text"]
                ?: obj["transcription"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (english.length < 2 || isHallucinatedSilencePhrase(english)) continue
            val translation = ((obj["translation"]
                ?: obj["translated"]
                ?: obj["japanese"]
                ?: obj["ja"]
                ?: obj["explanation"]) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                .ifEmpty { english }
            val roleStr = ((obj["role"] ?: obj["speaker"]) as? JsonPrimitive)
                ?.contentOrNull?.trim()?.uppercase(Locale.US).orEmpty()
            val role = if (roleStr.contains("PILOT") || roleStr.contains("AIRCRAFT")) {
                AtcSpeakerRole.PILOT
            } else {
                AtcSpeakerRole.CONTROLLER
            }
            val rawModelCallsign = (obj["callsign"] as? JsonPrimitive)
                ?.contentOrNull
                ?.trim()
                ?.uppercase(Locale.US)
                .orEmpty()
            val modelCallsign = rawModelCallsign.takeUnless { it in PLACEHOLDER_CALLSIGNS }.orEmpty()

            val matched = resolveSpeakingRadarAircraft(
                englishText = english,
                modelCallsign = modelCallsign,
                candidates = candidates
            )
            val resolvedCallsign = matched?.callsignCode
                ?: AtcCallsignMatcher.resolveFallbackDisplayCallsign(
                    englishText = english,
                    modelCallsign = modelCallsign,
                    candidates = candidates
                )
            val directIsHeli = AtcCallsignMatcher.isRotorcraftTransmission(
                englishText = english,
                matched = matched,
                resolvedCallsign = resolvedCallsign
            )
            val inheritedHeliFromBatchTurn = !directIsHeli &&
                matched == null &&
                resolvedCallsign == null &&
                entries.lastOrNull()?.let { prev ->
                    prev.speakerRole != role &&
                        prev.isHelicopterPilot &&
                        !LiveAtcConversationThreader.isPilotNewFacilityCallIn(english)
                } == true

            entries.add(
                LiveAtcTranscriptEntry(
                    id = UUID.randomUUID().toString(),
                    timestampLabel = nowLabel,
                    speakerRole = role,
                    matchedCallsign = resolvedCallsign,
                    matchedIcao24 = matched?.icao24,
                    englishText = english,
                    translatedText = translation,
                    targetLanguageCode = targetLanguage.name,
                    channelTitle = channelTitle,
                    airportIcao = airportIcao,
                    isHelicopterPilot = directIsHeli || inheritedHeliFromBatchTurn
                )
            )
        }
        return entries
    }

    companion object {
        internal const val MAX_PROMPT_RADAR_CANDIDATES = 40

        private val PLACEHOLDER_CALLSIGNS = setOf(
            "NULL", "NONE", "UNKNOWN", "N/A", "NA", "NIL", "CODE_OR_EMPTY",
            "EMPTY", "UNIDENTIFIED", "ATC", "TOWER", "GROUND", "APPROACH",
            "DEPARTURE", "CENTER", "CENTRE", "CONTROL"
        )

        private val SILENCE_HALLUCINATIONS = setOf(
            "thank you", "thanks for watching", "thanks for listening",
            "you", "...", "…", "[silence]", "[static]", "[blank_audio]",
            "[music]", "[inaudible]", "(silence)", "(static)"
        )

        private fun isHallucinatedSilencePhrase(text: String): Boolean {
            val normalized = text.lowercase(Locale.US)
                .trim()
                .trimEnd('.', '!', '?', ',', ';', ':')
                .trim()
            return normalized.isEmpty() || normalized in SILENCE_HALLUCINATIONS
        }

        fun resolveSpeakingRadarAircraft(
            englishText: String,
            modelCallsign: String,
            candidates: List<NearbyCandidate>
        ): NearbyCandidate? =
            AtcCallsignMatcher.resolveSpeakingRadarAircraft(englishText, modelCallsign, candidates)

        fun normalizeSpokenDigitsToNumbers(text: String): String =
            AtcCallsignMatcher.normalizeSpokenDigitsToNumbers(text)

        /**
         * Ranks active Gemini Flash multimodal models returned by `/v1beta/models`, prioritizing
         * `Flash-Lite` (`15–30 RPM` Free-Tier quota + minimal latency) ahead of standard `Flash`.
         */
        fun rankDiscoveredGeminiFlashModels(rawModelIds: List<String>): List<String> {
            val excludedSubstrings = listOf(
                "1.5-", "2.0-", "tts", "image", "imagen", "embedding", "aqa", "live",
                "native-audio", "thinking-exp", "robotics", "computer-use"
            )
            val eligible = rawModelIds.filter { id ->
                val lower = id.lowercase(Locale.US)
                lower.startsWith("gemini-") &&
                    lower.contains("flash") &&
                    excludedSubstrings.none { lower.contains(it) }
            }

            val versionRegex = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash$")
            val liteRegex = Regex("^gemini-(\\d+(?:\\.\\d+)?)-flash-lite$")

            fun score(id: String): Double {
                val lower = id.lowercase(Locale.US)
                liteRegex.matchEntire(lower)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ver ->
                    return 1100.0 + ver * 10.0
                }
                if (lower == "gemini-flash-lite-latest") return 1060.0
                val isPreview = lower.contains("preview") || lower.contains("exp")
                val isLite = lower.contains("lite")
                val anyVer = Regex("(\\d+(?:\\.\\d+)?)").find(lower)?.groupValues?.get(1)?.toDoubleOrNull() ?: 3.0
                if (isLite) {
                    return (if (isPreview) 1000.0 else 1040.0) + anyVer * 10.0
                }
                versionRegex.matchEntire(lower)?.groupValues?.get(1)?.toDoubleOrNull()?.let { ver ->
                    return 900.0 + ver * 10.0
                }
                if (lower == "gemini-flash-latest") return 850.0
                return (if (isPreview) 750.0 else 820.0) + anyVer * 10.0
            }

            return eligible.distinct().sortedByDescending { score(it) }
        }

        internal fun buildGeminiGeneratePayload(
            prompt: String,
            b64Audio: String,
            modelId: String,
            includeThinkingConfig: Boolean = true
        ): String {
            val lower = modelId.lowercase(Locale.US)
            return buildJsonObject {
                put(
                    "contents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put(
                                    "parts",
                                    buildJsonArray {
                                        add(buildJsonObject { put("text", prompt) })
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "inline_data",
                                                    buildJsonObject {
                                                        put("mime_type", "audio/wav")
                                                        put("data", b64Audio)
                                                    }
                                                )
                                            }
                                        )
                                    }
                                )
                            }
                        )
                    }
                )
                put(
                    "generationConfig",
                    buildJsonObject {
                        put("temperature", 0.1)
                        put("maxOutputTokens", 768)
                        put("responseMimeType", "application/json")
                        if (includeThinkingConfig) {
                            when {
                                lower.startsWith("gemini-2.5") || lower == "gemini-flash-lite-latest" -> {
                                    put("thinkingConfig", buildJsonObject { put("thinkingBudget", 0) })
                                }
                                lower.startsWith("gemini-3") ||
                                    lower.startsWith("gemini-4") ||
                                    lower == "gemini-flash-latest" -> {
                                    put("thinkingConfig", buildJsonObject { put("thinkingLevel", "MINIMAL") })
                                }
                            }
                        }
                    }
                )
            }.toString()
        }
    }
}
