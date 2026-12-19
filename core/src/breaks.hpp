#pragma once

#include "engine.hpp"
#include "features.hpp"
#include <limits>

namespace radio {

constexpr Frame openEnd = std::numeric_limits<Frame>::max();
enum class Content { ad, news, talk, show, manual };
struct Break {
    Content type;
    Frame begin;
    Frame end = openEnd;
};

// Intervals use the decoded broadcast clock, never wall time. New detections may
// arrive several songs ahead of the listener, and the end may still be unknown.
class Breaks {
public:
    void begin(Content type, Frame at);
    void finish(Content type, Frame at);
    const Break* active(Content type) const;
    const Break* next(Frame at, Options options) const;
    const std::deque<Break>& entries() const { return intervals; }
    void discardBefore(Frame at);
private:
    std::deque<Break> intervals;
};

struct StationProfile {
    std::string name;
    Signatures signatures;
    Frame expectedAd, longestAd, expectedNews, expectedTalk;
};

class Detector {
public:
    explicit Detector(Breaks& target) : breaks(target) {}
    virtual ~Detector() = default;
    virtual void observe(Signal signal, bool programme) = 0;
    virtual const StationProfile& profile() const = 0;
protected:
    Breaks& breaks;
};

std::unique_ptr<Detector> detectorFor(std::string_view station, Breaks& target);

} // namespace radio
