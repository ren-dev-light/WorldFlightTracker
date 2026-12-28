package com.ren.worldflighttracker.audio

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import androidx.core.app.NotificationCompat
import com.ren.worldflighttracker.R
import com.ren.worldflighttracker.data.VhfVoiceActivityDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * In-process event bus connecting [LiveAtcAudioCaptureService] (app-internal AudioPlaybackCapture)
 * to [com.ren.worldflighttracker.ui.FlightTrackerViewModel].
 */
object LiveAtcCaptureBus {
    private val _isCaptureRunning = MutableStateFlow(false)
    val isCaptureRunning: StateFlow<Boolean> = _isCaptureRunning.asStateFlow()

    private val _isSpeechDetected = MutableStateFlow(false)
    val isSpeechDetected: StateFlow<Boolean> = _isSpeechDetected.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _recordingElapsedSec = MutableStateFlow(0f)
    val recordingElapsedSec: StateFlow<Float> = _recordingElapsedSec.asStateFlow()

    private val _captureError = MutableStateFlow<String?>(null)
    val captureError: StateFlow<String?> = _captureError.asStateFlow()

    private val _diagnosticNote = MutableStateFlow<String?>(null)
    val diagnosticNote: StateFlow<String?> = _diagnosticNote.asStateFlow()

    private val _utterancePcm8kFlow = MutableSharedFlow<ShortArray>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val utterancePcm8kFlow: SharedFlow<ShortArray> = _utterancePcm8kFlow.asSharedFlow()

