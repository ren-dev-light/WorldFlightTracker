package com.ren.worldflighttracker.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ren.worldflighttracker.domain.model.AtcSpeakerRole
import com.ren.worldflighttracker.domain.model.AtcTransmission
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.Random
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class AudioRouteOption(
    val id: Int,
    val label: String
)

interface AtcAudioEngine {
    val isSpeaking: StateFlow<Boolean>
    val currentTransmissionId: StateFlow<String?>
    val availableAudioRoutes: StateFlow<List<AudioRouteOption>>
    val selectedAudioRouteId: StateFlow<Int?>

    fun playSimulatedDialogue(transmissions: List<AtcTransmission>, loopSectorChatter: Boolean = false)
    fun stop()
    fun selectAudioRoute(deviceId: Int?)
    fun release()
}

object VhfRadioDsp {

    private class BiquadFilter(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        companion object {
            fun highPass(sampleRate: Int, cutoffHz: Double, q: Double = 0.707): BiquadFilter {
                val w0 = 2.0 * PI * cutoffHz / sampleRate.toDouble()
                val cosW0 = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                return BiquadFilter(
                    b0 = ((1.0 + cosW0) / 2.0) / a0,
                    b1 = (-(1.0 + cosW0)) / a0,
                    b2 = ((1.0 + cosW0) / 2.0) / a0,
                    a1 = (-2.0 * cosW0) / a0,
                    a2 = (1.0 - alpha) / a0
                )
            }

            fun lowPass(sampleRate: Int, cutoffHz: Double, q: Double = 0.85): BiquadFilter {
                val w0 = 2.0 * PI * cutoffHz.coerceAtMost(sampleRate * 0.45) / sampleRate.toDouble()
                val cosW0 = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                return BiquadFilter(
                    b0 = ((1.0 - cosW0) / 2.0) / a0,
                    b1 = (1.0 - cosW0) / a0,
                    b2 = ((1.0 - cosW0) / 2.0) / a0,
                    a1 = (-2.0 * cosW0) / a0,
                    a2 = (1.0 - alpha) / a0
                )
            }
        }
    }

    fun generatePttSquelchBurst(sampleRateHz: Int, durationMs: Int = 65): ShortArray {
        val safeRate = sampleRateHz.coerceAtLeast(8000)
        val safeDurationMs = durationMs.coerceAtLeast(10)
        val count = ((safeRate.toLong() * safeDurationMs.toLong()) / 1000L).toInt().coerceAtLeast(32)
        val rng = Random(4219L)
        val hp = BiquadFilter.highPass(safeRate, 450.0)
        val lp = BiquadFilter.lowPass(safeRate, 2700.0)
        val out = ShortArray(count)
        for (i in 0 until count) {
            val env = 1.0 - (i.toDouble() / count.toDouble()) * 0.65
            val clickTone = if (i < count / 5) sin(2.0 * PI * 1450.0 * i / safeRate) * 0.28 else 0.0
            val rawNoise = (rng.nextDouble() * 2.0 - 1.0) * 0.34 + clickTone
            val filtered = lp.process(hp.process(rawNoise)) * env
            out[i] = (filtered * 22000.0).coerceIn(-32767.0, 32767.0).toInt().toShort()
        }
        return out
    }

    /**
     * Parses a 16-bit signed PCM RIFF/WAVE payload into `(sampleRateHz, monoPcm16)`,
     * safely walking odd-sized metadata chunks (`LIST`/`JUNK`/`INFO`) using 2-byte RIFF word padding.
     */
    internal fun parseWavPcm16(bytes: ByteArray): Pair<Int, ShortArray>? {
        if (bytes.size < 44) return null
        val riffTag = String(bytes, 0, 4, Charsets.US_ASCII)
        val waveTag = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riffTag != "RIFF" || waveTag != "WAVE") return null

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var sampleRate = 16000
        var channels = 1
        var bitsPerSample = 16
        var audioFormat = 1
        var foundFmt = false
        var dataOffset = -1
        var dataSize = 0

        var offset = 12L
        while (offset + 8L <= bytes.size.toLong()) {
            val idx = offset.toInt()
            val chunkId = String(bytes, idx, 4, Charsets.US_ASCII)
            val rawLen = buf.getInt(idx + 4).toLong() and 0xFFFFFFFFL
            val payloadStart = offset + 8L
            if (chunkId == "fmt " && rawLen >= 16L && payloadStart + 16L <= bytes.size.toLong()) {
                val p = payloadStart.toInt()
                audioFormat = buf.getShort(p).toInt() and 0xFFFF
                channels = buf.getShort(p + 2).toInt().coerceIn(1, 2)
                sampleRate = buf.getInt(p + 4).coerceIn(8000, 48000)
                bitsPerSample = buf.getShort(p + 14).toInt() and 0xFFFF
                foundFmt = true
            } else if (chunkId == "data" && payloadStart <= bytes.size.toLong()) {
                dataOffset = payloadStart.toInt()
                dataSize = minOf(rawLen, bytes.size.toLong() - payloadStart).toInt()
                break
            }
            val paddedLen = rawLen + (rawLen and 1L)
            offset = payloadStart + paddedLen
        }

