#include "triton.hpp"

#include <algorithm>
#include <cstdlib>

namespace radio {
namespace {

constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

// StreamTheWorld sends explicit empty StreamTitle fields around the spots.
// An ordinary zero-byte ICY packet never calls title(). On 19 December the
// same two notes marked both edges. A second empty field alone did not mark
// the end: that also happened between the ads for Kwantum and Johma.
class Radio10 final : public TritonDetector {
public:
    using TritonDetector::TritonDetector;
    void connect(bool hasIcy) override { icy = hasIcy; }
    const StationProfile& profile() const override {
        static const StationProfile data{"Radio 10", radio10Signatures(), ms(185965), 0, 0, 0, 0,
                                         ms(305610), ms(232180)};
        return data;
    }

    void title(Frame at, std::string_view text) override {
        if (!text.empty()) {
            if (text.find(" - ") != text.npos) {
                finish(at);
                latest = lastSong = at;
                blank = ident = -10 * rate;
            }
            return;
        }
        // Only a confirmed commercial becomes an empty sideband title.
        // A listener can join halfway through the block, without its ident.
        if (!icy) {
            if (at > lastExit + 2 * rate && at >= lastSong) {
                breaks.begin(Content::ad, std::max<Frame>(0, at - ms(100)));
                lastSong = -1;
                // The initial burst can already contain the closing ident
                // by the time the sideband reports the first commercial.
                checkBoundary();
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

    void commercial(Frame at, Frame duration) override {
        TritonDetector::commercial(at, duration);
        // During the initial burst the final ident can precede the first message.
        if (!icy) checkBoundary();
    }

    void observe(Signal s, bool) override {
        // The browser receives song titles via Triton, without empty ICY
        // fields. All six boundaries scored at least .647. No other peak
        // reached .35 in the comparison recordings.
        if (s.cue == Cue::radio10 && s.score >= (icy ? 550 : 600) && s.time - ident > 3 * rate) {
            ident = s.time - ms(960);
            checkBoundary();
        }
        observeSpot(s);
        if (auto* ad = breaks.active(Content::ad); ad && canExpire(s.time)) {
            // A missing ident/metadata after a reconnect must eventually
            // release the station. The captured gap across two joins was 75 s.
            if ((icy && s.time - blank > 90 * rate) || s.time - ad->begin > 6 * 60 * rate)
                finish(s.time);
        }
    }

private:
    Frame blank = -10 * rate, ident = -10 * rate;
    bool icy = true, paired = false;

    void checkBoundary() {
        if (ident <= lastExit || (icy && std::abs(blank - ident) > ms(2100))) return;
        // A 124.05 s bulletin separated the two blocks at 16:00. Don't
        // mistake an exit for an opening when tuning in during commercials.
        const bool afterNews = icy ? paired : (lastExit >= 0 && ident - lastExit <= 180 * rate);
        if (auto* ad = breaks.active(Content::ad)) {
            if (ident > ad->begin + 3 * rate) {
                closingIdent(ident + ms(120), ident + ms(960));
            } else if (std::abs(ident - ad->begin) <= 3 * rate) {
                ad->begin = std::min(ad->begin, std::max<Frame>(0, ident - ms(140)));
                standalone = false;
            }
        } else if ((lastSong >= 0 && ident > lastSong) || afterNews) {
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
