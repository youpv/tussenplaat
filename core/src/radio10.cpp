#include "breaks.hpp"

#include <algorithm>
#include <cstdlib>

namespace radio {
namespace {

#include "radio10.inc"

constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

// StreamTheWorld sends explicit empty StreamTitle fields around the spots.
// An ordinary zero-byte ICY packet never calls title(). On 19 December the
// same two notes marked both edges. A second empty field alone did not mark
// the end: that also happened between the ads for Kwantum and Johma.
class Radio10 final : public Detector {
public:
    using Detector::Detector;
    const StationProfile& profile() const override {
        static const Signature signatures[] = {{Cue::radio10, tenShape}};
        static const StationProfile data{"Radio 10", signatures, ms(185965), 0, 0, 0, 0,
                                         ms(305610), ms(232180)};
        return data;
    }

    void title(Frame at, std::string_view text) override {
        if (!text.empty()) {
            if (text.find(" - ") != text.npos) {
                breaks.finish(Content::ad, at);
                lastSong = at;
                blank = ident = -10 * rate;
            }
            return;
        }
        // After the news there is no intervening song. Both openings on
        // either side of the 16:00 bulletin sent two consecutive blank
        // title fields, one 16 kB ICY interval apart. The exit sent one.
        paired = std::abs(at - blank - rate) <= ms(80);
        blank = at;
        checkBoundary();
    }

    void observe(Signal s, bool) override {
        if (s.cue == Cue::radio10 && s.score >= 550 && s.time - ident > 3 * rate) {
            ident = s.time - ms(960);
            checkBoundary();
        }
        if (auto* ad = breaks.active(Content::ad)) {
            // A missing ident/metadata after a reconnect must eventually
            // release the station. The captured gap across two joins was 75 s.
            if (s.time - blank > 90 * rate || s.time - ad->begin > 6 * 60 * rate)
                breaks.finish(Content::ad, s.time);
        }
    }

private:
    Frame lastSong = -1;
    Frame blank = -10 * rate, ident = -10 * rate, lastExit = -10 * rate;
    bool paired = false;

    void checkBoundary() {
        if (ident <= lastExit || std::abs(blank - ident) > ms(2100)) return;
        if (auto* ad = breaks.active(Content::ad)) {
            if (ident > ad->begin + 3 * rate) {
                breaks.finish(Content::ad, ident + ms(120));
                lastExit = ident;
            }
        } else if ((lastSong >= 0 && ident > lastSong) || paired) {
            breaks.begin(Content::ad, std::max<Frame>(0, ident - ms(140)));
            lastSong = -1;
        }
    }
};

} // namespace

std::unique_ptr<Detector> radio10Detector(Breaks& target) {
    return std::make_unique<Radio10>(target);
}

} // namespace radio
