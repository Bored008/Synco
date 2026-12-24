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
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setUsage(oboe::Usage::Game)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(kChannels)
        ->setSampleRate(kSampleRate)
        ->setDataCallback(this);

    oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK || !stream_) {
        LOGI("Exclusive Oboe open failed (%s); falling back to Shared", oboe::convertToText(result));
        builder.setSharingMode(oboe::SharingMode::Shared);
        result = builder.openStream(stream_);
    }
    if (result != oboe::Result::OK || !stream_) {
        LOGE("Failed to open Oboe stream: %s", oboe::convertToText(result));
        return false;
    }

    const int32_t framesPerBurst = stream_->getFramesPerBurst();
    if (framesPerBurst > 0) {
        stream_->setBufferSizeInFrames(framesPerBurst * 2);
    }

    const oboe::Result startResult = stream_->requestStart();
    if (startResult != oboe::Result::OK) {
        LOGE("Failed to start Oboe stream: %s", oboe::convertToText(startResult));
        stream_.reset();
        return false;
    }

    LOGI("Oboe stream started (%d Hz, %d ch, api=%s, sharing=%s, burst=%d, buf=%d)",
         stream_->getSampleRate(),
         stream_->getChannelCount(),
         oboe::convertToText(stream_->getAudioApi()),
         oboe::convertToText(stream_->getSharingMode()),
         framesPerBurst,
         stream_->getBufferSizeInFrames());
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
    clearRequested_.store(true, std::memory_order_release);
}

oboe::DataCallbackResult OboePlayer::onAudioReady(
    oboe::AudioStream* /*audioStream*/,
    void* audioData,
    int32_t numFrames
) {
    auto* out = static_cast<float*>(audioData);
    const size_t outFrames = static_cast<size_t>(std::max<int32_t>(numFrames, 0));
    const size_t outSamples = outFrames * kChannels;

    if (clearRequested_.exchange(false, std::memory_order_acquire)) {
        ringBuffer_.discard(ringBuffer_.availableRead());
        resampler_.reset();
    }

    const double ratio = targetRatio_.load(std::memory_order_acquire);
    resampler_.setRatio(ratio);

    // Peek slightly more than numFrames * ratio so the resampler never runs dry
    // mid-callback when ratio > 1.0, and discard only what it actually consumed.
    const size_t maxScratchFrames = scratch_.size() / kChannels;
    const size_t wantedFrames = std::min(
        maxScratchFrames,
        static_cast<size_t>(static_cast<double>(outFrames) * ratio) + 4
    );
    const size_t peekedSamples = ringBuffer_.peek(scratch_.data(), wantedFrames * kChannels);
    const size_t peekedFrames = peekedSamples / kChannels;

    if (peekedFrames == 0) {
        std::memset(out, 0, outSamples * sizeof(float));
        return oboe::DataCallbackResult::Continue;
    }

    const size_t consumedFrames = resampler_.processStereo(
        scratch_.data(),
        peekedFrames,
        out,
        outFrames
    );
    ringBuffer_.discard(consumedFrames * kChannels);

    const float g = gain_.load(std::memory_order_acquire);
    if (g != 1.0f) {
        for (size_t i = 0; i < outSamples; ++i) {
            out[i] *= g;
        }
    }

    return oboe::DataCallbackResult::Continue;
}

} // namespace synco
