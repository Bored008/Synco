package com.synco.protocol

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KalmanClockSyncTest {

    @Test
    fun selectBestSamplePicksLowestMaxErrorAndSkipsInvalid() {
        val sync = KalmanClockSync()
        assertNull(sync.selectBestSample(emptyList()))

        val invalid = WireProtocol.SyncPacket(
            seq = 1,
            t1ClientSendUs = 1_000L,
            t2HostRecvUs = 5_000L,
            t3HostSendUs = 6_000L
        ) to 1_500L // rtt <= host processing -> maxError <= 0

        val wide = WireProtocol.SyncPacket(
            seq = 2,
            t1ClientSendUs = 1_000L,
            t2HostRecvUs = 11_000L,
            t3HostSendUs = 12_000L
        ) to 12_000L // rtt=11000, proc=1000, maxError=5000

        val tight = WireProtocol.SyncPacket(
            seq = 3,
            t1ClientSendUs = 2_000L,
            t2HostRecvUs = 12_200L,
            t3HostSendUs = 12_300L
        ) to 2_500L // rtt=500, proc=100, maxError=200, offset=10000

        val best = sync.selectBestSample(listOf(invalid, wide, tight))
        assertNotNull(best)
        assertEquals(200.0, best.maxErrorUs)
        assertEquals(10_000.0, best.offsetUs)
        assertEquals(2_500L, best.clientTimeUs)
    }

    @Test
    fun convergesOnConsistentOffsetAndResets() {
        val sync = KalmanClockSync()
        assertFalse(sync.isConverged)

        val trueOffset = 50_000.0
        for (i in 0 until 5) {
            sync.update(
                KalmanClockSync.ProbeSample(
                    offsetUs = trueOffset,
                    maxErrorUs = 200.0,
                    clientTimeUs = 1_000_000L + i * 500_000L
                )
            )
        }

        assertTrue(sync.isConverged)
        assertTrue(abs(sync.offsetUs - trueOffset) < 10.0)
        assertTrue(abs(sync.driftUsPerSec) < 1.0)

        val localPlay = sync.hostToLocalUs(targetPlayTimeUs = 200_000L, earbudOffsetMs = -15)
        assertEquals(135_000L, localPlay)

        sync.reset()
        assertFalse(sync.isConverged)
        assertEquals(0.0, sync.offsetUs)
        assertEquals(0.0, sync.driftUsPerSec)
    }

    @Test
    fun tracksConstantDriftAndIgnoresNonIncreasingTimestamps() {
        val sync = KalmanClockSync()
        val baseOffset = 10_000.0
        val driftPerSec = 100.0

        for (i in 0 until 10) {
            val tSec = i.toDouble()
            sync.update(
                KalmanClockSync.ProbeSample(
                    offsetUs = baseOffset + driftPerSec * tSec,
                    maxErrorUs = 100.0,
                    clientTimeUs = (tSec * 1_000_000.0).toLong()
                )
            )
        }

        val offsetBefore = sync.offsetUs
        val driftBefore = sync.driftUsPerSec
        assertTrue(sync.isConverged)
        assertTrue(abs(driftBefore - driftPerSec) < 5.0)

        // Non-increasing clientTimeUs must be ignored
        sync.update(KalmanClockSync.ProbeSample(offsetUs = 999_999.0, maxErrorUs = 50.0, clientTimeUs = 9_000_000L))
        sync.update(KalmanClockSync.ProbeSample(offsetUs = 999_999.0, maxErrorUs = 50.0, clientTimeUs = 8_000_000L))
        assertEquals(offsetBefore, sync.offsetUs)
        assertEquals(driftBefore, sync.driftUsPerSec)
    }
}
