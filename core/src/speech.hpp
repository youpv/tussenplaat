#pragma once

#include "acoustics.hpp"

namespace radio {

// A 3 s window of non-overlapping 20 ms measurements, updated twice per second.
// Scores also rise for interviews, reports and adverts. They only measure speech.
class Speech {
public:
    bool observe(const Observation& measurement);
    float score() const { return last; }
    void reset() { *this = {}; }
private:
    struct Levels { float amplitude, width; };
    static constexpr int count = 3 * rate / window;
    std::array<Levels, count> frames{};
    int next = 0, filled = 0;
    float last = 0;
};

} // namespace radio
