#include "opus_codec.h"

#ifdef SYNCO_HAS_OPUS
#include <opus.h>
#endif

namespace synco {

OpusCodec::~OpusCodec() {
    release();
}

bool OpusCodec::isUsingOpus() {
#ifdef SYNCO_HAS_OPUS
    return true;
#else
    return false;
#endif
}

bool OpusCodec::initEncoder(int32_t sampleRate, int32_t channels, int32_t bitrate) {
#ifdef SYNCO_HAS_OPUS
    if (sampleRate <= 0 || channels <= 0 || bitrate <= 0) return false;

    if (encoder_) {
        opus_encoder_destroy(encoder_);
        encoder_ = nullptr;
        encoderChannels_ = 0;
    }

    int err = OPUS_OK;
    OpusEncoder* enc = opus_encoder_create(sampleRate, channels, OPUS_APPLICATION_AUDIO, &err);
    if (err != OPUS_OK || !enc) {
        return false;
    }

    opus_encoder_ctl(enc, OPUS_SET_BITRATE(bitrate));
    opus_encoder_ctl(enc, OPUS_SET_INBAND_FEC(1));
    opus_encoder_ctl(enc, OPUS_SET_PACKET_LOSS_PERC(5));
    opus_encoder_ctl(enc, OPUS_SET_COMPLEXITY(5));
    opus_encoder_ctl(enc, OPUS_SET_DTX(0));

    encoder_ = enc;
    encoderChannels_ = channels;
    return true;
#else
    (void)sampleRate;
    (void)channels;
    (void)bitrate;
    return false;
#endif
}

int32_t OpusCodec::encode(
    const float* pcm,
    int32_t frameSize,
    uint8_t* outData,
    int32_t maxDataBytes
) {
#ifdef SYNCO_HAS_OPUS
    if (!encoder_ || !pcm || !outData || frameSize <= 0 || maxDataBytes <= 0) {
        return -1;
    }
    return opus_encode_float(encoder_, pcm, frameSize, outData, maxDataBytes);
#else
    (void)pcm;
    (void)frameSize;
    (void)outData;
    (void)maxDataBytes;
    return -1;
#endif
}

bool OpusCodec::initDecoder(int32_t sampleRate, int32_t channels) {
#ifdef SYNCO_HAS_OPUS
    if (sampleRate <= 0 || channels <= 0) return false;

    if (decoder_) {
        opus_decoder_destroy(decoder_);
        decoder_ = nullptr;
        decoderChannels_ = 0;
    }

    int err = OPUS_OK;
    OpusDecoder* dec = opus_decoder_create(sampleRate, channels, &err);
    if (err != OPUS_OK || !dec) {
        return false;
    }

    decoder_ = dec;
    decoderChannels_ = channels;
    return true;
#else
    (void)sampleRate;
    (void)channels;
    return false;
#endif
}

int32_t OpusCodec::decode(
    const uint8_t* data,
    int32_t len,
    float* outPcm,
    int32_t frameSize,
    bool decodeFec
) {
#ifdef SYNCO_HAS_OPUS
    if (!decoder_ || !data || len <= 0 || !outPcm || frameSize <= 0) {
        return -1;
    }
    return opus_decode_float(decoder_, data, len, outPcm, frameSize, decodeFec ? 1 : 0);
#else
    (void)data;
    (void)len;
    (void)outPcm;
    (void)frameSize;
    (void)decodeFec;
    return -1;
#endif
}

int32_t OpusCodec::decodePlc(float* outPcm, int32_t frameSize) {
#ifdef SYNCO_HAS_OPUS
    if (!decoder_ || !outPcm || frameSize <= 0) {
        return -1;
    }
    return opus_decode_float(decoder_, nullptr, 0, outPcm, frameSize, 0);
#else
    (void)outPcm;
    (void)frameSize;
    return -1;
#endif
}

void OpusCodec::release() {
#ifdef SYNCO_HAS_OPUS
    if (encoder_) {
        opus_encoder_destroy(encoder_);
        encoder_ = nullptr;
    }
    if (decoder_) {
        opus_decoder_destroy(decoder_);
        decoder_ = nullptr;
    }
#endif
    encoderChannels_ = 0;
    decoderChannels_ = 0;
}

} // namespace synco
