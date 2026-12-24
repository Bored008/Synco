package com.synco.protocol

import kotlin.math.abs

data class LatencyTelemetry(
    val samplesMs: List<Float> = emptyList(),
    val currentMs: Float = 0f,
    val driftUsPerSec: Double = 0.0,
    val isLocked: Boolean = false
) {
    val minMs: Float get() = samplesMs.minOrNull() ?: 0f
    val maxMs: Float get() = samplesMs.maxOrNull() ?: 0f
    val avgMs: Float get() = if (samplesMs.isEmpty()) 0f else samplesMs.sum() / samplesMs.size
    val jitterMs: Float
        get() {
            if (samplesMs.size < 2) return 0f
            var total = 0f
            for (i in 1 until samplesMs.size) {
                total += abs(samplesMs[i] - samplesMs[i - 1])
            }
            return total / (samplesMs.size - 1)
        }
    val qualityLabel: String
        get() = when {
            samplesMs.isEmpty() -> "Waiting"
            currentMs < 20f && jitterMs < 8f -> "Smooth"
            currentMs < 45f && jitterMs < 18f -> "Good"
            else -> "Unstable"
        }
}
