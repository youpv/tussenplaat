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
    Break* active(Content type);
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
    Frame queueAd = 0;
    Frame beforeHourAd = 0;
    Frame afterHourAd = 0;

    Frame adDuration(int64_t startMs, bool queue) const {
        // Dutch local time and UTC have the same minute within an hour.
        if (beforeHourAd && startMs % 3'600'000 >= 50 * 60'000) return beforeHourAd;
        if (afterHourAd && startMs % 3'600'000 < 10 * 60'000) return afterHourAd;
        return queue && queueAd ? queueAd : expectedAd;
    }
};

class Detector {
public:
    explicit Detector(Breaks& target) : breaks(target) {}
    virtual ~Detector() = default;
    virtual void connect(bool /* hasIcy */) {}
    virtual void title(Frame, std::string_view) {}
    virtual void commercial(Frame at, Frame /* duration */) { title(at, {}); }
    virtual void observe(Signal signal, bool programme) = 0;
    virtual const StationProfile& profile() const = 0;
protected:
    Breaks& breaks;
};

std::unique_ptr<Detector> radio10Detector(Breaks& target);
std::unique_ptr<Detector> skyDetector(Breaks& target);
std::unique_ptr<Detector> detectorFor(std::string_view station, Breaks& target);

} // namespace radio
