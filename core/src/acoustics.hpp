#pragma once

#include "spectrum.hpp"

namespace radio {

enum class Cue { ster, guitar, ping, hour, half, weather, traffic, campaign, campaignEnd, radio10, sky, speech };

constexpr std::array<std::string_view, int(Cue::speech) + 1> cueNames{
    "ster", "guitar", "ping", "hour", "half", "weather", "traffic", "campaign", "campaignEnd", "radio10", "sky", "speech"
};

struct Observation {
    Frame time; // First sample after the measured window, relative to the connection timeline.
    float level, width;
    std::array<float, static_cast<int>(Cue::speech)> correlation;
};

struct Signature {
    Cue cue;
    std::vector<std::array<float, bands * 2>> pattern;

    Signature(Cue cue, std::span<const int8_t> rows);
    Frame length() const { return Frame(pattern.size()) * window; }
};
using Signatures = std::span<const Signature>;

Signatures npo2Signatures();
Signatures skySignatures();
Signatures radio10Signatures();

// Compare both 10 ms phases against 20 ms reference windows. Neither partial
// socket reads nor an arbitrary start frame should determine the correlation.
class Acoustics {
public:
    using Listener = std::function<void(const Observation&)>;
    explicit Acoustics(Signatures references);
    void feed(Audio samples, const Listener& observe);
private:
    struct Phase {
        std::vector<Spectrum> history;
        size_t next = 0, count = 0;
    };
    Signatures references;
    std::array<Phase, 2> phases;
    std::array<Stereo, window> buffer;
    int filled = 0;
    Frame head = 0;
    Observation analyse(const Spectrum& slice);
};

} // namespace radio
