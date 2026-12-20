#include <jni.h>
#include <memory>
#include "oboe_player.h"

namespace {
std::unique_ptr<synco::OboePlayer> gPlayer;
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeStart(JNIEnv* /*env*/, jobject /*thiz*/) {
    if (!gPlayer) {
        gPlayer = std::make_unique<synco::OboePlayer>();
    }
    return gPlayer->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeStop(JNIEnv* /*env*/, jobject /*thiz*/) {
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
    if (!gPlayer || !pcm || length <= 0) return 0;
    jfloat* data = env->GetFloatArrayElements(pcm, nullptr);
    if (!data) return 0;
    const size_t written = gPlayer->enqueuePcm(data, static_cast<size_t>(length));
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    return static_cast<jint>(written);
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeSetDriftRatio(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jdouble ratio
) {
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
    if (gPlayer) {
        gPlayer->setGain(gain);
    }
}

JNIEXPORT void JNICALL
Java_com_synco_audio_NativeAudioBridge_nativeClearBuffer(JNIEnv* /*env*/, jobject /*thiz*/) {
    if (gPlayer) {
        gPlayer->clearBuffer();
    }
}

} // extern "C"
