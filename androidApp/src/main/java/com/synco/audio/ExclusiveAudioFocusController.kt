package com.synco.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper

/**
 * Shared Android audio-focus, ducking, and debounced auto-resume controller used by both
 * HostAudioService (remote DJ playback) and ListenerAudioService.
 */
class ExclusiveAudioFocusController(
    context: Context,
    private val isActive: () -> Boolean,
    private val isEnabled: () -> Boolean,
    private val onStateChanged: (state: FocusGainState, shouldClearBuffer: Boolean) -> Unit,
) {
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val stateMachine = AudioFocusStateMachine()

    private var focusRequest: AudioFocusRequest? = null
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var playbackCallbackRegistered = false

    private val resumeFocusRunnable = Runnable {
        if (isActive() && isEnabled() && stateMachine.state == FocusGainState.MUTED) {
            requestFocus()
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val shouldClearBuffer: Boolean
        val newState: FocusGainState
        synchronized(lock) {
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    cancelPendingResume()
                    stateMachine.onFocusLoss(countMonitoredActivePlaybacks())
                    shouldClearBuffer = false
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    cancelPendingResume()
                    stateMachine.onFocusLossTransient(countMonitoredActivePlaybacks())
                    shouldClearBuffer = false
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    cancelPendingResume()
                    stateMachine.onFocusLossTransientCanDuck()
                    shouldClearBuffer = false
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    cancelPendingResume()
                    shouldClearBuffer = stateMachine.onFocusGain()
                }
                else -> return@OnAudioFocusChangeListener
            }
            newState = stateMachine.state
        }
        onStateChanged(newState, shouldClearBuffer)
    }

    val state: FocusGainState
        get() = synchronized(lock) { stateMachine.state }

    fun effectiveGain(
        baseGain: Float,
        mutedByNoisy: Boolean = false,
        mutedByDjSharing: Boolean = false,
    ): Float = synchronized(lock) {
        stateMachine.effectiveGain(
            baseGain = baseGain,
            mutedByNoisy = mutedByNoisy,
            mutedByDjSharing = mutedByDjSharing,
        )
    }

    fun requestFocus(): Boolean {
        val am = audioManager ?: return false
        val result = am.requestAudioFocus(getOrCreateFocusRequest())
        val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val shouldClearBuffer: Boolean
        val newState: FocusGainState
        synchronized(lock) {
            if (granted) {
                cancelPendingResume()
            }
            shouldClearBuffer = stateMachine.onFocusRequestResult(
                granted = granted,
                monitoredActiveCount = if (granted) 0 else countMonitoredActivePlaybacks(am),
            )
            newState = stateMachine.state
        }
        onStateChanged(newState, shouldClearBuffer)
        return granted
    }

    fun registerPlaybackCallbackIfNeeded() {
        if (!isActive() || !isEnabled()) return
        val am = audioManager ?: return
        synchronized(lock) {
            if (playbackCallbackRegistered) return
            val callback = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                    handlePlaybackConfigChanged(configs)
                }
            }
            am.registerAudioPlaybackCallback(callback, mainHandler)
            playbackCallback = callback
            playbackCallbackRegistered = true
        }
    }

    fun release() {
        cancelPendingResume()
        unregisterPlaybackCallback()
        abandonFocus()
        synchronized(lock) {
            stateMachine.reset()
        }
    }

    fun clearMuteAndAbandon() {
        cancelPendingResume()
        unregisterPlaybackCallback()
        abandonFocus()
        val newState: FocusGainState
        synchronized(lock) {
            stateMachine.reset()
            newState = stateMachine.state
        }
        onStateChanged(newState, false)
    }

    fun cancelPendingResume() {
        mainHandler.removeCallbacks(resumeFocusRunnable)
    }

    private fun getOrCreateFocusRequest(): AudioFocusRequest = synchronized(lock) {
        focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
            .build()
            .also { focusRequest = it }
    }

    private fun abandonFocus() {
        val am = audioManager
        val req = synchronized(lock) {
            val current = focusRequest
            focusRequest = null
            current
        }
        if (am != null && req != null) {
            runCatching { am.abandonAudioFocusRequest(req) }
        }
    }

    private fun unregisterPlaybackCallback() {
        val am = audioManager
        val callback = synchronized(lock) {
            if (!playbackCallbackRegistered) return
            playbackCallbackRegistered = false
            val current = playbackCallback
            playbackCallback = null
            current
        }
        if (am != null && callback != null) {
            runCatching { am.unregisterAudioPlaybackCallback(callback) }
        }
    }

    private fun handlePlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
        if (!isActive() || !isEnabled()) {
            cancelPendingResume()
            return
        }
        val monitoredCount = configs.count { it.audioAttributes?.usage in MONITORED_AUDIO_USAGES }
        val shouldSchedule = synchronized(lock) {
            stateMachine.onPlaybackConfigChanged(monitoredCount)
        }
        if (shouldSchedule) {
            scheduleFocusResume()
        } else {
            cancelPendingResume()
        }
    }

    private fun countMonitoredActivePlaybacks(am: AudioManager? = audioManager): Int {
        val configs = am?.activePlaybackConfigurations ?: return 0
        return configs.count { it.audioAttributes?.usage in MONITORED_AUDIO_USAGES }
    }

    private fun scheduleFocusResume() {
        mainHandler.removeCallbacks(resumeFocusRunnable)
        mainHandler.postDelayed(resumeFocusRunnable, FOCUS_RESUME_DEBOUNCE_MS)
    }

    companion object {
        private const val FOCUS_RESUME_DEBOUNCE_MS = 600L
        private val MONITORED_AUDIO_USAGES = setOf(
            AudioAttributes.USAGE_MEDIA,
            AudioAttributes.USAGE_GAME,
            AudioAttributes.USAGE_VOICE_COMMUNICATION,
            AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
            AudioAttributes.USAGE_ALARM,
        )
    }
}
