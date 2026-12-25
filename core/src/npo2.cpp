#include "breaks.hpp"

#include <algorithm>
#include <stdexcept>

namespace radio {
namespace {

constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

// Only station-specific timing and evidence live here. See docs/break-analysis.md
// for the calibration intervals and examples that look like the opposite jingle.
class SterStation final : public Detector {
public:
    SterStation(Breaks& target, std::string name)
        : Detector(target), data{std::move(name), npo2Signatures(), ms(157078), ms(211080),
                                 ms(125575), ms(20875)} {
        // With a queue of full releases, falling short can cost an extra
        // four minutes. The ninth shortest of the 12 Radio 2 blocks was 209.131 s.
        if (data.name == "NPO Radio 2") data.queueAd = ms(209131);
        if (data.name == "NPO Radio 5") {
            // 19 December: from the Ster opening through De Luisterlijn.
            data.beforeHourAd = data.longestAd = ms(253790);
        }
    }
    const StationProfile& profile() const override { return data; }

    void observe(Signal s, bool programme) override {
        // Keep the strongest alignment of a jingle instead of its first rising edge.
        for (auto& pending : peaks) {
            if (pending.hit.score && s.time >= pending.hit.time + ms(120)) {
                marker(pending.hit, pending.programme);
                pending = {};
            }
        }
        if (s.cue == Cue::speech) {
            speech(s, programme);
        } else {
            auto& candidate = peaks[static_cast<int>(s.cue)];
            if (s.score > candidate.hit.score) candidate = {s, programme};
        }
    }

private:
    StationProfile data;
    struct Peak {
        Signal hit{};
        bool programme = false;
    };
    std::array<Peak, static_cast<int>(Cue::speech)> peaks{};
    Frame lastPing = 0, lastExit = -100 * rate, weatherEnd = openEnd, campaignEnd = openEnd;
    Frame lastNewsEnd = 0;
    Frame unmatchedTail = -100 * rate;
    Frame speechSince = 0, quietSince = 0, songSince = 0;
    int voiced = 0;
    bool separated = false;

    void closeTalk(Frame at) {
        breaks.finish(Content::talk, at);
        speechSince = quietSince = 0;
        voiced = 0;
    }

    void closeNews(Frame at) {
        if (!breaks.active(Content::news)) return;
        breaks.finish(Content::news, at);
        lastNewsEnd = at;
        weatherEnd = openEnd;
    }

    void closeAds(Frame at) {
        if (!breaks.active(Content::ad)) return;
        breaks.finish(Content::ad, at);
        lastExit = at;
        lastPing = 0;
        campaignEnd = openEnd;
        separated = false;
    }

    void marker(Signal s, bool programme) {
        const auto now = s.time;
        switch (s.cue) {
        case Cue::campaign: {
            // The public-service spot at 10:57 began before the word "Ster".
            // Its opening sound is shared with the earlier 538 and Sky recordings.
            if (s.score < 540 || breaks.active(Content::ad)) return;
            const auto at = now - ms(1900);
            closeTalk(at);
            closeNews(at);
            breaks.begin(Content::ad, at);
            campaignEnd = at + ms(30200);
            lastPing = now;
            break;
        }
        case Cue::campaignEnd:
            // The last 0.96 s of the ident also occur in its opening.
            if (s.score < 560) return;
            if (campaignEnd != openEnd && now > lastPing + ms(5000))
                campaignEnd = now + ms(180);
            else if (!breaks.active(Content::ad) && now < ms(30000))
                unmatchedTail = now;
            break;
        case Cue::ster: {
            // The guitar underneath an outro also correlates with the intro.
            // A station title lowers the required score, but never opens a break alone.
            if (s.score < (programme ? 620 : 730) || now - lastExit < ms(5000)) return;
            // At a cold start the campaign opening may predate both streams.
            // Its closing ident followed by Ster confirms that earlier start.
            const Frame at = now - unmatchedTail < ms(5200) ? 0 : now - ms(2380);
            closeTalk(at);
            closeNews(at - ms(1620));
            // A gap in reception can end the previous block without its guitar.
            if (!breaks.active(Content::ad)) separated = false;
            breaks.begin(Content::ad, at);
            campaignEnd = openEnd;
            lastPing = now;
            break;
        }
        case Cue::guitar:
            // Peak = 1.76 s window + 0.10 s into the chord. Leave ~60 ms of margin.
            if (s.score >= 550 && campaignEnd == openEnd) closeAds(now - ms(1800));
            break;
        case Cue::ping:
            if (s.score < 550) return;
            // A connection can start in a spot. No separator appeared outside
            // STER in calibration. Do not rewind a playhead that already passed it.
            if (!breaks.active(Content::ad) && now - lastExit > ms(5000) &&
                    (programme || s.score >= 680)) {
                const auto at = std::max(lastExit, now - ms(32000));
                closeTalk(at);
                closeNews(at);
                breaks.begin(Content::ad, at);
            }
            campaignEnd = openEnd;
            lastPing = now;
            separated = true;
            break;
        case Cue::hour:
        case Cue::half: {
            const bool longIntro = s.cue == Cue::hour;
            if (s.score < (longIntro ? 355 : 460)) return;
            const auto intro = now - (longIntro ? ms(2300) : ms(1660));
            closeAds(intro);
            // At the hour the host talks over the first part of the music.
            const auto start = longIntro ? now + ms(8800) : intro;
            closeTalk(start);
            breaks.begin(Content::news, start);
            weatherEnd = openEnd;
            break;
        }
        case Cue::weather:
            // The two standalone bulletins ended 11.076 and 11.800 s later.
            if (s.score >= 310 && breaks.active(Content::news)) weatherEnd = now + ms(11438);
            break;
        case Cue::traffic:
            if (s.score >= 420) closeNews(now - ms(1480));
            break;
        case Cue::sky:
        case Cue::radio10:
        case Cue::speech: break;
        }
    }

