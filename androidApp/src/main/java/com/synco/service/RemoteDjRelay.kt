package com.synco.service

import android.content.Context
import com.synco.audio.ExclusiveAudioFocusController
import com.synco.audio.FocusGainState
import com.synco.audio.NativeAudioBridge
import com.synco.network.UdpAudioTransport
import com.synco.protocol.HostLatencyTracker
import com.synco.protocol.LatencyTelemetry
import com.synco.protocol.WireProtocol

internal class RemoteDjRelay(
    context: Context,
    private val isFocusActive: () -> Boolean,
    private val hasActiveSource: () -> Boolean,
    private val onLatencyTelemetry: (LatencyTelemetry) -> Unit,
    private val onPauseReason: (String?) -> Unit,
) {
    private val remoteDjLock = Any()
    private val remoteDjLatencyTracker = HostLatencyTracker()
    private val remoteDjPcmBuffer = FloatArray(WireProtocol.FRAME_SAMPLES * WireProtocol.CHANNELS)
    private val remoteDjFocusController by lazy {
        ExclusiveAudioFocusController(
            context = context,
            isActive = { isFocusActive() && remoteDjPlaybackActive },
            isEnabled = { true },
            onStateChanged = { focusState, shouldClearBuffer ->
                applyRemoteDjFocusGain(focusState, shouldClearBuffer)
            },
        )
    }

    @Volatile
    private var remoteDjPlaybackActive = false

    @Volatile
    private var remoteDjDecoderInitialized = false

    private var lastRemoteDjSeq: Int? = null

    @Volatile
    var lastRemoteDjPacketMs: Long = 0L

    val isDecoderInitialized: Boolean
        get() = remoteDjDecoderInitialized

    fun isRemoteDjStreaming(): Boolean {
        val lastMs = lastRemoteDjPacketMs
        return lastMs > 0L && (System.currentTimeMillis() - lastMs) <= REMOTE_DJ_ACTIVE_WINDOW_MS
    }

    fun recordPacket(timestampUs: Long, isSilence: Boolean) {
        val telemetryUpdate = synchronized(remoteDjLock) {
            remoteDjLatencyTracker.recordPacket(timestampUs, isSilence)
        }
        if (telemetryUpdate != null) {
            onLatencyTelemetry(telemetryUpdate)
        }
    }

    fun startHostRemoteDjPlayback() {
        synchronized(remoteDjLock) {
            lastRemoteDjSeq = null
            remoteDjLatencyTracker.reset()
            onLatencyTelemetry(LatencyTelemetry())
            if (!NativeAudioBridge.isAvailable()) return
            if (!remoteDjPlaybackActive) {
                NativeAudioBridge.nativeStart()
                remoteDjPlaybackActive = true
            }
            if (!remoteDjDecoderInitialized && NativeAudioBridge.nativeIsUsingOpus()) {
                remoteDjDecoderInitialized = NativeAudioBridge.nativeInitDecoder(
                    sampleRate = WireProtocol.SAMPLE_RATE,
                    channels = WireProtocol.CHANNELS,
                )
            }
        }
        remoteDjFocusController.registerPlaybackCallbackIfNeeded()
        remoteDjFocusController.requestFocus()
    }

    fun stopHostRemoteDjPlayback() {
        synchronized(remoteDjLock) {
            lastRemoteDjSeq = null
            remoteDjLatencyTracker.reset()
            if (remoteDjPlaybackActive) {
                remoteDjPlaybackActive = false
                if (NativeAudioBridge.isAvailable()) {
                    NativeAudioBridge.nativeStop()
                }
            }
        }
        remoteDjFocusController.release()
        onPauseReason(null)
        onLatencyTelemetry(LatencyTelemetry())
    }

    fun releaseDecoder() {
        val shouldRelease = synchronized(remoteDjLock) {
            val hadDecoder = remoteDjDecoderInitialized
            remoteDjDecoderInitialized = false
            hadDecoder
        }
        if (shouldRelease && NativeAudioBridge.isAvailable()) {
            NativeAudioBridge.nativeRelease()
        }
    }

    private fun applyRemoteDjFocusGain(focusState: FocusGainState, shouldClearBuffer: Boolean) {
        if (!remoteDjPlaybackActive) return
        if (NativeAudioBridge.isAvailable()) {
            if (shouldClearBuffer) {
                NativeAudioBridge.nativeClearBuffer()
            }
            NativeAudioBridge.nativeSetGain(remoteDjFocusController.effectiveGain(1.0f))
        }
        onPauseReason(
            when (focusState) {
                FocusGainState.MUTED -> PAUSE_REASON_OTHER_APP
                FocusGainState.DUCKED, FocusGainState.FULL -> null
            }
        )
    }

    private fun enqueueRemoteDjPcm(totalFloats: Int) {
        val buffered = NativeAudioBridge.nativeGetBufferedSamples()
        if (buffered > MAX_REMOTE_DJ_BUFFERED_SAMPLES) {
            NativeAudioBridge.nativeClearBuffer()
            NativeAudioBridge.nativeSetDriftRatio(1.0)
        } else {
            val errorSamples = buffered - TARGET_REMOTE_DJ_BUFFERED_SAMPLES
            val ratio = (1.0 + errorSamples * REMOTE_DJ_DRIFT_GAIN)
                .coerceIn(REMOTE_DJ_MIN_DRIFT_RATIO, REMOTE_DJ_MAX_DRIFT_RATIO)
            NativeAudioBridge.nativeSetDriftRatio(ratio)
        }
        NativeAudioBridge.nativeEnqueuePcm(remoteDjPcmBuffer, totalFloats)
    }

    fun playRemoteDjPacketLocally(packet: UdpAudioTransport.AudioPacket) {
        var needsFocusSetup = false
        synchronized(remoteDjLock) {
            if (!hasActiveSource() || !NativeAudioBridge.isAvailable()) return
            if (!remoteDjPlaybackActive) {
                NativeAudioBridge.nativeStart()
                remoteDjPlaybackActive = true
                needsFocusSetup = true
            }
            if (!remoteDjDecoderInitialized && NativeAudioBridge.nativeIsUsingOpus()) {
                remoteDjDecoderInitialized = NativeAudioBridge.nativeInitDecoder(
                    sampleRate = WireProtocol.SAMPLE_RATE,
                    channels = WireProtocol.CHANNELS,
                )
            }
            if (!remoteDjDecoderInitialized) return

            val header = packet.header
            val prevSeq = lastRemoteDjSeq
            lastRemoteDjSeq = header.seq

            if (prevSeq != null) {
                val gap = header.seq - prevSeq - 1
                if (gap > 0 && NativeAudioBridge.nativeGetBufferedSamples() < PLC_SKIP_THRESHOLD_SAMPLES) {
                    val plcCount = gap.coerceAtMost(MAX_PLC_FRAMES)
                    repeat(plcCount) {
                        val plcSamples = NativeAudioBridge.nativeDecodePlc(
                            remoteDjPcmBuffer,
                            WireProtocol.FRAME_SAMPLES,
                        )
                        if (plcSamples > 0) {
                            val totalFloats = (plcSamples * WireProtocol.CHANNELS)
                                .coerceAtMost(remoteDjPcmBuffer.size)
                            enqueueRemoteDjPcm(totalFloats)
                        }
                    }
                }
            }

            val isSilence = (header.flags.toInt() and WireProtocol.FLAG_SILENCE.toInt()) != 0
            if (isSilence || packet.payload.isEmpty()) return

            val frameSize = header.frameDurationSamples
                .takeIf { it in 1..WireProtocol.FRAME_SAMPLES }
                ?: WireProtocol.FRAME_SAMPLES

            val decodedSamples = NativeAudioBridge.nativeDecode(
                data = packet.payload,
                length = packet.payload.size,
                outPcm = remoteDjPcmBuffer,
                frameSize = frameSize,
                decodeFec = false,
            )
            if (decodedSamples <= 0) return

            val totalFloats = (decodedSamples * WireProtocol.CHANNELS)
                .coerceAtMost(remoteDjPcmBuffer.size)
            enqueueRemoteDjPcm(totalFloats)
        }
        if (needsFocusSetup) {
            remoteDjFocusController.registerPlaybackCallbackIfNeeded()
            remoteDjFocusController.requestFocus()
        }
    }

    companion object {
        private const val REMOTE_DJ_ACTIVE_WINDOW_MS = 1_500L
        private const val MAX_PLC_FRAMES = 1
        private const val TARGET_REMOTE_DJ_BUFFERED_MS = 25
        private const val TARGET_REMOTE_DJ_BUFFERED_SAMPLES =
            (WireProtocol.SAMPLE_RATE * TARGET_REMOTE_DJ_BUFFERED_MS / 1000) * WireProtocol.CHANNELS
        private const val PLC_SKIP_THRESHOLD_SAMPLES =
            WireProtocol.FRAME_SAMPLES * WireProtocol.CHANNELS * 2
        private const val REMOTE_DJ_DRIFT_GAIN = 2e-6
        private const val REMOTE_DJ_MIN_DRIFT_RATIO = 0.995
        private const val REMOTE_DJ_MAX_DRIFT_RATIO = 1.005
        private const val MAX_REMOTE_DJ_BUFFERED_MS = 100
        private const val MAX_REMOTE_DJ_BUFFERED_SAMPLES =
            (WireProtocol.SAMPLE_RATE * WireProtocol.CHANNELS * MAX_REMOTE_DJ_BUFFERED_MS) / 1000
        private const val PAUSE_REASON_OTHER_APP = "Paused for another app"
    }
}
