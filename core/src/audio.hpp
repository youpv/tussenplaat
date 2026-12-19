#pragma once

#include <cstdint>
#include <functional>
#include <span>
#include <string>
#include <string_view>
#include <vector>

#include "../vendor/minimp3/minimp3.h"

namespace radio {
constexpr int rate = 48000;
using Frame = int64_t;
struct Stereo {
    int16_t left, right;
};
static_assert(sizeof(Stereo) == 4);
using Bytes = std::span<const uint8_t>;
using Audio = std::span<const Stereo>;
using Samples = std::vector<Stereo>;

// Two live MP3 encoders can start on different packet boundaries. Return only
// the audio preceding the primary stream, or nothing if the alignment is unsure.
Audio earlierAudio(Audio history, Audio primary);

class Mp3 {
public:
    using Packet = std::function<void(Bytes, int, int)>;
    explicit Mp3(int initialPhase = 0) : phase(initialPhase) {}
    // On a socket, keep incomplete frames until the next call. Flush only at EOF.
    Samples decode(Bytes data, bool eof = false, const Packet& onPacket = {});
    size_t pendingBytes() const { return pending.size(); }
private:
    mp3dec_t decoder{};
    std::vector<uint8_t> pending;
    int phase = 0;
    Stereo previous{};
};

class Icy {
public:
    explicit Icy(size_t interval = 0) : interval(interval), remaining(interval) {}
    void feed(Bytes data, const std::function<void(Bytes)>& onAudio,
              const std::function<void(std::string)>& onTitle);
private:
    size_t interval, remaining, metadataBytes = 0;
    std::string metadata;
};

} // namespace radio
