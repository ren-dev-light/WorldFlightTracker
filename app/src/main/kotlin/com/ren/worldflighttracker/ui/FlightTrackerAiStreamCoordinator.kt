package com.ren.worldflighttracker.ui

import com.ren.worldflighttracker.data.AiSettingsStore
import com.ren.worldflighttracker.data.LiveAtcAiTranscriber
import com.ren.worldflighttracker.data.VhfVoiceActivityDetector
import com.ren.worldflighttracker.data.WorldAirportCatalog
import com.ren.worldflighttracker.domain.model.ActiveRadioMode
import com.ren.worldflighttracker.domain.model.AiProvider
import com.ren.worldflighttracker.domain.model.AiTranscriberState
import com.ren.worldflighttracker.domain.model.LiveAtcTranscriptEntry
import com.ren.worldflighttracker.domain.model.UiLanguage
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Single-flight smart-coalescing 8 kHz audio stream coordinator for LiveATC AI transcription.
 *
 * - Buffers continuous VHF utterances up to a 12-second live-edge cap while an HTTP transcription
 *   call is in flight.
 * - Coalesces waiting clips into a single compact micro-batch WAV (up to 9.0s with 120 ms silence
 *   separators) and paces request starts at `>= 3.6s` (~16.5 RPM max) so busy approach feeds never
 *   trigger Free-Tier `HTTP 429` or concurrent TLS upload timeouts.
 */
