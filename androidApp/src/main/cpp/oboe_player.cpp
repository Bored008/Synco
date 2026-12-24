#include "oboe_player.h"
#include "wire_protocol.h"
#include <android/log.h>
#include <algorithm>
#include <cstring>

#define LOG_TAG "SyncoAudio"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace synco {

namespace {
// ~341 ms of stereo float PCM capacity at 48 kHz (power of two).
constexpr size_t kRingBufferSamples = 32768;
constexpr size_t kScratchFrames = 2048;
} // namespace

OboePlayer::OboePlayer()
    : ringBuffer_(kRingBufferSamples),
      scratch_(kScratchFrames * kChannels, 0.0f) {}

OboePlayer::~OboePlayer() {
    stop();
}

bool OboePlayer::start() {
    if (stream_) return true;

    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Shared)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(kChannels)
        ->setSampleRate(kSampleRate)
        ->setDataCallback(this);

    const oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK || !stream_) {
        LOGE("Failed to open Oboe stream: %s", oboe::convertToText(result));
        return false;
    }

    const oboe::Result startResult = stream_->requestStart();
    if (startResult != oboe::Result::OK) {
        LOGE("Failed to start Oboe stream: %s", oboe::convertToText(startResult));
        stream_.reset();
        return false;
    }

    LOGI("Oboe stream started (%d Hz, %d ch)", stream_->getSampleRate(), stream_->getChannelCount());
    return true;
}

void OboePlayer::stop() {
    if (stream_) {
        stream_->stop();
        stream_->close();
        stream_.reset();
    }
    ringBuffer_.reset();
    resampler_.reset();
}

size_t OboePlayer::enqueuePcm(const float* samples, size_t sampleCount) {
    return ringBuffer_.write(samples, sampleCount);
}

size_t OboePlayer::bufferedSamples() const {
    return ringBuffer_.availableRead();
}

void OboePlayer::setDriftRatio(double ratio) {
    targetRatio_.store(std::clamp(ratio, DriftResampler::kMinRatio, DriftResampler::kMaxRatio),
                       std::memory_order_release);
}

void OboePlayer::setGain(float gain) {
    gain_.store(std::clamp(gain, 0.0f, 1.5f), std::memory_order_release);
}

void OboePlayer::clearBuffer() {
    ringBuffer_.reset();
    resampler_.reset();
}

oboe::DataCallbackResult OboePlayer::onAudioReady(
    oboe::AudioStream* /*audioStream*/,
    void* audioData,
    int32_t numFrames
) {
    auto* out = static_cast<float*>(audioData);
    const size_t outSamples = static_cast<size_t>(numFrames) * kChannels;

    const size_t readSamples = ringBuffer_.read(scratch_.data(), outSamples);
    if (readSamples < outSamples) {
        std::memset(scratch_.data() + readSamples, 0, (outSamples - readSamples) * sizeof(float));
    }

    resampler_.setRatio(targetRatio_.load(std::memory_order_acquire));
    resampler_.processStereo(scratch_.data(), static_cast<size_t>(numFrames), out,
                             static_cast<size_t>(numFrames));

    const float g = gain_.load(std::memory_order_acquire);
    if (g != 1.0f) {
        for (size_t i = 0; i < outSamples; ++i) {
            out[i] *= g;
        }
    }

    return oboe::DataCallbackResult::Continue;
}

} // namespace synco