        if (!foundFmt || audioFormat != 1 || bitsPerSample != 16 || dataOffset < 0 || dataSize < 2 * channels) {
            return null
        }

        val totalShorts = dataSize / 2
        val monoCount = totalShorts / channels
        if (monoCount <= 0) return null
        val pcm = ShortArray(monoCount)
        for (i in 0 until monoCount) {
            val byteIdx = dataOffset + i * channels * 2
            if (channels == 1) {
                if (byteIdx + 1 < bytes.size) {
                    pcm[i] = buf.getShort(byteIdx)
                }
            } else if (byteIdx + 3 < bytes.size) {
                val left = buf.getShort(byteIdx).toInt()
                val right = buf.getShort(byteIdx + 2).toInt()
                pcm[i] = ((left + right) / 2).toShort()
            }
        }
        return sampleRate to pcm
    }

    fun applyVhfRadioEffect(
        inputPcm16: ShortArray,
        sampleRateHz: Int,
        staticLevel: Float = 0.018f,
        includePttSquelch: Boolean = true
    ): ShortArray {
        val safeRate = sampleRateHz.coerceAtLeast(8000)
        val hp = BiquadFilter.highPass(safeRate, 320.0, q = 0.78)
        val lp = BiquadFilter.lowPass(safeRate, 2850.0, q = 0.90)
        val rng = Random(7301L)

        val leadBurst = if (includePttSquelch) generatePttSquelchBurst(safeRate, 45) else ShortArray(0)
        val tailBurst = if (includePttSquelch) generatePttSquelchBurst(safeRate, 75) else ShortArray(0)
        val output = ShortArray(leadBurst.size + inputPcm16.size + tailBurst.size)

        leadBurst.copyInto(output, destinationOffset = 0)

        for (i in inputPcm16.indices) {
            val x = inputPcm16[i].toDouble() / 32768.0
            val band = lp.process(hp.process(x)) * 1.55
            // Subtle AM transceiver soft-clip compression
            val driven = band / (1.0 + kotlin.math.abs(band) * 0.55)
            val hiss = (rng.nextDouble() * 2.0 - 1.0) * staticLevel.toDouble()
            val mixed = (driven + hiss).coerceIn(-0.96, 0.96)
            output[leadBurst.size + i] = (mixed * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
        }

        tailBurst.copyInto(output, destinationOffset = leadBurst.size + inputPcm16.size)
        return output
    }
}

class NoOpAtcAudioEngine : AtcAudioEngine {
    override val isSpeaking = MutableStateFlow(false)
    override val currentTransmissionId = MutableStateFlow<String?>(null)
    override val availableAudioRoutes = MutableStateFlow(emptyList<AudioRouteOption>())
    override val selectedAudioRouteId = MutableStateFlow<Int?>(null)
    override fun playSimulatedDialogue(transmissions: List<AtcTransmission>, loopSectorChatter: Boolean) {}
    override fun stop() {}
    override fun selectAudioRoute(deviceId: Int?) {}
    override fun release() {}
}

class AndroidVhfAtcAudioEngine(context: Context) : AtcAudioEngine {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private val pendingSynthMap = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private var activePlaybackJob: Job? = null
    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    override val isSpeaking = MutableStateFlow(false)
    override val currentTransmissionId = MutableStateFlow<String?>(null)
    override val availableAudioRoutes = MutableStateFlow<List<AudioRouteOption>>(emptyList())
    override val selectedAudioRouteId = MutableStateFlow<Int?>(null)

