#include "triton.hpp"

#include <algorithm>

namespace radio {
namespace {

constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

// The same synth ident opens and closes the regular block. A separately
// booked campaign can follow the second ident immediately before the news.
class SkyRadio final : public TritonDetector {
public:
    using TritonDetector::TritonDetector;

    const StationProfile& profile() const override {
        static const StationProfile data{"Sky Radio", skySignatures(), ms(365512), ms(371344),
                                         0, 0, ms(366133), ms(368739)};
        return data;
    }

    void connect(bool hasIcy) override {
        icy = hasIcy;
        lastSong = -1;
    }

    void title(Frame at, std::string_view text) override {
        if (at < latest) return;
        latest = at;
        if (text.empty()) {
            // The station also labels its 201 ms separators COMMERCIAL.
            // A late separator alone must not reopen a completed block.
            if (!icy && at > lastExit + 2 * rate) {
                breaks.begin(Content::ad, at - ms(100));
                lastSong = -1;
            }
        } else if (text.find(" - ") != text.npos) {
            finish(at);
            lastSong = at;
        }
    }

    void observe(Signal s, bool) override {
        if (s.cue == Cue::sky && s.score >= 390 && s.time - lastIdent > 3 * rate) {
            lastIdent = s.time;
            const auto start = s.time - rate;
            if (auto* ad = breaks.active(Content::ad)) {
                if (start - ad->begin > 3 * rate) {
                    closingIdent(start + ms(60), s.time);
                } else {
                    ad->begin = std::min(ad->begin, std::max<Frame>(0, start - ms(100)));
                    standalone = false;
                }
            } else if (lastSong >= 0) {
                breaks.begin(Content::ad, start - ms(100));
            }
            lastSong = -1;
        }
        observeSpot(s);
        if (const auto* ad = breaks.active(Content::ad))
            if (s.time - ad->begin > profile().longestAd + 20 * rate && canExpire(s.time))
                finish(s.time);
    }

private:
    bool icy = true;
    Frame lastIdent = -10 * rate;
};

} // namespace

std::unique_ptr<Detector> skyDetector(Breaks& target) {
    return std::make_unique<SkyRadio>(target);
}

} // namespace radio
