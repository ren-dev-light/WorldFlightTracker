package com.ren.worldflighttracker.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Adaptive Aviation VHF Squelch Voice Activity Detector & Audio Preprocessor (16 kHz 16-bit Mono PCM).
 *
 * Key signal-processing stages:
 * 1. **Rolling 20th-Percentile Ambient Floor (`rollingAmbientRms`)**: Tracks background VHF static
 *    hiss across a 4.0-second window even during active speech, preventing open-squelch feeds from
 *    locking the recorder permanently on.
 * 2. **Dual-Threshold Hysteresis & PTT Micro-Pause Splitting**: Opens on `triggerThreshold`, sustains
 *    through quiet syllables via `sustainThreshold`, splits back-to-back ATC transmissions on 200 ms
 *    push-to-talk pauses once `>= 2.0s` has been captured, and slices non-stop ATIS/clearances at
 *    `4.5s` with a `200 ms` overlap so boundary words stay intact.
 * 3. **p85 RMS Auto-Gain Normalization ([normalizePcm16AutoGain])**: Boosts quiet speaker playback
 *    (e.g., 10–30% night-time media volume) to `-12 dBFS` without amplifying single-sample VHF pops.
 * 4. **8 kHz Aviation Band Decimation ([downsample16kTo8k])**: Cuts upload payload size by 50% while
 *    preserving the entire `300..3,000 Hz` VHF AM voice band.
 */
