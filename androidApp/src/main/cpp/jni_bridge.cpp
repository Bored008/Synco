#include <jni.h>
#include <cstdint>
#include <memory>
#include <mutex>
#include "oboe_player.h"
#include "opus_codec.h"

namespace {
std::mutex gPlayerMutex;
std::unique_ptr<synco::OboePlayer> gPlayer;
std::mutex gEncoderMutex;
std::mutex gDecoderMutex;
std::unique_ptr<synco::OpusCodec> gOpus;

synco::OpusCodec& ensureOpusLocked() {
    if (!gOpus) {
        gOpus = std::make_unique<synco::OpusCodec>();
    }
    return *gOpus;
}
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeStart(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (!gPlayer) {
        gPlayer = std::make_unique<synco::OboePlayer>();
    }
    return gPlayer->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeStop(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (gPlayer) {
        gPlayer->stop();
        gPlayer.reset();
    }
}

JNIEXPORT jint JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeEnqueuePcm(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray pcm,
    jint length
) {
    if (!pcm || length <= 0) return 0;
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (!gPlayer) return 0;
    jfloat* data = env->GetFloatArrayElements(pcm, nullptr);
    if (!data) return 0;
    const size_t written = gPlayer->enqueuePcm(data, static_cast<size_t>(length));
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    return static_cast<jint>(written);
}

JNIEXPORT jint JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeGetBufferedSamples(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (!gPlayer) return 0;
    return static_cast<jint>(gPlayer->bufferedSamples());
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeSetDriftRatio(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jdouble ratio
) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (gPlayer) {
        gPlayer->setDriftRatio(ratio);
    }
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeSetGain(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jfloat gain
) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (gPlayer) {
        gPlayer->setGain(gain);
    }
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeClearBuffer(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::lock_guard<std::mutex> lock(gPlayerMutex);
    if (gPlayer) {
        gPlayer->clearBuffer();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeIsUsingOpus(JNIEnv* /*env*/, jobject /*thiz*/) {
    return synco::OpusCodec::isUsingOpus() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeInitEncoder(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint sampleRate,
    jint channels,
    jint bitrate
) {
    std::scoped_lock lock(gEncoderMutex, gDecoderMutex);
    return ensureOpusLocked().initEncoder(sampleRate, channels, bitrate) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeEncode(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray pcm,
    jint frameSize,
    jbyteArray outData
) {
    if (!pcm || !outData || frameSize <= 0) return -1;
    std::lock_guard<std::mutex> lock(gEncoderMutex);
    if (!gOpus) return -1;
    const jint channels = gOpus->encoderChannels();
    if (channels <= 0 ||
        static_cast<int64_t>(env->GetArrayLength(pcm)) < static_cast<int64_t>(frameSize) * channels) {
        return -1;
    }

    const jint maxBytes = env->GetArrayLength(outData);
    if (maxBytes <= 0) return -1;

    jfloat* pcmPtr = env->GetFloatArrayElements(pcm, nullptr);
    if (!pcmPtr) return -1;
    jbyte* outPtr = env->GetByteArrayElements(outData, nullptr);
    if (!outPtr) {
        env->ReleaseFloatArrayElements(pcm, pcmPtr, JNI_ABORT);
        return -1;
    }

    const int32_t encodedBytes = gOpus->encode(
        pcmPtr,
        frameSize,
        reinterpret_cast<uint8_t*>(outPtr),
        maxBytes
    );

    env->ReleaseFloatArrayElements(pcm, pcmPtr, JNI_ABORT);
    env->ReleaseByteArrayElements(outData, outPtr, encodedBytes > 0 ? 0 : JNI_ABORT);
    return encodedBytes;
}

JNIEXPORT jboolean JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeInitDecoder(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint sampleRate,
    jint channels
) {
    std::scoped_lock lock(gEncoderMutex, gDecoderMutex);
    return ensureOpusLocked().initDecoder(sampleRate, channels) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeDecode(
    JNIEnv* env,
    jobject /*thiz*/,
    jbyteArray data,
    jint length,
    jfloatArray outPcm,
    jint frameSize,
    jboolean decodeFec
) {
    if (!data || !outPcm || length <= 0 || frameSize <= 0) return -1;
    if (length > env->GetArrayLength(data)) return -1;
    std::lock_guard<std::mutex> lock(gDecoderMutex);
    if (!gOpus) return -1;
    const jint channels = gOpus->decoderChannels();
    if (channels <= 0 ||
        static_cast<int64_t>(env->GetArrayLength(outPcm)) < static_cast<int64_t>(frameSize) * channels) {
        return -1;
    }

    jbyte* inPtr = env->GetByteArrayElements(data, nullptr);
    if (!inPtr) return -1;
    jfloat* pcmPtr = env->GetFloatArrayElements(outPcm, nullptr);
    if (!pcmPtr) {
        env->ReleaseByteArrayElements(data, inPtr, JNI_ABORT);
        return -1;
    }

    const int32_t decodedSamples = gOpus->decode(
        reinterpret_cast<const uint8_t*>(inPtr),
        length,
        pcmPtr,
        frameSize,
        decodeFec == JNI_TRUE
    );

    env->ReleaseByteArrayElements(data, inPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(outPcm, pcmPtr, decodedSamples > 0 ? 0 : JNI_ABORT);
    return decodedSamples;
}

JNIEXPORT jint JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeDecodePlc(
    JNIEnv* env,
    jobject /*thiz*/,
    jfloatArray outPcm,
    jint frameSize
) {
    if (!outPcm || frameSize <= 0) return -1;
    std::lock_guard<std::mutex> lock(gDecoderMutex);
    if (!gOpus) return -1;
    const jint channels = gOpus->decoderChannels();
    if (channels <= 0 ||
        static_cast<int64_t>(env->GetArrayLength(outPcm)) < static_cast<int64_t>(frameSize) * channels) {
        return -1;
    }

    jfloat* pcmPtr = env->GetFloatArrayElements(outPcm, nullptr);
    if (!pcmPtr) return -1;

    const int32_t decodedSamples = gOpus->decodePlc(pcmPtr, frameSize);

    env->ReleaseFloatArrayElements(outPcm, pcmPtr, decodedSamples > 0 ? 0 : JNI_ABORT);
    return decodedSamples;
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeRelease(JNIEnv* /*env*/, jobject /*thiz*/) {
    std::scoped_lock lock(gEncoderMutex, gDecoderMutex);
    if (gOpus) {
        gOpus->release();
        gOpus.reset();
    }
}

} // extern "C"
