#include "breaks.hpp"
#include <algorithm>

namespace radio {

void Breaks::begin(Content type, Frame at) {
    if (!active(type)) intervals.push_back({type, std::max<Frame>(0, at)});
}

void Breaks::finish(Content type, Frame at) {
    for (auto it = intervals.rbegin(); it != intervals.rend(); ++it) {
        if (it->type == type && it->end == openEnd) {
            it->end = std::max(it->begin, at);
            return;
        }
    }
}

const Break* Breaks::active(Content type) const {
    for (auto it = intervals.rbegin(); it != intervals.rend(); ++it)
        if (it->type == type && it->end == openEnd) return &*it;
    return nullptr;
}

const Break* Breaks::next(Frame at, Options options) const {
    const Break* first = nullptr;
    for (const auto& part : intervals) {
        if (part.end <= at || part.begin == part.end) continue;
        const bool enabled = part.type == Content::ad ? options.skipAds :
                             part.type == Content::news ? options.skipNews : options.skipTalk;
        if (enabled && (!first || part.begin < first->begin)) first = &part;
    }
    return first;
}

void Breaks::discardBefore(Frame at) {
    while (!intervals.empty() && intervals.front().end <= at) intervals.pop_front();
}

} // namespace radio