class VhfVoiceActivityDetector(
    sampleRateHz: Int = 16000
) {
    private val sampleRateHz: Int = sampleRateHz.coerceAtLeast(8000)
    private val preRollMaxFrames = 3             // 300 ms pre-roll before voice trigger
    private val silenceHangoverFrames = 4        // 400 ms post-speech squelch closure for short phrases
    private val microPauseSplitAfterFrames = 20  // >= 2.0s: split immediately on a 200 ms PTT handover gap
    private val microPauseHangoverFrames = 2     // 200 ms inter-transmission PTT gap on busy Tower/Approach
    private val minSpeechFrames = 3              // >= 0.30s active voice frames required
    private val maxSpeechFrames = 45             // <= 4.5s per streaming slice
    private val ambientWindowMaxFrames = 40      // 4.0s rolling window for 20th-percentile hiss tracking

    private val preRollRing = ArrayDeque<ShortArray>(preRollMaxFrames + 1)
    private val activeBuffers = ArrayList<ShortArray>(56)
    private val ambientRmsRing = ArrayDeque<Double>(ambientWindowMaxFrames + 1)

    private var rollingAmbientRms: Double = 14.0
    private var isCapturingSpeech: Boolean = false
    private var activeVoiceFrameCount: Int = 0
    private var trailingSilentFrames: Int = 0

    var lastDroppedBurstDurationSec: Float? = null
        private set

    val isCurrentlyInSpeech: Boolean
        get() = isCapturingSpeech

    val currentRecordingDurationSec: Float
        get() = if (isCapturingSpeech) activeBuffers.size * 0.1f else 0f

    private fun updateRollingAmbientFloor(rms: Double) {
        if (ambientRmsRing.size >= ambientWindowMaxFrames) {
            ambientRmsRing.removeFirst()
        }
        ambientRmsRing.addLast(rms)
        val sorted = ambientRmsRing.sorted()
        val p20Idx = ((sorted.size - 1) * 0.20).toInt().coerceIn(0, sorted.size - 1)
        val targetFloor = sorted[p20Idx].coerceIn(4.0, 550.0)
        rollingAmbientRms = if (ambientRmsRing.size <= 3) {
            targetFloor
        } else {
            rollingAmbientRms * 0.75 + targetFloor * 0.25
        }
    }

    /**
     * Processes a 100 ms frame of 16 kHz PCM16 samples.
     * @return `(normalizedUiLevel 0f..1f, completedUtterancePcmOrNull)`
     */
    fun processFrame(samples: ShortArray, length: Int = samples.size): Pair<Float, ShortArray?> {
        lastDroppedBurstDurationSec = null
        val safeLen = min(length, samples.size)
        if (safeLen <= 0) return 0f to null
        val frame = if (safeLen == samples.size) samples.copyOf() else samples.copyOf(safeLen)

        var sumSq = 0.0
        for (i in frame.indices) {
            val v = frame[i].toDouble()
            sumSq += v * v
        }
        val rms = sqrt(sumSq / frame.size)
        val normLevel = sqrt((rms / 3200.0).coerceAtLeast(0.0)).toFloat().coerceIn(0f, 1f)

        updateRollingAmbientFloor(rms)

        val triggerThreshold = max(48.0, min(1600.0, rollingAmbientRms * 2.00 + 32.0))
        val sustainThreshold = max(34.0, min(1300.0, rollingAmbientRms * 1.50 + 20.0))

        if (!isCapturingSpeech) {
            if (rms < triggerThreshold) {
                if (preRollRing.size >= preRollMaxFrames) {
                    preRollRing.removeFirst()
                }
                preRollRing.addLast(frame)
                return normLevel to null
            } else {
                isCapturingSpeech = true
                activeVoiceFrameCount = 1
                trailingSilentFrames = 0
                activeBuffers.clear()
                while (preRollRing.isNotEmpty()) {
                    activeBuffers.add(preRollRing.removeFirst())
                }
                activeBuffers.add(frame)
                return normLevel to null
            }
        } else {
            activeBuffers.add(frame)
            if (rms >= sustainThreshold) {
                activeVoiceFrameCount++
                trailingSilentFrames = 0
            } else {
                trailingSilentFrames++
            }

            val totalFrames = activeBuffers.size
            val requiredSilenceFrames = if (totalFrames >= microPauseSplitAfterFrames) {
                microPauseHangoverFrames
            } else {
                silenceHangoverFrames
            }
            val hitMaxSlice = totalFrames >= maxSpeechFrames
            val speechEnded = trailingSilentFrames >= requiredSilenceFrames || hitMaxSlice
            if (!speechEnded) {
                return normLevel to null
            }

            isCapturingSpeech = false
            val validSpeech = activeVoiceFrameCount >= minSpeechFrames
            val totalSamples = activeBuffers.sumOf { it.size }
            val result = if (validSpeech && totalSamples >= (sampleRateHz / 2)) {
                val merged = ShortArray(totalSamples)
                var offset = 0
                for (chunk in activeBuffers) {
                    chunk.copyInto(merged, destinationOffset = offset)
                    offset += chunk.size
                }
                merged
            } else {
                lastDroppedBurstDurationSec = totalSamples.toFloat() / sampleRateHz.toFloat()
                null
            }

            // Seed preRollRing with the trailing 200 ms when slicing mid-speech at 4.5s
            preRollRing.clear()
            if (hitMaxSlice && activeBuffers.size >= 2) {
                preRollRing.addLast(activeBuffers[activeBuffers.size - 2])
                preRollRing.addLast(activeBuffers[activeBuffers.size - 1])
            }
            activeBuffers.clear()
            activeVoiceFrameCount = 0
            trailingSilentFrames = 0
            return normLevel to result
        }
    }

    fun reset() {
        preRollRing.clear()
        activeBuffers.clear()
        ambientRmsRing.clear()
        rollingAmbientRms = 14.0
        isCapturingSpeech = false
        activeVoiceFrameCount = 0
        trailingSilentFrames = 0
        lastDroppedBurstDurationSec = null
    }

    companion object {
        /**
         * Normalizes captured PCM16 speech to target 85th-percentile block RMS (`5,500`, ~`-12 dBFS`)
         * with DC-offset removal and soft limiting.
         */
        fun normalizePcm16AutoGain(
            pcm16: ShortArray,
            sampleRateHz: Int = 16000,
            targetP85Rms: Double = 5500.0,
            maxGain: Double = 45.0
        ): ShortArray {
            if (pcm16.isEmpty()) return pcm16

            var sum = 0.0
            for (s in pcm16) sum += s.toDouble()
            val dcMean = sum / pcm16.size

            val blockSize = (sampleRateHz / 50).coerceAtLeast(160) // 20 ms blocks
            val numBlocks = (pcm16.size + blockSize - 1) / blockSize
            val blockRms = DoubleArray(numBlocks)
            for (b in 0 until numBlocks) {
                val start = b * blockSize
                val end = min(pcm16.size, start + blockSize)
                var sq = 0.0
                for (i in start until end) {
                    val centered = pcm16[i].toDouble() - dcMean
                    sq += centered * centered
                }
                blockRms[b] = sqrt(sq / (end - start).coerceAtLeast(1))
            }
            blockRms.sort()
            val p85Idx = ((numBlocks - 1) * 0.85).toInt().coerceIn(0, numBlocks - 1)
            val p85Rms = blockRms[p85Idx]
            if (p85Rms < 6.0) return pcm16

            val safeTarget = if (targetP85Rms.isFinite() && targetP85Rms > 0.0) targetP85Rms else 5500.0
            val safeMaxGain = if (maxGain.isFinite() && maxGain >= 1.0) maxGain else 45.0
            val gain = (safeTarget / p85Rms).coerceIn(1.0, safeMaxGain)
            val out = ShortArray(pcm16.size)
            for (i in pcm16.indices) {
                val amplified = (pcm16[i].toDouble() - dcMean) * gain
                val clamped = if (amplified.isFinite()) amplified.coerceIn(-30000.0, 30000.0).toInt() else 0
                out[i] = clamped.toShort()
            }
            return out
        }

        /**
         * Anti-aliased 2:1 boxcar decimation from 16,000 Hz to 8,000 Hz (`0..4,000 Hz` Nyquist band).
         */
        fun downsample16kTo8k(pcm16k: ShortArray): ShortArray {
            if (pcm16k.size < 2) return pcm16k
            val outLen = pcm16k.size / 2
            val out = ShortArray(outLen)
            for (i in 0 until outLen) {
                val base = i * 2
                out[i] = ((pcm16k[base].toInt() + pcm16k[base + 1].toInt()) / 2).toShort()
            }
            return out
        }

        /**
         * Coalesces multiple queued utterances into a single micro-batch PCM buffer up to [maxTotalSamples],
         * inserting [gapSamples] of silence between utterances so speaker boundaries remain clear.
         */
        fun popAndCoalesceClips(
            queue: ArrayDeque<ShortArray>,
            maxTotalSamples: Int = 8000 * 9, // 9.0s at 8 kHz
            gapSamples: Int = 960            // 120 ms inter-utterance separator at 8 kHz
        ): Pair<ShortArray, Int>? {
            val safeGap = gapSamples.coerceAtLeast(0)
            val safeMax = maxTotalSamples.coerceAtLeast(1)
            while (queue.isNotEmpty() && queue.first().isEmpty()) {
                queue.removeFirst()
            }
            if (queue.isEmpty()) return null
            val picked = ArrayList<ShortArray>(4)
            var totalSamples = 0
            while (queue.isNotEmpty()) {
                val head = queue.first()
                if (head.isEmpty()) {
                    queue.removeFirst()
                    continue
                }
                val addedLen = if (picked.isEmpty()) head.size else safeGap + head.size
                if (picked.isNotEmpty() && totalSamples + addedLen > safeMax) {
                    break
                }
                picked.add(queue.removeFirst())
                totalSamples += addedLen
            }
            if (picked.isEmpty()) return null
            if (picked.size == 1) {
                return picked[0] to 1
            }
            val merged = ShortArray(totalSamples)
            var offset = 0
            for (idx in picked.indices) {
                if (idx > 0) offset += safeGap
                val clip = picked[idx]
                clip.copyInto(merged, destinationOffset = offset)
                offset += clip.size
            }
            return merged to picked.size
        }

        /**
         * Encodes 16-bit signed mono PCM samples into a standard 44-byte RIFF/WAVE byte array.
         */
        fun encodePcm16MonoToWav(
            pcm16: ShortArray,
            sampleRateHz: Int = 16000,
            normalizeAutoGain: Boolean = true
        ): ByteArray {
            val safeRate = sampleRateHz.coerceIn(8000, 48000)
            val prepared = if (normalizeAutoGain) {
                normalizePcm16AutoGain(pcm16, safeRate)
            } else {
                pcm16
            }
            val pcmByteLen = prepared.size * 2
            val totalDataLen = pcmByteLen + 36
            val buffer = ByteBuffer.allocate(44 + pcmByteLen).order(ByteOrder.LITTLE_ENDIAN)
            buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
            buffer.putInt(totalDataLen)
            buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
            buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
            buffer.putInt(16)
            buffer.putShort(1) // PCM
            buffer.putShort(1) // Mono
            buffer.putInt(safeRate)
            buffer.putInt(safeRate * 2)
            buffer.putShort(2)
            buffer.putShort(16)
            buffer.put("data".toByteArray(Charsets.US_ASCII))
            buffer.putInt(pcmByteLen)
            for (s in prepared) {
                buffer.putShort(s)
            }
            return buffer.array()
        }
    }
}
