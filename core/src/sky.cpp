#include "breaks.hpp"

#include <algorithm>

namespace radio {
namespace {

#include "sky.inc"

constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

// The same synth ident opens and closes the break. The 0.8 s reference
// begins 0.2 s into it. On 19/20 December the four pairs were 360.271,
// 371.344, 364.890 and 366.133 s apart. News follows the *closing* ident.
class SkyRadio final : public Detector {
public:
    using Detector::Detector;

    const StationProfile& profile() const override {
        static const Signature signatures[] = {{Cue::sky, skyShape}};
        static const StationProfile data{"Sky Radio", signatures, ms(365512), ms(371344),
                                         0, 0, ms(366133), ms(368739)};
        return data;
    }

    void connect(bool hasIcy) override {
        icy = hasIcy;
        heardSong = false;
    }

    void title(Frame at, std::string_view text) override {
        if (at < latest) return; // a delayed sideband event from earlier in the buffer
        latest = at;
        if (text.empty()) {
            // In the sideband feed only an explicit commercial produces an
            // empty title. Unlike ICY this also works on a mid-spot join.
            if (!icy && at > lastExit + 2 * rate) {
                breaks.begin(Content::ad, std::max<Frame>(0, at - ms(100)));
                heardSong = false;
            }
        } else if (text.find(" - ") != text.npos) {
            breaks.finish(Content::ad, at);
            heardSong = true;
        }
    }

    void observe(Signal s, bool) override {
        if (s.cue == Cue::sky && s.score >= 390 && s.time - lastIdent > 3 * rate) {
            lastIdent = s.time;
            const auto start = s.time - rate;
            if (auto* ad = breaks.active(Content::ad)) {
                // A COMMERCIAL event can precede the end of the opening jingle.
                if (start - ad->begin > 3 * rate) {
                    breaks.finish(Content::ad, start + ms(60));
                    lastExit = start;
                } else {
                    ad->begin = std::min(ad->begin, std::max<Frame>(0, start - ms(100)));
                }
            } else if (heardSong) {
                breaks.begin(Content::ad, std::max<Frame>(0, start - ms(100)));
            }
            heardSong = false;
        }
        // Lost sideband and a missed exit must not keep the station parked.
        if (const auto* ad = breaks.active(Content::ad))
            if (s.time - ad->begin > profile().longestAd + 20 * rate)
                breaks.finish(Content::ad, s.time);
    }

private:
    bool icy = true, heardSong = false;
    Frame latest = -1, lastIdent = -10 * rate, lastExit = -10 * rate;
};

} // namespace

std::unique_ptr<Detector> skyDetector(Breaks& target) {
    return std::make_unique<SkyRadio>(target);
}

} // namespace radio
