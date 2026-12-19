#pragma once

#include "audio.hpp"
#include <deque>

namespace radio {

// Fit a wall clock to each continuous stretch of audio. The first burst contains
// roughly 21 seconds delivered in under a second, so it cannot be timed from byte 0.
class AirClock {
public:
    void connect() { joining = true; }
    void observe(Frame start, Frame end, int64_t arrivalMs);
    int64_t at(Frame cursor) const;
    Frame position(int64_t utcMs) const;
    void discardBefore(Frame cursor);
private:
    struct Epoch {
        Frame start;
        int64_t offsetMs;
    };
    bool joining = true;
    std::deque<Epoch> epochs;
};

} // namespace radio
