package com.synco.protocol

import kotlin.math.abs

/**
 * 2D Kalman filter estimating [offsetUs, driftUsPerSec] between client and host monotonic clocks.
 * Pure Kotlin (shared across Android and iOS).
 */
class KalmanClockSync {
    data class ProbeSample(
        val offsetUs: Double,
        val maxErrorUs: Double,
        val clientTimeUs: Long
    )

    var offsetUs: Double = 0.0
        private set
    var driftUsPerSec: Double = 0.0
        private set
    var isConverged: Boolean = false
        private set

    private var p00 = 1e12
    private var p01 = 0.0
    private var p10 = 0.0
    private var p11 = 1e4
    private var lastUpdateUs = 0L
    private var sampleCount = 0

    private val qOffset = 1.0
    private val qDrift = 0.05

    fun reset() {
        offsetUs = 0.0
        driftUsPerSec = 0.0
        isConverged = false
        p00 = 1e12
        p01 = 0.0
        p10 = 0.0
        p11 = 1e4
        lastUpdateUs = 0L
        sampleCount = 0
    }

    fun selectBestSample(
        packets: List<Pair<WireProtocol.SyncPacket, Long>>
    ): ProbeSample? {
        var best: ProbeSample? = null
        for ((pkt, t4) in packets) {
            val maxError = ((t4 - pkt.t1ClientSendUs) - (pkt.t3HostSendUs - pkt.t2HostRecvUs)) / 2.0
            if (maxError <= 0.0) continue
            val offset = ((pkt.t2HostRecvUs - pkt.t1ClientSendUs) + (pkt.t3HostSendUs - t4)) / 2.0
            if (best == null || maxError < best.maxErrorUs) {
                best = ProbeSample(offsetUs = offset, maxErrorUs = maxError, clientTimeUs = t4)
            }
        }
        return best
    }

    fun update(sample: ProbeSample) {
        if (sampleCount == 0) {
            offsetUs = sample.offsetUs
            driftUsPerSec = 0.0
            lastUpdateUs = sample.clientTimeUs
            sampleCount = 1
            return
        }

        val dtSec = (sample.clientTimeUs - lastUpdateUs) / 1e6
        if (dtSec <= 0.0) return

        val predOffset = offsetUs + driftUsPerSec * dtSec
        val predDrift = driftUsPerSec

        val np00 = p00 + dtSec * (p10 + p01) + dtSec * dtSec * p11 + qOffset * dtSec
        val np01 = p01 + dtSec * p11
        val np10 = p10 + dtSec * p11
        val np11 = p11 + qDrift * dtSec

        val rVar = (sample.maxErrorUs * sample.maxErrorUs).coerceAtLeast(2500.0)
        val innovation = sample.offsetUs - predOffset
        val s = np00 + rVar
        val k0 = np00 / s
        val k1 = np10 / s

        offsetUs = predOffset + k0 * innovation
        driftUsPerSec = predDrift + k1 * innovation

        p00 = (1.0 - k0) * np00
        p01 = (1.0 - k0) * np01
        p10 = np10 - k1 * np00
        p11 = np11 - k1 * np01

        lastUpdateUs = sample.clientTimeUs
        sampleCount++

        isConverged = sampleCount >= 3 && abs(p00) < 2.5e7
    }

    fun hostToLocalUs(targetPlayTimeUs: Long, earbudOffsetMs: Int): Long {
        return (targetPlayTimeUs - offsetUs).toLong() + earbudOffsetMs * 1000L
    }
}
