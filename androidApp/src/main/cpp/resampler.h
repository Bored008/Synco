#pragma once

#include <algorithm>
#include <cstddef>

namespace synco {

/**
 * Stereo linear resampler clamped to +/-0.5% for clock-drift compensation.
 * ratio > 1.0 speeds playback slightly (consumes input faster);
 * ratio < 1.0 slows playback slightly.
 */
class DriftResampler {
public:
    static constexpr double kMinRatio = 0.995;
    static constexpr double kMaxRatio = 1.005;

    void setRatio(double ratio) noexcept {
        ratio_ = std::clamp(ratio, kMinRatio, kMaxRatio);
    }

    double ratio() const noexcept {
        return ratio_;
    }

    void reset() noexcept {
        phase_ = 0.0;
        prevL_ = 0.0f;
        prevR_ = 0.0f;
        hasPrev_ = false;
    }

    /**
     * Produces outputFrames stereo frames from interleaved input buffer.
     * Returns the number of input stereo frames consumed.
     */
    size_t processStereo(
        const float* in,
        size_t inFrames,
        float* out,
        size_t outFrames
    ) noexcept {
        if (inFrames == 0 || outFrames == 0) return 0;

        if (!hasPrev_) {
            prevL_ = in[0];
            prevR_ = in[1];
            hasPrev_ = true;
        }

        size_t inIdx = 0;
        for (size_t i = 0; i < outFrames; ++i) {
            const float t = static_cast<float>(phase_);
            const float nextL = (inIdx < inFrames) ? in[inIdx * 2] : prevL_;
            const float nextR = (inIdx < inFrames) ? in[inIdx * 2 + 1] : prevR_;

            out[i * 2]     = prevL_ + (nextL - prevL_) * t;
            out[i * 2 + 1] = prevR_ + (nextR - prevR_) * t;

            phase_ += ratio_;
            while (phase_ >= 1.0) {
                phase_ -= 1.0;
                if (inIdx < inFrames) {
                    prevL_ = in[inIdx * 2];
                    prevR_ = in[inIdx * 2 + 1];
                    ++inIdx;
                } else {
                    return inIdx;
                }
            }
        }
        return inIdx;
    }

private:
    double ratio_{1.0};
    double phase_{0.0};
    float prevL_{0.0f};
    float prevR_{0.0f};
    bool hasPrev_{false};
};

} // namespace synco
