#include "clock.hpp"

namespace radio {

static int64_t millis(Frame frame) { return frame * 1000 / rate; }

void AirClock::observe(Frame start, Frame end, int64_t arrivalMs) {
    if (end <= start) return;
    auto offset = arrivalMs - millis(end);
    if (joining || epochs.empty()) {
        epochs.push_back({start, offset});
        joining = false;
    } else {
        // Queueing or a stalled read can delay arrival, never make audio arrive earlier.
        auto& current = epochs.back();
        if (offset < current.offsetMs) current.offsetMs = offset;
    }
}

int64_t AirClock::at(Frame cursor) const {
    for (auto it = epochs.rbegin(); it != epochs.rend(); ++it)
        if (it->start <= cursor) return it->offsetMs + millis(cursor);
    return 0;
}

Frame AirClock::position(int64_t utcMs) const {
    // If a schedule boundary fell in a gap in reception, the first packet
    // after that gap is the nearest possible point to resume.
    for (auto it = epochs.begin(); it != epochs.end(); ++it) {
        const auto frame = (utcMs - it->offsetMs) * rate / 1000;
        if (it + 1 == epochs.end() || frame < (it + 1)->start)
            return std::max(it->start, frame);
    }
    return 0;
}

void AirClock::discardBefore(Frame cursor) {
    while (epochs.size() > 1 && epochs[1].start <= cursor) epochs.pop_front();
}

} // namespace radio
