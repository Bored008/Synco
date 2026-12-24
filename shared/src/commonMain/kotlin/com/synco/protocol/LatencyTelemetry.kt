package com.synco.protocol

data class LatencyTelemetry(
    val samplesMs: List<Float> = emptyList(),
    val currentMs: Float = 0f,
    val driftUsPerSec: Double = 0.0,
    val isLocked: Boolean = false
) {
    val minMs: Float get() = samplesMs.minOrNull() ?: 0f
    val maxMs: Float get() = samplesMs.maxOrNull() ?: 0f
    val avgMs: Float get() = if (samplesMs.isEmpty()) 0f else samplesMs.sum() / samplesMs.size
}
