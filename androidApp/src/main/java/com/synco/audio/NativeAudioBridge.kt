package com.synco.audio

object NativeAudioBridge {
    private var loaded = false

    init {
        loaded = try {
            System.loadLibrary("synco_audio")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isAvailable(): Boolean = loaded

    external fun nativeStart(): Boolean
    external fun nativeStop()
    external fun nativeEnqueuePcm(pcm: FloatArray, length: Int): Int
    external fun nativeSetDriftRatio(ratio: Double)
    external fun nativeSetGain(gain: Float)
    external fun nativeClearBuffer()
}
