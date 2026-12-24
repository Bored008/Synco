package com.synco.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioFocusStateMachineTest {

    @Test
    fun focusLossMutesAndResumesWhenCompetingPlaybackStops() {
        val sm = AudioFocusStateMachine(duckGain = 0.25f)

        sm.onFocusLoss(monitoredActiveCount = 2)
        assertEquals(FocusGainState.MUTED, sm.state)
        assertEquals(0.0f, sm.effectiveGain(1.0f))

        // While 2 playbacks are still active, do not resume yet.
        assertFalse(sm.onPlaybackConfigChanged(monitoredActiveCount = 2))
        // If another playback starts, raise watermark and stay muted.
        assertFalse(sm.onPlaybackConfigChanged(monitoredActiveCount = 3))
        // When one stops (3 -> 2), schedule debounced resume.
        assertTrue(sm.onPlaybackConfigChanged(monitoredActiveCount = 2))
        // When all stop (0), schedule debounced resume.
        assertTrue(sm.onPlaybackConfigChanged(monitoredActiveCount = 0))

        // Regaining focus from MUTED must request buffer clear.
        assertTrue(sm.onFocusGain())
        assertEquals(FocusGainState.FULL, sm.state)
        assertEquals(1.0f, sm.effectiveGain(1.0f))
    }

    @Test
    fun transientCanDuckLowersVolumeWithoutMutingAndRestoresOnGain() {
        val sm = AudioFocusStateMachine(duckGain = 0.25f)

        sm.onFocusLossTransientCanDuck()
        assertEquals(FocusGainState.DUCKED, sm.state)
        assertEquals(0.25f, sm.effectiveGain(1.0f))
        assertEquals(0.125f, sm.effectiveGain(0.5f))

        // Ducking should not trigger playback-config resume logic.
        assertFalse(sm.onPlaybackConfigChanged(monitoredActiveCount = 0))

        // Restoring from DUCKED does not need to flush the PCM buffer.
        assertFalse(sm.onFocusGain())
        assertEquals(FocusGainState.FULL, sm.state)
        assertEquals(1.0f, sm.effectiveGain(1.0f))
    }

    @Test
    fun duckDoesNotOverrideFullMute() {
        val sm = AudioFocusStateMachine(duckGain = 0.25f)

        sm.onFocusLoss(monitoredActiveCount = 1)
        sm.onFocusLossTransientCanDuck()

        assertEquals(FocusGainState.MUTED, sm.state)
        assertEquals(0.0f, sm.effectiveGain(1.0f))
    }

    @Test
    fun requestResultDeniedMutesAndTracksActiveCount() {
        val sm = AudioFocusStateMachine()

        assertFalse(sm.onFocusRequestResult(granted = false, monitoredActiveCount = 1))
        assertEquals(FocusGainState.MUTED, sm.state)
        assertEquals(0.0f, sm.effectiveGain(1.0f))
        assertTrue(sm.onPlaybackConfigChanged(monitoredActiveCount = 0))

        assertTrue(sm.onFocusRequestResult(granted = true, monitoredActiveCount = 0))
        assertEquals(FocusGainState.FULL, sm.state)
        assertEquals(1.0f, sm.effectiveGain(1.0f))
    }

    @Test
    fun noisyAndDjSharingFlagsForceZeroGain() {
        val sm = AudioFocusStateMachine()
        assertEquals(0.0f, sm.effectiveGain(1.0f, mutedByNoisy = true))
        assertEquals(0.0f, sm.effectiveGain(1.0f, mutedByDjSharing = true))
    }

    @Test
    fun resetRestoresFullGainAndClearsWatermark() {
        val sm = AudioFocusStateMachine()
        sm.onFocusLoss(monitoredActiveCount = 3)
        sm.reset()
        assertEquals(FocusGainState.FULL, sm.state)
        assertEquals(0, sm.maxMonitoredPlaybacksDuringMute)
        assertEquals(1.0f, sm.effectiveGain(1.0f))
    }
}
