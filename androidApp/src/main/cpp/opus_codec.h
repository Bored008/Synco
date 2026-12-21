#pragma once

#include <cstdint>
#include "wire_protocol.h"

#ifdef SYNCO_HAS_OPUS
struct OpusEncoder;
struct OpusDecoder;
#endif

namespace synco {

class OpusCodec {
public:
    static constexpr int32_t kDefaultBitrate = 128000;

    OpusCodec() = default;
    ~OpusCodec();

    OpusCodec(const OpusCodec&) = delete;
    OpusCodec& operator=(const OpusCodec&) = delete;

    static bool isUsingOpus();

    bool initEncoder(
        int32_t sampleRate = kSampleRate,
        int32_t channels = kChannels,
        int32_t bitrate = kDefaultBitrate
    );

    int32_t encode(
        const float* pcm,
        int32_t frameSize,
        uint8_t* outData,
        int32_t maxDataBytes
    );

    bool initDecoder(
        int32_t sampleRate = kSampleRate,
        int32_t channels = kChannels
    );

    int32_t decode(
        const uint8_t* data,
        int32_t len,
        float* outPcm,
        int32_t frameSize,
        bool decodeFec = false
    );

    int32_t decodePlc(float* outPcm, int32_t frameSize);

    void release();

    int32_t encoderChannels() const { return encoderChannels_; }
    int32_t decoderChannels() const { return decoderChannels_; }

private:
#ifdef SYNCO_HAS_OPUS
    OpusEncoder* encoder_ = nullptr;
    OpusDecoder* decoder_ = nullptr;
#endif
    int32_t encoderChannels_ = 0;
    int32_t decoderChannels_ = 0;
};

} // namespace synco
