#pragma once

#include <cstdint>
#include <cstddef>

namespace synco {

constexpr uint16_t kControlPort = 49152;
constexpr uint16_t kSyncPort = 49153;
constexpr uint16_t kAudioPort = 49154;

constexpr uint32_t kSyncMagic = 0x53594E43u; // "SYNC"
constexpr uint16_t kAudioMagic = 0x4155u;    // "AU"
constexpr uint8_t  kProtocolVersion = 1u;

constexpr size_t kSyncPacketBytes = 32;
constexpr size_t kAudioHeaderBytes = 20;
constexpr size_t kMaxUdpPayloadBytes = 1500;

constexpr int32_t kSampleRate = 48000;
constexpr int32_t kChannels = 2;
constexpr int32_t kFrameMs = 10;
constexpr int32_t kFrameSamples = (kSampleRate * kFrameMs) / 1000; // 480

constexpr uint8_t kFlagKeyframe = 1u << 0;
constexpr uint8_t kFlagSilence  = 1u << 1;

struct SyncPacket {
    uint32_t magic;
    uint32_t seq;
    int64_t t1ClientSendUs;
    int64_t t2HostRecvUs;
    int64_t t3HostSendUs;
};

struct AudioHeader {
    uint16_t magic;
    uint8_t version;
    uint8_t flags;
    uint32_t seq;
    int64_t targetPlayTimeUs;
    uint16_t payloadLen;
    uint16_t frameDurationSamples;
};

} // namespace synco
