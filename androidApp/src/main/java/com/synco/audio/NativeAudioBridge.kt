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
    external fun nativeGetBufferedSamples(): Int
    external fun nativeSetDriftRatio(ratio: Double)
    external fun nativeSetGain(gain: Float)
    external fun nativeClearBuffer()

    external fun nativeIsUsingOpus(): Boolean
    external fun nativeInitEncoder(
        sampleRate: Int = 48_000,
        channels: Int = 2,
        bitrate: Int = 128_000,
    ): Boolean
    external fun nativeEncode(pcm: FloatArray, frameSize: Int, outData: ByteArray): Int
    external fun nativeInitDecoder(sampleRate: Int = 48_000, channels: Int = 2): Boolean
    external fun nativeDecode(
        data: ByteArray,
        length: Int,
        outPcm: FloatArray,
        frameSize: Int,
        decodeFec: Boolean = false,
    ): Int
    external fun nativeDecodePlc(outPcm: FloatArray, frameSize: Int): Int
    external fun nativeRelease()
}
