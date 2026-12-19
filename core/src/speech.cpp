#include "speech.hpp"

#include <algorithm>
#include <cmath>

namespace radio {

bool Speech::observe(const Observation& measurement) {
    if (measurement.time % window) return false;
    frames[next] = {std::max(-50.f, measurement.level), measurement.width};
    next = (next + 1) % count;
    if (filled < count) ++filled;
    if (filled < count || measurement.time % (rate/2)) return false;

    float change = 0, width = 0, power = 0;
    int active = 0;
    auto previous = frames[next].amplitude;
    for (int i = 0; i < count; ++i) {
        const auto& tick = frames[(next + i) % count];
        change += std::abs(tick.amplitude - previous);
        previous = tick.amplitude;
        if (tick.amplitude <= -42.f) continue;
        width += tick.width;
        power += tick.width * tick.width;
        ++active;
    }
    last = 0;
    if (active) {
        width /= active;
        const float spread = std::sqrt(std::max(0.f, power / active - width * width));
        // Fit on the labelled morning broadcast, see docs/break-analysis.md.
        last = .31f * change / (count - 1) - .015f * width + .068f * spread;
    }
    return true;
}

} // namespace radio
