package com.synco.protocol

import kotlin.math.abs

/**
 * Tracks smoothed packet inter-arrival jitter (RFC 3550-style) for a remote DJ stream
 * arriving at the host. Avoids comparing mismatched System.nanoTime() clocks between devices.
 */
class HostLatencyTracker(
    private val expectedFrameMs: Float = WireProtocol.FRAME_MS.toFloat(),
    private val maxSamples: Int = DEFAULT_MAX_SAMPLES,
    private val emitEveryPackets: Int = DEFAULT_EMIT_EVERY_PACKETS,
    private val maxContinuousGapMs: Float = DEFAULT_MAX_CONTINUOUS_GAP_MS,
) {
    private val samples = ArrayDeque<Float>(maxSamples)
    private var lastArrivalUs: Long = -1L
    private var smoothedJitterMs: Float = 0f
    private var packetsSinceEmit: Int = 0
    private var hasSample: Boolean = false

    fun reset() {
        samples.clear()
        lastArrivalUs = -1L
        smoothedJitterMs = 0f
        packetsSinceEmit = 0
        hasSample = false
    }

    /**
     * Records an incoming remote-DJ audio packet arrival time (monotonic microseconds).
     * Returns an updated [LatencyTelemetry] snapshot when the emit interval is reached.
     */
    fun recordPacket(arrivalUs: Long, isSilence: Boolean = false): LatencyTelemetry? {
        if (isSilence) {
            lastArrivalUs = -1L
            return null
        }

        val prev = lastArrivalUs
        lastArrivalUs = arrivalUs
        if (prev < 0L || arrivalUs < prev) {
            return null
        }

        val deltaMs = (arrivalUs - prev) / 1_000f
        if (deltaMs > maxContinuousGapMs) {
            // Stream paused or track switched; reset baseline without spiking the graph.
            return null
        }

        val deviationMs = abs(deltaMs - expectedFrameMs)
        smoothedJitterMs = if (!hasSample) {
            hasSample = true
            deviationMs
        } else {
            smoothedJitterMs + (deviationMs - smoothedJitterMs) / 16f
        }

        packetsSinceEmit++
        if (packetsSinceEmit < emitEveryPackets) {
            return null
        }
        packetsSinceEmit = 0

        if (samples.size >= maxSamples) {
            samples.removeFirst()
        }
        samples.addLast(smoothedJitterMs)

        return LatencyTelemetry(
            samplesMs = samples.toList(),
            currentMs = smoothedJitterMs,
            driftUsPerSec = 0.0,
            isLocked = true,
        )
    }

    companion object {
        const val DEFAULT_MAX_SAMPLES = 30
        const val DEFAULT_EMIT_EVERY_PACKETS = 25 // ~500 ms at 20 ms/frame
        const val DEFAULT_MAX_CONTINUOUS_GAP_MS = 250f
    }
}
