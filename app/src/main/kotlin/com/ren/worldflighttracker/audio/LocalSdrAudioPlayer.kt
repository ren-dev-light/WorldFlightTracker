package com.ren.worldflighttracker.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import com.ren.worldflighttracker.data.LocalSdrAdsbClient
import com.ren.worldflighttracker.domain.model.LocalSdrPlaybackStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Abstraction for playing a user-configured local SDR VHF airband audio stream (e.g., an
 * `RTLSDR-Airband` Icecast MP3/OGG stream served by a Raspberry Pi or PC on home Wi-Fi/LAN).
 *
 * Audio produced by [AndroidLocalSdrAudioPlayer] uses `USAGE_MEDIA` + `ALLOW_CAPTURE_BY_ALL`
 * inside our app UID (`Process.myUid()`), so [LiveAtcAudioCaptureService] automatically segments
 * and feeds local airband speech directly into the real-time AI transcription & runway highlighter.
 */
interface LocalSdrAudioPlayer {
    val status: StateFlow<LocalSdrPlaybackStatus>
    val lastErrorDetail: StateFlow<String?>

    fun playStream(streamUrl: String)
    fun stop()
    fun release()
}

/**
 * Default no-op player used in JVM unit tests when not asserting audio streaming transitions.
 */
class NoOpLocalSdrAudioPlayer : LocalSdrAudioPlayer {
    private val _status = MutableStateFlow(LocalSdrPlaybackStatus.IDLE)
    override val status: StateFlow<LocalSdrPlaybackStatus> = _status.asStateFlow()

    private val _lastErrorDetail = MutableStateFlow<String?>(null)
    override val lastErrorDetail: StateFlow<String?> = _lastErrorDetail.asStateFlow()

    override fun playStream(streamUrl: String) {
        val clean = streamUrl.trim()
        if (!LocalSdrAdsbClient.isAllowedLocalSdrUrl(clean)) {
            _lastErrorDetail.value = "Invalid or blocked URL"
            _status.value = LocalSdrPlaybackStatus.ERROR
            return
        }
        _lastErrorDetail.value = null
        _status.value = LocalSdrPlaybackStatus.PLAYING
    }

    override fun stop() {
        _status.value = LocalSdrPlaybackStatus.IDLE
    }

    override fun release() {
        stop()
    }
}

/**
 * Production Android [MediaPlayer]-backed Icecast / HTTP audio stream player for local SDR receivers.
 */
class AndroidLocalSdrAudioPlayer : LocalSdrAudioPlayer {

    private val _status = MutableStateFlow(LocalSdrPlaybackStatus.IDLE)
    override val status: StateFlow<LocalSdrPlaybackStatus> = _status.asStateFlow()

    private val _lastErrorDetail = MutableStateFlow<String?>(null)
    override val lastErrorDetail: StateFlow<String?> = _lastErrorDetail.asStateFlow()

    private val playerLock = Any()
    private var activePlayer: MediaPlayer? = null
    private var sessionToken: Int = 0

    override fun playStream(streamUrl: String) {
        val cleanUrl = streamUrl.trim()
        if (!LocalSdrAdsbClient.isAllowedLocalSdrUrl(cleanUrl)) {
            stopInternal(resetToIdle = false)
            _lastErrorDetail.value = if (LocalSdrAdsbClient.usesBlockedCleartextNumericIp(cleanUrl)) {
                "Android security requires .local hostname (e.g. http://raspberrypi.local:8000/...) or https://"
            } else {
                "Invalid stream URL"
            }
            _status.value = LocalSdrPlaybackStatus.ERROR
            return
        }

        synchronized(playerLock) {
            releasePlayerLocked()
            val token = ++sessionToken
            _lastErrorDetail.value = null
            _status.value = LocalSdrPlaybackStatus.CONNECTING

            val mp = MediaPlayer()
            activePlayer = mp
            runCatching {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .apply {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                            }
                        }
                        .build()
                )
                mp.setOnPreparedListener { prepared ->
                    synchronized(playerLock) {
                        if (token != sessionToken || activePlayer !== prepared) return@setOnPreparedListener
                        runCatching {
                            prepared.start()
                            _status.value = LocalSdrPlaybackStatus.PLAYING
                        }.onFailure { err ->
                            _lastErrorDetail.value = err.message
                            _status.value = LocalSdrPlaybackStatus.ERROR
                        }
                    }
                }
                mp.setOnErrorListener { errored, what, extra ->
                    synchronized(playerLock) {
                        if (token == sessionToken && activePlayer === errored) {
                            releasePlayerLocked()
                            _lastErrorDetail.value = "Stream error ($what/$extra)"
                            _status.value = LocalSdrPlaybackStatus.ERROR
                        }
                    }
                    true
                }
                mp.setOnCompletionListener { completed ->
                    synchronized(playerLock) {
                        if (token == sessionToken && activePlayer === completed) {
                            releasePlayerLocked()
                            _status.value = LocalSdrPlaybackStatus.PAUSED
                        }
                    }
                }
                mp.setDataSource(cleanUrl)
                mp.prepareAsync()
            }.onFailure { err ->
                if (token == sessionToken) {
                    releasePlayerLocked()
                    _lastErrorDetail.value = err.message
                    _status.value = LocalSdrPlaybackStatus.ERROR
                }
            }
        }
    }

    override fun stop() {
        stopInternal(resetToIdle = true)
    }

    override fun release() {
        stopInternal(resetToIdle = true)
    }

    private fun stopInternal(resetToIdle: Boolean) {
        synchronized(playerLock) {
            sessionToken++
            releasePlayerLocked()
            if (resetToIdle) {
                _lastErrorDetail.value = null
                _status.value = LocalSdrPlaybackStatus.IDLE
            }
        }
    }

    private fun releasePlayerLocked() {
        val existing = activePlayer ?: return
        activePlayer = null
        runCatching {
            if (existing.isPlaying) {
                existing.stop()
            }
        }
        runCatching { existing.reset() }
        runCatching { existing.release() }
    }
}
