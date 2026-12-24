package com.synco.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Process
import com.synco.protocol.WireProtocol
import java.util.concurrent.atomic.AtomicBoolean

class AudioCaptureSource(
    private val mediaProjection: MediaProjection,
    private val silenceFrameThreshold: Int = DEFAULT_SILENCE_FRAME_THRESHOLD,
    private val onFrame: (pcm: FloatArray, isSilent: Boolean) -> Unit,
) {
    private val running = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    val isRunning: Boolean
        get() = running.get()

    @Synchronized
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running.get()) return true

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val format = AudioFormat.Builder()
            .setEncoding(ENCODING)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .build()

        val minBufferBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, ENCODING)
        if (minBufferBytes <= 0) return false

        val bufferBytes = maxOf(minBufferBytes, FRAME_FLOATS * Float.SIZE_BYTES * 2)
        android.util.Log.i(
            "AudioCaptureSource",
            "Starting capture: rate=$SAMPLE_RATE, minBufferBytes=$minBufferBytes, bufferBytes=$bufferBytes",
        )
        val record = try {
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: UnsupportedOperationException) {
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }

        audioRecord = record
        running.set(true)

        try {
            record.startRecording()
        } catch (_: IllegalStateException) {
            running.set(false)
            audioRecord = null
            record.release()
            return false
        }

        captureThread = Thread({ captureLoop(record) }, "synco-audio-capture").apply {
            isDaemon = true
            start()
        }
        return true
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false) && audioRecord == null) return

        val thread = captureThread
        captureThread = null
        thread?.interrupt()

        val record = audioRecord
        audioRecord = null
        if (record != null) {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (_: IllegalStateException) {
                // Already stopped or released.
            }
        }

        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(500)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        record?.release()
    }

    private fun captureLoop(record: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val frameBuffer = FloatArray(FRAME_FLOATS)
        var consecutiveZeroFrames = 0

        while (running.get()) {
            var offset = 0
            while (offset < FRAME_FLOATS && running.get()) {
                val read = record.read(
                    frameBuffer,
                    offset,
                    FRAME_FLOATS - offset,
                    AudioRecord.READ_BLOCKING,
                )
                if (read < 0) {
                    running.set(false)
                    return
                }
                if (read > 0) {
                    offset += read
                }
            }
            if (!running.get() || offset < FRAME_FLOATS) break

            if (isAllZero(frameBuffer)) {
                consecutiveZeroFrames++
            } else {
                consecutiveZeroFrames = 0
            }

            val isSilent = consecutiveZeroFrames >= silenceFrameThreshold
            onFrame(frameBuffer.copyOf(), isSilent)
        }
    }

    private fun isAllZero(samples: FloatArray): Boolean {
        for (sample in samples) {
            if (sample != 0.0f) return false
        }
        return true
    }

    companion object {
        const val SAMPLE_RATE = WireProtocol.SAMPLE_RATE
        const val CHANNELS = WireProtocol.CHANNELS
        const val FRAME_MS = WireProtocol.FRAME_MS
        const val FRAME_SAMPLES = WireProtocol.FRAME_SAMPLES
        const val FRAME_FLOATS = FRAME_SAMPLES * CHANNELS
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_STEREO
        const val ENCODING = AudioFormat.ENCODING_PCM_FLOAT
        const val DEFAULT_SILENCE_FRAME_THRESHOLD = 50 // ~500 ms of consecutive all-zero frames
    }
}
