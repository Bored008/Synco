#pragma once

#include "ring_buffer.h"
#include "resampler.h"
#include <oboe/Oboe.h>
#include <atomic>
#include <memory>

namespace synco {

class OboePlayer final : public oboe::AudioStreamDataCallback {
public:
    OboePlayer();
    ~OboePlayer() override;

    bool start();
    void stop();

    size_t enqueuePcm(const float* samples, size_t sampleCount);
    size_t bufferedSamples() const;
    void setDriftRatio(double ratio);
    void setGain(float gain);
    void clearBuffer();

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
    ) override;

private:
    std::shared_ptr<oboe::AudioStream> stream_;
    SpscRingBuffer ringBuffer_;
    DriftResampler resampler_;
    std::atomic<float> gain_{1.0f};
    std::atomic<double> targetRatio_{1.0};
    std::atomic<bool> clearRequested_{false};
    std::vector<float> scratch_;
};

} // namespace synco