    void speech(Signal s, bool programme) {
        const Frame now = s.time;
        if (!programme && s.score < 1050) {
            if (!songSince) songSince = now;
        } else songSince = 0;

        if (const auto* ad = breaks.active(Content::ad)) {
            if (campaignEnd != openEnd) {
                // Ster can follow immediately. Its intro ends ~4 s after the
                // campaign. Let the evidence arrive before publishing the end.
                if (now >= campaignEnd + ms(5200)) closeAds(campaignEnd);
                return;
            }
            // Loss of an exit marker must not suppress the rest of the broadcast.
            // A stale music title plus a musical commercial gave 13 s of
            // apparent music. Wait longer than the measured inter-spot gap.
            // The Top 2000 has no separators at all, so their absence says nothing
            // there. Only the guitar ends such a block, or a limit well above the
            // longest measured one (292 s).
            if (!separated) {
                if (now - ad->begin > ms(360000)) closeAds(now);
                return;
            }
            if (songSince && now - songSince >= ms(4500) && now - lastPing > ms(40000))
                closeAds(songSince - ms(1500));
            else if (now - ad->begin > profile().longestAd + ms(12000) && now - lastPing > ms(40000))
                closeAds(now);
            return;
        }
        if (const auto* news = breaks.active(Content::news)) {
            // Give the ANWB ident time to replace the estimate with its
            // measured start. Its recognition window alone takes 1.48 s.
            if (now - ms(3500) >= weatherEnd) closeNews(weatherEnd);
            else if (songSince && now - songSince > ms(3000) && now > news->begin)
                closeNews(songSince);
            else if (now - news->begin > ms(190000)) closeNews(now);
            return;
        }

        // Presentation is a separate, opt-in class. It needs both programme
        // metadata and sustained speech over several overlapping windows.
        if (programme && s.score >= 1050) {
            if (!voiced) speechSince = now;
            quietSince = 0;
            if (++voiced == 4)
                breaks.begin(Content::talk, std::max({lastExit, lastNewsEnd, speechSince - ms(1800)}));
        } else {
            if (!quietSince) quietSince = now;
            if (!programme || now - quietSince >= ms(1500)) closeTalk(quietSince - ms(1000));
            else if (voiced < 4) voiced = 0;
        }
    }
};

} // namespace

std::unique_ptr<Detector> detectorFor(std::string_view station, Breaks& target) {
    if (station == "npo2") return std::make_unique<SterStation>(target, "NPO Radio 2");
    if (station == "npo5") return std::make_unique<SterStation>(target, "NPO Radio 5");
    if (station == "klassiek") return std::make_unique<SterStation>(target, "NPO Klassiek");
    if (station == "radio10") return radio10Detector(target);
    if (station == "sky") return skyDetector(target);
#ifdef __wasm32__
    __builtin_trap(); // The worker only accepts one of the exported station indices.
#else
    throw std::invalid_argument("No detector registered for this station");
#endif
}

} // namespace radio
