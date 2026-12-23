package com.shubhamrevatkar.liyon

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Full-duplex Strong Mic Audio Engine:
 * - AcousticEchoCanceler + NoiseSuppressor + AutomaticGainControl (hardware effects when available)
 * - Clean 1.8x mic gain boost so far-field speech is picked up clearly
 * - VOICE_COMMUNICATION mode so speaker & mic echo-cancel properly
 */
class AudioIO(
    private val context: Context,
    private val onPcmChunk: (ByteArray) -> Unit,
    private val onAmplitude: (Float) -> Unit
) {
    private val inputRate = 16000
    private val outputRate = 24000
    private val micGain = 1.8f
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile
    private var running = false

    @Volatile
    var isMuted = false

    private var recorder: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var player: AudioTrack? = null
    private var recordThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = true

        val mediaVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val mediaMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val callMax = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        val targetCall = ((mediaVol.toFloat() / mediaMax.toFloat()) * callMax.toFloat()).toInt().coerceIn(2, callMax)
        runCatching { audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, targetCall, 0) }

        val minOut = AudioTrack.getMinBufferSize(
            outputRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        player = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(outputRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minOut * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .apply { play() }

        val minIn = AudioRecord.getMinBufferSize(
            inputRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            inputRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minIn * 2
        )

        val sessionId = recorder?.audioSessionId ?: 0
        if (sessionId != 0) {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (AutomaticGainControl.isAvailable()) {
                agc = runCatching { AutomaticGainControl.create(sessionId)?.apply { enabled = true } }.getOrNull()
            }
        }

        recorder?.startRecording()
        recordThread = thread(name = "LiyonMic") {
            val buf = ByteArray(1600)
            while (running) {
                val read = recorder?.read(buf, 0, buf.size) ?: -1
                if (read > 0 && !isMuted) {
                    val boosted = applyGain(buf, read, micGain)
                    onPcmChunk(boosted)
                    onAmplitude(calcRms(boosted))
                } else if (isMuted) {
                    onAmplitude(0f)
                }
            }
        }
    }

    private fun applyGain(src: ByteArray, len: Int, gain: Float): ByteArray {
        val out = ByteArray(len)
        var i = 0
        while (i + 1 < len) {
            val sample = ((src[i + 1].toInt() shl 8) or (src[i].toInt() and 0xFF)).toShort().toFloat()
            val scaled = (sample * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    fun playPcm24k(pcm: ByteArray) {
        if (!running || pcm.isEmpty()) return
        runCatching {
            player?.write(pcm, 0, pcm.size)
            onAmplitude(calcRms(pcm) * 1.4f)
        }
    }

    fun clearOutput() {
        runCatching {
            player?.pause()
            player?.flush()
            player?.play()
        }
    }

    fun stop() {
        running = false
        runCatching { recordThread?.join(400) }
        recordThread = null
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        runCatching { audioManager.mode = AudioManager.MODE_NORMAL }
        onAmplitude(0f)
    }

    private fun calcRms(bytes: ByteArray): Float {
        if (bytes.size < 2) return 0f
        var sum = 0.0
        val count = bytes.size / 2
        var i = 0
        while (i + 1 < bytes.size) {
            val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble()
            sum += sample * sample
            i += 2
        }
        val rms = sqrt(sum / count.coerceAtLeast(1)) / 32768.0
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }
}
