#pragma once

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <vector>
#include <algorithm>
#include <cstring>

namespace synco {

/**
 * Lock-free single-producer / single-consumer ring buffer for interleaved PCM float samples.
 * Capacity must be a power of two for fast wraparound.
 */
class SpscRingBuffer {
public:
    explicit SpscRingBuffer(size_t capacitySamples)
        : capacity_(nextPowerOfTwo(std::max<size_t>(capacitySamples, 1024))),
          mask_(capacity_ - 1),
          buffer_(capacity_, 0.0f) {}

    size_t write(const float* src, size_t count) noexcept {
        const size_t w = writeIndex_.load(std::memory_order_relaxed);
        const size_t r = readIndex_.load(std::memory_order_acquire);
        const size_t free = capacity_ - (w - r);
        const size_t toWrite = std::min(count, free);

        for (size_t i = 0; i < toWrite; ++i) {
            buffer_[(w + i) & mask_] = src[i];
        }
        writeIndex_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    size_t read(float* dst, size_t count) noexcept {
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t avail = w - r;
        const size_t toRead = std::min(count, avail);

        for (size_t i = 0; i < toRead; ++i) {
            dst[i] = buffer_[(r + i) & mask_];
        }
        readIndex_.store(r + toRead, std::memory_order_release);
        return toRead;
    }

    size_t peek(float* dst, size_t count) const noexcept {
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t avail = w - r;
        const size_t toRead = std::min(count, avail);

        for (size_t i = 0; i < toRead; ++i) {
            dst[i] = buffer_[(r + i) & mask_];
        }
        return toRead;
    }

    void discard(size_t count) noexcept {
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t toDiscard = std::min(count, w - r);
        readIndex_.store(r + toDiscard, std::memory_order_release);
    }

    size_t availableRead() const noexcept {
        return writeIndex_.load(std::memory_order_acquire) -
               readIndex_.load(std::memory_order_relaxed);
    }

    void reset() noexcept {
        readIndex_.store(0, std::memory_order_release);
        writeIndex_.store(0, std::memory_order_release);
    }

private:
    static size_t nextPowerOfTwo(size_t v) noexcept {
        size_t p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    const size_t capacity_;
    const size_t mask_;
    std::vector<float> buffer_;
    std::atomic<size_t> writeIndex_{0};
    std::atomic<size_t> readIndex_{0};
};

} // namespace synco