    private val _utteranceWavFlow = MutableSharedFlow<ByteArray>(
        replay = 0,
        extraBufferCapacity = 6,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val utteranceWavFlow: SharedFlow<ByteArray> = _utteranceWavFlow.asSharedFlow()

    internal fun updateRunning(running: Boolean) {
        _isCaptureRunning.value = running
        if (!running) {
            _isSpeechDetected.value = false
            _audioLevel.value = 0f
            _recordingElapsedSec.value = 0f
            _diagnosticNote.value = null
        }
    }

    internal fun updateVoiceLevel(inSpeech: Boolean, level: Float, elapsedSec: Float = 0f) {
        _isSpeechDetected.value = inSpeech
        _audioLevel.value = level
        _recordingElapsedSec.value = if (inSpeech) elapsedSec else 0f
    }

    internal fun reportError(msg: String?) {
        _captureError.value = msg
    }

    internal fun reportDiagnosticNote(note: String?) {
        _diagnosticNote.value = note
    }

    internal fun emitPcm8kUtterance(pcm8k: ShortArray) {
        _utterancePcm8kFlow.tryEmit(pcm8k)
    }

    internal fun emitWavUtterance(wavBytes: ByteArray) {
        _utteranceWavFlow.tryEmit(wavBytes)
    }
}

/**
 * Captures ONLY this app's own internal LiveATC WebView playback (`Process.myUid()`) via Android 10+
 * `AudioPlaybackCaptureConfiguration` (never opening the room microphone!), segments speech bursts
 * with [VhfVoiceActivityDetector], and emits 16 kHz Mono WAV clips for AI transcription.
 */
class LiveAtcAudioCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null
    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile
    private var audioRecord: AudioRecord? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            teardownCapture()
            stopSelf()
            return START_NOT_STICKY
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            LiveAtcCaptureBus.reportError("アプリ内音声キャプチャは Android 10 以降が必要です")
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            LiveAtcCaptureBus.reportError("音声キャプチャ許可がキャンセルされました")
            stopSelf()
            return START_NOT_STICKY
        }

        // Release any previous recorder/projection BEFORE entering foreground (never call stopForeground before getMediaProjection!)
        releaseRecorderAndProjection()

        ensureNotificationChannel()
        val notification = buildForegroundNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            LiveAtcCaptureBus.reportError("キャプチャサービス起動エラー: ${err.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        startInternalAudioCapture(resultCode, resultData)
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun startInternalAudioCapture(resultCode: Int, resultData: Intent) {
        LiveAtcCaptureBus.reportError(null)

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projectionResult = runCatching {
            projectionManager?.getMediaProjection(resultCode, resultData)
        }
        val projection = projectionResult.getOrNull()

        if (projection == null) {
            val detail = projectionResult.exceptionOrNull()?.message?.let { " ($it)" }.orEmpty()
            LiveAtcCaptureBus.reportError("MediaProjection の初期化に失敗しました$detail")
            teardownCapture()
            stopSelf()
            return
        }

        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                if (mediaProjection !== projection) return
                teardownCapture()
                stopSelf()
            }
        }
        projectionCallback = callback
        projection.registerCallback(
            callback,
            Handler(Looper.getMainLooper())
        )
        mediaProjection = projection

        // Match ALL internal audio streams produced by our own app UID (Process.myUid()), never opening room mic!
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUid(Process.myUid())
            .build()

        // Try 16 kHz mono directly first; fall back to 48 kHz native submix rate (3:1 downsampled to 16 kHz) if HAL prefers 48 kHz!
        var activeSampleRate = 16000
        var recorder = buildPlaybackCaptureRecorder(captureConfig, sampleRate = 16000)
        if (recorder == null) {
            activeSampleRate = 48000
            recorder = buildPlaybackCaptureRecorder(captureConfig, sampleRate = 48000)
        }

        if (recorder == null) {
            LiveAtcCaptureBus.reportError("アプリ内音声ストリームの初期化に失敗しました（共有ダイアログで「画面全体」を選ぶと解消する場合があります）")
            teardownCapture()
            stopSelf()
            return
        }

        val activeRec = recorder
        audioRecord = activeRec
        activeRec.startRecording()
        LiveAtcCaptureBus.updateRunning(true)

        captureJob = serviceScope.launch {
            val vadRate = 16000
            val vad = VhfVoiceActivityDetector(sampleRateHz = vadRate)
            val downsampleFactor = activeSampleRate / vadRate // 1 for 16kHz, 3 for 48kHz
            val readFrameSamples = (vadRate / 10) * downsampleFactor
            val rawReadBuf = ShortArray(readFrameSamples)
            val vadFrameBuf = ShortArray(vadRate / 10)

            try {
                while (isActive && activeRec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val readCount = activeRec.read(rawReadBuf, 0, readFrameSamples)
                    if (readCount < 0) {
                        if (isActive) {
                            LiveAtcCaptureBus.reportError("音声キャプチャストリームが中断されました (code=$readCount)")
                            stopSelf()
                        }
                        break
                    }
                    if (readCount > 0) {
                        val vadLen = if (downsampleFactor == 1) {
                            rawReadBuf.copyInto(vadFrameBuf, 0, 0, readCount)
                            readCount
                        } else {
                            val outCount = readCount / downsampleFactor
                            for (i in 0 until outCount) {
                                val base = i * downsampleFactor
                                val avg = (rawReadBuf[base].toInt() +
                                    rawReadBuf[base + 1].toInt() +
                                    rawReadBuf[base + 2].toInt()) / 3
                                vadFrameBuf[i] = avg.toShort()
                            }
                            outCount
                        }
                        if (vadLen > 0) {
                            val (level, completedPcm) = vad.processFrame(vadFrameBuf, vadLen)
                            if (completedPcm != null) {
                                // Equalize loudness per individual speaker first (distant pilot vs local tower),
                                // then decimate 16 kHz -> 8 kHz (50% smaller upload, full 0..4 kHz aviation VHF band!)
                                val normalized16k = VhfVoiceActivityDetector.normalizePcm16AutoGain(
                                    pcm16 = completedPcm,
                                    sampleRateHz = vadRate
                                )
                                val compact8k = VhfVoiceActivityDetector.downsample16kTo8k(normalized16k)
                                LiveAtcCaptureBus.emitPcm8kUtterance(compact8k)
                            } else {
                                vad.lastDroppedBurstDurationSec?.let { durSec ->
                                    LiveAtcCaptureBus.reportDiagnosticNote(
                                        "短いスケルチ音 (${String.format(java.util.Locale.US, "%.1f", durSec)}秒) をノイズ除外 · 交信待機中"
                                    )
                                }
                            }
                            LiveAtcCaptureBus.updateVoiceLevel(
                                inSpeech = vad.isCurrentlyInSpeech,
                                level = level,
                                elapsedSec = vad.currentRecordingDurationSec
                            )
                        }
                    }
                }
            } finally {
                runCatching {
                    if (activeRec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        activeRec.stop()
                    }
                    activeRec.release()
                }
                if (audioRecord === activeRec) {
                    audioRecord = null
                    LiveAtcCaptureBus.updateRunning(false)
                } else if (audioRecord == null) {
                    LiveAtcCaptureBus.updateRunning(false)
                }
            }
        }
    }

    @SuppressLint("MissingPermission", "NewApi")
    private fun buildPlaybackCaptureRecorder(
        captureConfig: AudioPlaybackCaptureConfiguration,
        sampleRate: Int
    ): AudioRecord? {
        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate / 5 * 2)

        val rec = runCatching {
            AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBufBytes * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        }.getOrNull()

        return if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
            rec
        } else {
            runCatching { rec?.release() }
            null
        }
    }

    private fun releaseRecorderAndProjection() {
        val jobToCancel = captureJob
        captureJob = null
        val rec = audioRecord
        audioRecord = null
        jobToCancel?.cancel()
        runCatching {
            if (rec != null) {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                // If captureJob was never started, release immediately; otherwise captureJob's finally releases activeRec safely.
                if (jobToCancel == null) {
                    rec.release()
                }
            }
        }
        val oldProjection = mediaProjection
        val oldCallback = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (oldProjection != null && oldCallback != null) {
            runCatching { oldProjection.unregisterCallback(oldCallback) }
        }
        runCatching { oldProjection?.stop() }
        LiveAtcCaptureBus.updateRunning(false)
    }

    private fun teardownCapture() {
        releaseRecorderAndProjection()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() {
        teardownCapture()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LiveATC アプリ内音声AI文字起こし",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "再生中のLiveATCアプリ内音声のみをAI文字起こし用に取得します（マイク不使用）"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("WorldFlightTracker · AI文字起こし稼働中")
            .setContentText("アプリ内の LiveATC 無線音声をリアルタイム文字起こし・翻訳しています（マイク不使用）")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wft_liveatc_capture_channel"
        private const val NOTIFICATION_ID = 4109
        const val ACTION_START = "com.ren.worldflighttracker.action.START_LIVEATC_CAPTURE"
        const val ACTION_STOP = "com.ren.worldflighttracker.action.STOP_LIVEATC_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_RESULT_DATA = "extra_projection_result_data"

        fun startCapture(context: Context, resultCode: Int, resultData: Intent?) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                LiveAtcCaptureBus.reportError("アプリ内音声キャプチャは Android 10 以降が必要です")
                return
            }
            if (resultCode != Activity.RESULT_OK || resultData == null) {
                LiveAtcCaptureBus.reportError("音声キャプチャ許可がキャンセルされました")
                return
            }
            val intent = Intent(context, LiveAtcAudioCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopCapture(context: Context) {
            val intent = Intent(context, LiveAtcAudioCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
