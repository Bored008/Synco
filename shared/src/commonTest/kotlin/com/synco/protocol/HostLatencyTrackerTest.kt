package com.synco.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HostLatencyTrackerTest {

    @Test
    fun steadyTwentyMsPacketsProduceNearZeroJitter() {
        val tracker = HostLatencyTracker(
            expectedFrameMs = 20f,
            maxSamples = 10,
            emitEveryPackets = 5,
        )

        var emitted: LatencyTelemetry? = null
        var tUs = 1_000_000L
        repeat(6) {
            emitted = tracker.recordPacket(tUs)
            tUs += 20_000L
        }

        val telemetry = assertNotNull(emitted)
        assertTrue(telemetry.isLocked)
        assertEquals(1, telemetry.samplesMs.size)
        assertTrue(telemetry.currentMs < 0.01f)
    }

    @Test
    fun jitteryPacketsRaiseTelemetryReading() {
        val tracker = HostLatencyTracker(
            expectedFrameMs = 20f,
            maxSamples = 10,
            emitEveryPackets = 4,
        )

        val deltasUs = listOf(20_000L, 35_000L, 12_000L, 38_000L, 15_000L)
        var tUs = 0L
        var emitted: LatencyTelemetry? = null
        tracker.recordPacket(tUs)
        for (delta in deltasUs) {
            tUs += delta
            emitted = tracker.recordPacket(tUs) ?: emitted
        }

        val telemetry = assertNotNull(emitted)
        assertTrue(telemetry.currentMs > 1f)
        assertTrue(telemetry.currentMs.isFinite())
    }

    @Test
    fun silenceAndLargeGapsDoNotSpikeGraph() {
        val tracker = HostLatencyTracker(
            expectedFrameMs = 20f,
            maxSamples = 10,
            emitEveryPackets = 2,
            maxContinuousGapMs = 250f,
        )

        assertNull(tracker.recordPacket(0L))
        assertNull(tracker.recordPacket(20_000L))
        val first = assertNotNull(tracker.recordPacket(40_000L))
        assertTrue(first.currentMs < 0.01f)

        // Silence resets baseline without emitting.
        assertNull(tracker.recordPacket(60_000L, isSilence = true))
        // Large pause gap resets baseline without spiking.
        assertNull(tracker.recordPacket(5_000_000L))
        assertNull(tracker.recordPacket(5_020_000L))
        val afterResume = assertNotNull(tracker.recordPacket(5_040_000L))
        assertTrue(afterResume.currentMs < 0.01f)
    }

    @Test
    fun resetClearsHistory() {
        val tracker = HostLatencyTracker(
            expectedFrameMs = 20f,
            maxSamples = 10,
            emitEveryPackets = 1,
        )

        tracker.recordPacket(0L)
        assertNotNull(tracker.recordPacket(25_000L))
        tracker.reset()
        assertNull(tracker.recordPacket(50_000L))
        val fresh = assertNotNull(tracker.recordPacket(70_000L))
        assertEquals(1, fresh.samplesMs.size)
        assertTrue(fresh.currentMs < 0.01f)
    }
}
