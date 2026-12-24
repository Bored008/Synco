package com.synco.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Network
import android.os.Handler
import android.util.Log
import com.synco.audio.NativeAudioBridge
import com.synco.capture.AudioCaptureSource
import com.synco.network.UdpAudioTransport
import com.synco.protocol.ControlMessage
import com.synco.protocol.WireProtocol
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

internal class DjUplinkController(
    private val context: Context,
    private val mainHandler: Handler,
    private val isSessionRunning: () -> Boolean,
    private val getCurrentHostIp: () -> String,
    private val getBoundNetwork: () -> Network?,
    private val onInviteCleared: () -> Unit,
    private val onStartForegroundForDj: () -> Unit,
    private val onRestoreListenerNotification: () -> Unit,
    private val onDjCaptureStarted: () -> Unit,
    private val onDjCaptureStopped: () -> Unit,
) {
    private val djLock = Any()
    private val djAudioSeq = AtomicInteger(0)
    private val djEncodeBuffer = ByteArray(WireProtocol.MAX_UDP_PAYLOAD_BYTES - WireProtocol.AUDIO_HEADER_BYTES)
    private val djEmptyPayload = ByteArray(0)

    @Volatile
    private var djMediaProjection: MediaProjection? = null

    @Volatile
    private var djCaptureSource: AudioCaptureSource? = null

    @Volatile
    private var djTransport: UdpAudioTransport? = null

    @Volatile
    private var djEncoderInitialized: Boolean = false

    private val djProjectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "DJ MediaProjection stopped by system")
            stopDjCapture()
        }
    }

    val isCapturing: Boolean
        get() = djCaptureSource != null

    fun startDjCapture(resultCode: Int, data: Intent?) {
        if (!isSessionRunning()) {
            Log.w(TAG, "Ignoring ACTION_START_DJ_CAPTURE while listener session is not running")
            return
        }
        val hostIp = getCurrentHostIp().takeIf { it.isNotBlank() } ?: run {
            Log.w(TAG, "Ignoring ACTION_START_DJ_CAPTURE: missing host IP")
            return
        }
        if (resultCode != Activity.RESULT_OK || data == null) {
            Log.w(TAG, "DJ MediaProjection denied or missing data")
            onInviteCleared()
            return
        }

        stopDjCapture()
        onStartForegroundForDj()

        val projectionManager = context.getSystemService(MediaProjectionManager::class.java)
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (e: SecurityException) {
            Log.e(TAG, "Unable to obtain MediaProjection for DJ capture", e)
            onRestoreListenerNotification()
            return
        } ?: run {
            onRestoreListenerNotification()
            return
        }

        val transport = try {
            UdpAudioTransport(0, network = getBoundNetwork())
        } catch (e: IOException) {
            Log.e(TAG, "Failed to bind UDP transport for DJ uplink", e)
            runCatching { projection.stop() }
            onRestoreListenerNotification()
            return
        }

        // OpusCodec keeps separate encoder_ and decoder_ guarded by gOpusMutex,
        // so initializing the encoder here does not affect active listener decoding.
        val opusReady = NativeAudioBridge.isAvailable() &&
            NativeAudioBridge.nativeIsUsingOpus() &&
            NativeAudioBridge.nativeInitEncoder(
                sampleRate = WireProtocol.SAMPLE_RATE,
                channels = WireProtocol.CHANNELS,
                bitrate = ControlMessage.DEFAULT_OPUS_BITRATE,
            )
        if (!opusReady) {
            Log.w(TAG, "Opus encoder unavailable for DJ capture; sending silence headers")
        }

        val hostTarget = InetSocketAddress(hostIp, WireProtocol.AUDIO_PORT)
        projection.registerCallback(djProjectionCallback, mainHandler)

        val source = AudioCaptureSource(projection) { pcm, isSilent ->
            onDjCapturedFrame(pcm, isSilent, hostTarget)
        }

        synchronized(djLock) {
            djMediaProjection = projection
            djTransport = transport
            djEncoderInitialized = opusReady
            djCaptureSource = source
        }

        onDjCaptureStarted()

        if (!source.start()) {
            Log.e(TAG, "Failed to start AudioCaptureSource for DJ uplink")
            stopDjCapture()
        }
    }

    private fun onDjCapturedFrame(
        pcm: FloatArray,
        isSilent: Boolean,
        target: InetSocketAddress,
    ) {
        val transport = djTransport ?: return
        val seq = djAudioSeq.getAndIncrement()
        val timestampUs = System.nanoTime() / 1_000L
        val usingOpus = djEncoderInitialized &&
            NativeAudioBridge.isAvailable() &&
            NativeAudioBridge.nativeIsUsingOpus()

        if (!usingOpus || isSilent) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = timestampUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            runCatching { transport.send(header, djEmptyPayload, target, 0) }
            return
        }

        val encodedLen = NativeAudioBridge.nativeEncode(pcm, WireProtocol.FRAME_SAMPLES, djEncodeBuffer)
        if (encodedLen <= 0 || encodedLen > djEncodeBuffer.size) {
            val header = WireProtocol.AudioHeader(
                flags = WireProtocol.FLAG_SILENCE,
                seq = seq,
                targetPlayTimeUs = timestampUs,
                payloadLen = 0,
                frameDurationSamples = WireProtocol.FRAME_SAMPLES,
            )
            runCatching { transport.send(header, djEmptyPayload, target, 0) }
            return
        }

        val header = WireProtocol.AudioHeader(
            flags = 0,
            seq = seq,
            targetPlayTimeUs = timestampUs,
            payloadLen = encodedLen,
            frameDurationSamples = WireProtocol.FRAME_SAMPLES,
        )
        runCatching { transport.send(header, djEncodeBuffer, target, encodedLen) }
    }

    fun stopDjCapture() {
        val source: AudioCaptureSource?
        val projection: MediaProjection?
        val transport: UdpAudioTransport?
        synchronized(djLock) {
            source = djCaptureSource
            djCaptureSource = null
            projection = djMediaProjection
            djMediaProjection = null
            transport = djTransport
            djTransport = null
            djEncoderInitialized = false
        }

        source?.stop()
        if (projection != null) {
            runCatching { projection.unregisterCallback(djProjectionCallback) }
            runCatching { projection.stop() }
        }
        runCatching { transport?.close() }

        onDjCaptureStopped()
    }

    companion object {
        private const val TAG = "ListenerAudioService"
    }
}
