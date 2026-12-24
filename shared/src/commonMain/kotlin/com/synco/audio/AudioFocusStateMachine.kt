package com.synco.audio

enum class FocusGainState {
    FULL,
    DUCKED,
    MUTED,
}

/**
 * Pure state machine governing exclusive audio focus, ducking for notifications,
 * and debounced auto-resume once competing playbacks stop.
 */
class AudioFocusStateMachine(
    val duckGain: Float = DEFAULT_DUCK_GAIN,
) {
    var state: FocusGainState = FocusGainState.FULL
        private set

    var maxMonitoredPlaybacksDuringMute: Int = 0
        private set

    /**
     * Returns true when playback was previously muted and callers should flush
     * stale buffered PCM before unmuting.
     */
    fun onFocusGain(): Boolean {
        val shouldClearBuffer = state == FocusGainState.MUTED
        state = FocusGainState.FULL
        maxMonitoredPlaybacksDuringMute = 0
        return shouldClearBuffer
    }

    fun onFocusLoss(monitoredActiveCount: Int) {
        state = FocusGainState.MUTED
        maxMonitoredPlaybacksDuringMute = maxOf(maxMonitoredPlaybacksDuringMute, monitoredActiveCount)
    }

    fun onFocusLossTransient(monitoredActiveCount: Int) {
        state = FocusGainState.MUTED
        maxMonitoredPlaybacksDuringMute = maxOf(maxMonitoredPlaybacksDuringMute, monitoredActiveCount)
    }

    /**
     * Lowers playback volume for transient ducking (notifications, navigation).
     * Never lifts a full mute so a notification cannot unmute over another media app.
     */
    fun onFocusLossTransientCanDuck() {
        if (state != FocusGainState.MUTED) {
            state = FocusGainState.DUCKED
        }
    }

    /**
     * Applies the result of requesting AUDIOFOCUS_GAIN.
     * Returns true if callers should clear stale buffered PCM before unmuting.
     */
    fun onFocusRequestResult(granted: Boolean, monitoredActiveCount: Int): Boolean {
        return if (granted) {
            onFocusGain()
        } else {
            state = FocusGainState.MUTED
            maxMonitoredPlaybacksDuringMute = maxOf(maxMonitoredPlaybacksDuringMute, monitoredActiveCount)
            false
        }
    }

    /**
     * Evaluates an AudioPlaybackCallback update.
     * Returns true when callers should schedule a debounced focus re-request.
     */
    fun onPlaybackConfigChanged(monitoredActiveCount: Int): Boolean {
        if (state != FocusGainState.MUTED) return false
        if (monitoredActiveCount > maxMonitoredPlaybacksDuringMute) {
            maxMonitoredPlaybacksDuringMute = monitoredActiveCount
            return false
        }
        return monitoredActiveCount == 0 || monitoredActiveCount < maxMonitoredPlaybacksDuringMute
    }

    fun effectiveGain(
        baseGain: Float,
        mutedByNoisy: Boolean = false,
        mutedByDjSharing: Boolean = false,
    ): Float {
        if (mutedByNoisy || mutedByDjSharing || state == FocusGainState.MUTED) {
            return 0.0f
        }
        val clampedBase = baseGain.coerceAtLeast(0.0f)
        return if (state == FocusGainState.DUCKED) {
            clampedBase * duckGain
        } else {
            clampedBase
        }
    }

    fun reset() {
        state = FocusGainState.FULL
        maxMonitoredPlaybacksDuringMute = 0
    }

    companion object {
        const val DEFAULT_DUCK_GAIN = 0.25f
    }
}