internal class FlightTrackerAiStreamCoordinator(
    private val scope: CoroutineScope,
    private val aiSettingsStore: AiSettingsStore,
    private val aiTranscriber: LiveAtcAiTranscriber,
    private val monoClockMs: () -> Long,
    private val readState: () -> FlightTrackerUiState,
    private val updateState: ((FlightTrackerUiState) -> FlightTrackerUiState) -> Unit,
    private val resolveTranscriberState: () -> AiTranscriberState,
    private val onEntriesTranscribed: (List<LiveAtcTranscriptEntry>) -> Unit
) {
    private val inFlightAiCounter = AtomicInteger(0)
    private val sessionGeneration = AtomicInteger(0)
    private val pendingPcm8kQueue = ArrayDeque<ShortArray>()
    private val pendingQueueLock = Any()
    private var coalescingWorkerJob: Job? = null
    @Volatile
    private var lastAiDispatchMonoMs: Long = 0L

    val inFlightCount: Int
        get() = inFlightAiCounter.get()

    fun totalActiveAndQueuedClips(): Int {
        val queued = synchronized(pendingQueueLock) { pendingPcm8kQueue.size }
        return inFlightAiCounter.get() + queued
    }

    fun cancelAndResetQueue() {
        sessionGeneration.incrementAndGet()
        coalescingWorkerJob?.cancel()
        coalescingWorkerJob = null
        synchronized(pendingQueueLock) {
            pendingPcm8kQueue.clear()
        }
        inFlightAiCounter.set(0)
        updateState { prev ->
            prev.copy(
                aiInFlightCount = 0,
                aiTranscriberState = resolveTranscriberState()
            )
        }
    }

    companion object {
        /** At most 2 clips waiting behind 1 active request -> total queue badge strictly `<= 3`. */
        internal const val MAX_QUEUED_CLIPS = 2
        /** Cap waiting audio backlog at 6.0s (8 kHz) so busy feeds stay near real-time without stale lag. */
        internal const val MAX_QUEUED_SAMPLES_8K = 8000 * 6
        /** Coalesce up to 5.0s per request so standard Flash fallback models finish well within timeout. */
        internal const val MAX_COALESCED_SAMPLES_8K = 8000 * 5
        /** Minimum start-to-start pacing (3.2s -> ~18.7 RPM max across multi-model Flash-Lite pool). */
        internal const val MIN_DISPATCH_INTERVAL_MS = 3_200L
    }

    fun enqueueAndDrainPcm8k(pcm8k: ShortArray) {
        var droppedOldest = false
        synchronized(pendingQueueLock) {
            pendingPcm8kQueue.addLast(pcm8k)
            while (pendingPcm8kQueue.size > MAX_QUEUED_CLIPS ||
                (pendingPcm8kQueue.size > 1 && pendingPcm8kQueue.sumOf { it.size } > MAX_QUEUED_SAMPLES_8K)
            ) {
                pendingPcm8kQueue.removeFirst()
                droppedOldest = true
            }
        }
        updateState { prev ->
            prev.copy(
                aiInFlightCount = totalActiveAndQueuedClips(),
                aiTranscriberState = resolveTranscriberState(),
                aiLastActivityNote = if (droppedOldest) {
                    tr(
                        prev.uiLanguage,
                        "連続交信が集中したため古い待機分を整理し、最新の交信を優先変換中...",
                        "Prioritizing latest radio calls (trimmed older backlog during heavy chatter)..."
                    )
                } else {
                    prev.aiLastActivityNote
                }
            )
        }
        if (coalescingWorkerJob?.isActive != true) {
            coalescingWorkerJob = scope.launch {
                drainCoalescedQueue()
            }
        }
    }

    private suspend fun drainCoalescedQueue() {
        while (true) {
            val hasPending = synchronized(pendingQueueLock) { pendingPcm8kQueue.isNotEmpty() }
            if (!hasPending) break

            val sinceLastMs = monoClockMs() - lastAiDispatchMonoMs
            if (lastAiDispatchMonoMs > 0L && sinceLastMs in 0L until MIN_DISPATCH_INTERVAL_MS) {
                delay(MIN_DISPATCH_INTERVAL_MS - sinceLastMs)
            }

            val popped = synchronized(pendingQueueLock) {
                VhfVoiceActivityDetector.popAndCoalesceClips(
                    queue = pendingPcm8kQueue,
                    maxTotalSamples = MAX_COALESCED_SAMPLES_8K,
                    gapSamples = 960
                )
            } ?: break

            val (mergedPcm8k, mergedCount) = popped
            val wav8k = VhfVoiceActivityDetector.encodePcm16MonoToWav(
                pcm16 = mergedPcm8k,
                sampleRateHz = 8000,
                normalizeAutoGain = false
            )
            lastAiDispatchMonoMs = monoClockMs()
            processCoalescedWav(
                wavBytes = wav8k,
                clipSec = mergedPcm8k.size / 8000.0,
                mergedClipCount = mergedCount
            )
        }
    }

    suspend fun processCoalescedWav(
        wavBytes: ByteArray,
        clipSec: Double,
        mergedClipCount: Int
    ) {
        val genAtStart = sessionGeneration.get()
        val snap = readState()
        val provider = snap.aiConfig.provider
        val apiKey = aiSettingsStore.getApiKey(provider)
        if (apiKey.isBlank()) {
            updateState {
                it.copy(
                    aiTranscriberError = tr(
                        it.uiLanguage,
                        "${provider.name} の APIキーを設定してください",
                        "Please configure your ${provider.name} API key"
                    ),
                    aiTranscriberState = AiTranscriberState.ERROR
                )
            }
            return
        }

        val clipLabel = String.format(Locale.US, "%.1f", clipSec)
        val batchDescJa = if (mergedClipCount > 1) "${mergedClipCount}交信結合・${clipLabel}秒" else "${clipLabel}秒"
        val batchDescEn = if (mergedClipCount > 1) "${mergedClipCount} calls · ${clipLabel}s" else "${clipLabel}s"
        inFlightAiCounter.incrementAndGet()

        updateState {
            val bDesc = if (it.uiLanguage == UiLanguage.EN) batchDescEn else batchDescJa
            it.copy(
                aiInFlightCount = totalActiveAndQueuedClips(),
                aiTranscriberState = resolveTranscriberState(),
                aiTranscriberError = null,
                aiLastActivityNote = tr(
                    it.uiLanguage,
                    "交信音声 ($bDesc) を ${provider.name} で高速変換中...",
                    "Transcribing radio audio ($bDesc) with ${provider.name}..."
                )
            )
        }

        val localSess = snap.localSdrSession
        val isLocalSdrActive = snap.activeRadioMode == ActiveRadioMode.LOCAL_SDR_STREAM && localSess != null
        val activeAirport = if (isLocalSdrActive) {
            localSess.airportHub
                ?: localSess.airportIcao.takeIf { it.isNotBlank() }?.let { WorldAirportCatalog.findByIcao(it) }
                ?: snap.facilityContext?.airport
        } else {
            snap.liveAtcSession?.airportHub
                ?: snap.liveAtcSession?.airportIcao?.let { WorldAirportCatalog.findByIcao(it) }
                ?: snap.facilityContext?.airport
        }
        val channelTitle = if (isLocalSdrActive) {
            val localIcao = localSess.airportIcao.takeIf { it.isNotBlank() }
            if (localIcao != null) "$localIcao Local SDR" else "Local SDR"
        } else {
            snap.liveAtcSession?.activeChannelTitle
                ?: snap.liveAtcSession?.airportIcao
                ?: snap.facilityContext?.facilityName.orEmpty()
        }

        val requestStartMono = monoClockMs()
        val result = try {
            aiTranscriber.transcribeUtterance(
                wavBytes = wavBytes,
                provider = provider,
                apiKey = apiKey,
                targetLanguage = snap.aiConfig.targetLanguage,
                airport = activeAirport,
                channelTitle = channelTitle,
                nearbyFlights = readState().allFlights
            )
        } finally {
            inFlightAiCounter.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
            updateState { prev ->
                prev.copy(
                    aiInFlightCount = totalActiveAndQueuedClips(),
                    aiTranscriberState = resolveTranscriberState()
                )
            }
        }

        if (sessionGeneration.get() != genAtStart) return

        val elapsedSec = ((monoClockMs() - requestStartMono).coerceAtLeast(0L)) / 1000.0
        val elapsedLabel = String.format(Locale.US, "%.1f", elapsedSec)
        val modelTag = if (provider == AiProvider.GEMINI) {
            aiTranscriber.lastUsedModelId?.let { " ($it)" }.orEmpty()
        } else {
            ""
        }

        result.fold(
            onSuccess = { entries ->
                onEntriesTranscribed(entries)
                updateState { prev ->
                    val bDesc = if (prev.uiLanguage == UiLanguage.EN) batchDescEn else batchDescJa
                    val note = if (entries.isNotEmpty()) {
                        tr(
                            prev.uiLanguage,
                            "最新変換 ${entries.last().timestampLabel}$modelTag · 音声 $bDesc → ${elapsedLabel}秒で完了",
                            "Last updated ${entries.last().timestampLabel}$modelTag · Audio $bDesc → done in ${elapsedLabel}s"
                        )
                    } else {
                        tr(
                            prev.uiLanguage,
                            "直前の音声 ($bDesc) は無線雑音のみのためスキップ (${elapsedLabel}秒)",
                            "Skipped static-only burst ($bDesc) in ${elapsedLabel}s"
                        )
                    }
                    prev.copy(
                        aiTranscriberError = null,
                        aiTranscriberState = resolveTranscriberState(),
                        aiLastActivityNote = note
                    )
                }
            },
            onFailure = { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
                updateState { prev ->
                    val friendlyErr = FlightFilterAndSnapshotCodec.formatFriendlyAiError(
                        err.message.orEmpty(),
                        prev.uiLanguage
                    )
                    prev.copy(
                        aiTranscriberError = friendlyErr,
                        aiLastActivityNote = null,
                        aiTranscriberState = resolveTranscriberState()
                    )
                }
            }
        )
    }
}
