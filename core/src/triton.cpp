#include "triton.hpp"

#include <algorithm>

namespace radio {
namespace {
constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }
}

void TritonDetector::commercial(Frame at, Frame duration) {
    // Sky also labels its 201 ms separators COMMERCIAL. Only a real spot
    // can start in the two seconds just after the closing ident.
    if (duration < ms(500)) return title(at, {});
    if (at < latest || at + duration <= lastExit) return;
    latest = at;
    if (!breaks.active(Content::ad)) {
        breaks.begin(Content::ad, at - ms(180));
        standalone = true;
    }
    // A measured slot supersedes the fallback length from the opening tone.
    if (campaign >= 0) campaign = through = -1;
    through = std::max(through, at + duration + ms(150));
    lastSong = -1;
}

void TritonDetector::closingIdent(Frame end, Frame recognised) {
    // The following spot can be announced before the ident has been
    // recognised. Keep covering the station until that spot has ended.
    if (through > recognised) standalone = true;
    else finish(std::max(end, through));
}

void TritonDetector::observeSpot(Signal s) {
    // The Rijksoverheid intro includes a near-copy of the exit sound.
    if (s.cue == Cue::campaign && s.score >= 540 && !breaks.active(Content::ad)) {
        const auto start = s.time - ms(1900);
        breaks.begin(Content::ad, start);
        campaign = std::max<Frame>(0, start);
        standalone = true;
        through = start + ms(30200);
        lastSong = -1;
    }
    if (s.cue == Cue::campaignEnd && s.score >= 560 && campaign >= 0 && s.time > campaign + 5 * rate)
        finish(s.time + ms(180));
    // Allow the next spot or closing ident to arrive before committing the
    // end. This is observation time inside the lookahead, not lost programme.
    if (standalone && s.time > through + 2 * rate) finish(through);
}

void TritonDetector::finish(Frame at) {
    if (!breaks.active(Content::ad)) return;
    breaks.finish(Content::ad, at);
    lastExit = at;
    standalone = false;
    through = campaign = -1;
}

} // namespace radio