    init {
        refreshAudioRoutes()
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val langRes = tts?.setLanguage(Locale.US)
                    ttsReady = langRes != TextToSpeech.LANG_MISSING_DATA &&
                        langRes != TextToSpeech.LANG_NOT_SUPPORTED
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let { pendingSynthMap.remove(it)?.complete(true) }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            utteranceId?.let { pendingSynthMap.remove(it)?.complete(false) }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            utteranceId?.let { pendingSynthMap.remove(it)?.complete(false) }
                        }
                    })
                }
            }
        }
    }

    private fun refreshAudioRoutes() {
        val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val mapped = devices.map { info ->
            val typeLabel = when (info.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "内蔵スピーカー"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有線ヘッドセット"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth (${info.productName})"
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USBオーディオ"
                else -> info.productName?.toString()?.takeIf { it.isNotBlank() } ?: "オーディオ出力"
            }
            AudioRouteOption(info.id, typeLabel)
        }.distinctBy { it.label }
        availableAudioRoutes.value = mapped
    }

    override fun selectAudioRoute(deviceId: Int?) {
        selectedAudioRouteId.value = deviceId
        val targetDevice = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.id == deviceId }
        activeAudioTrack?.setPreferredDevice(targetDevice)
    }

    override fun playSimulatedDialogue(transmissions: List<AtcTransmission>, loopSectorChatter: Boolean) {
        stop()
        if (transmissions.isEmpty()) return
        refreshAudioRoutes()

        activePlaybackJob = scope.launch {
            isSpeaking.value = true
            try {
                do {
                    for (turn in transmissions) {
                        if (!isActive) break
                        currentTransmissionId.value = turn.id
                        synthesizeAndPlayTurn(turn)
                        delay(420L)
                    }
                    if (loopSectorChatter && isActive) {
                        delay(2200L)
                    }
                } while (loopSectorChatter && isActive)
            } finally {
                currentTransmissionId.value = null
                isSpeaking.value = false
            }
        }
    }

    private suspend fun synthesizeAndPlayTurn(turn: AtcTransmission) {
        val engine = tts
        if (engine != null && ttsReady) {
            val wavFile = File(appContext.cacheDir, "atc_utt_${UUID.randomUUID()}.wav")
            try {
                if (turn.speakerRole == AtcSpeakerRole.CONTROLLER) {
                    engine.setPitch(0.93f)
                    engine.setSpeechRate(1.10f)
                } else {
                    engine.setPitch(1.07f)
                    engine.setSpeechRate(1.04f)
                }
                val uttId = "utt_${UUID.randomUUID()}"
                val deferred = CompletableDeferred<Boolean>()
                pendingSynthMap[uttId] = deferred
                val ok = try {
                    val res = engine.synthesizeToFile(turn.englishText, Bundle(), wavFile, uttId)
                    if (res == TextToSpeech.SUCCESS) {
                        withTimeoutOrNull(7000L) { deferred.await() } == true
                    } else {
                        false
                    }
                } finally {
                    pendingSynthMap.remove(uttId)
                }

                if (ok && wavFile.exists() && wavFile.length() > 64L) {
                    val parsed = VhfRadioDsp.parseWavPcm16(wavFile.readBytes())
                    if (parsed != null) {
                        val vhfPcm = VhfRadioDsp.applyVhfRadioEffect(
                            inputPcm16 = parsed.second,
                            sampleRateHz = parsed.first,
                            staticLevel = 0.016f,
                            includePttSquelch = true
                        )
                        playPcmSuspending(vhfPcm, parsed.first)
                        return
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
            } finally {
                runCatching { wavFile.delete() }
            }
        }

        // Fallback if offline TTS voice data is still initializing: play authentic VHF PTT squelch + pace subtitle
        val fallbackRate = 16000
        val burst = VhfRadioDsp.generatePttSquelchBurst(fallbackRate, 90)
        playPcmSuspending(burst, fallbackRate)
        delay((turn.englishText.length * 48L).coerceIn(1400L, 4200L))
    }

    private suspend fun playPcmSuspending(pcm: ShortArray, sampleRateHz: Int) {
        if (pcm.isEmpty()) return
        val safeRate = sampleRateHz.coerceIn(8000, 48000)
        val minBuf = AudioTrack.getMinBufferSize(
            safeRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            // Never allow synthesized Simulated ATC TTS to be captured into real-radio AI transcription
                            setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
                        }
                    }
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(safeRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, pcm.size * 2))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        activeAudioTrack = track
        try {
            selectedAudioRouteId.value?.let { routeId ->
                val dev = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    ?.firstOrNull { it.id == routeId }
                track.setPreferredDevice(dev)
            }
            track.write(pcm, 0, pcm.size)
            track.play()
            val durationMs = ((pcm.size.toLong() * 1000L) / safeRate.toLong()) + 60L
            delay(durationMs.coerceIn(50L, 45_000L))
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
            if (activeAudioTrack === track) {
                activeAudioTrack = null
            }
        }
    }

    override fun stop() {
        activePlaybackJob?.cancel()
        activePlaybackJob = null
        runCatching { tts?.stop() }
        runCatching { activeAudioTrack?.stop() }
        currentTransmissionId.value = null
        isSpeaking.value = false
    }

    override fun release() {
        stop()
        scope.cancel()
        runCatching { tts?.shutdown() }
    }
}
