#include "breaks.hpp"
#include "fixtures.hpp"
#include <algorithm>
#include <map>

using namespace radio;

namespace {
constexpr Frame ms(int value) { return Frame(value) * rate / 1000; }

void boundaries() {
    Breaks blocks;
    auto d = detectorFor("radio10", blocks);
    CHECK(d->profile().adDuration(28 * 60'000, true) == ms(185965));
    CHECK(d->profile().adDuration(55 * 60'000, true) == ms(305610));
    CHECK(d->profile().adDuration(2 * 60'000, true) == ms(232180));
    CHECK(detectorFor("npo5", blocks)->profile().adDuration(55 * 60'000, true) == ms(253790));
    d->title(rate, "Artist - Song");
    d->observe({10 * rate, Cue::radio10, 800}, false);
    d->title(15 * rate, "");
    d->observe({16 * rate, Cue::ster, 990}, false);
    d->observe({16 * rate, Cue::radio10, 490}, false);
    CHECK(blocks.entries().empty());
    d->title(311 * rate, "");
    d->observe({ms(311600), Cue::radio10, 1000}, false);
    d->title(312 * rate, "");
    d->title(407 * rate, "");
    d->title(408 * rate, "");
    d->title(422 * rate, "");
    CHECK(blocks.active(Content::ad));
    d->observe({ms(497570), Cue::radio10, 647}, false);
    CHECK(blocks.active(Content::ad));
    d->title(497 * rate, "");
    CHECK(!blocks.active(Content::ad) && blocks.entries().size() == 1);
    CHECK(blocks.entries().front().end == ms(496730));

    // No new break from a repeat or a cold start in an ad.
    d->title(499 * rate, "");
    d->observe({500 * rate, Cue::radio10, 800}, false);
    CHECK(!blocks.active(Content::ad));
    // At 16:02, the next pair followed traffic with no intervening song.
    d->title(621 * rate, "");
    d->observe({ms(621430), Cue::radio10, 661}, false);
    CHECK(!blocks.active(Content::ad));
    d->title(622 * rate, "");
    CHECK(blocks.active(Content::ad));
    d->title(720 * rate, "");
    d->observe({ms(720240), Cue::radio10, 690}, false);
    d->title(721 * rate, "");
    CHECK(!blocks.active(Content::ad));
    d->title(725 * rate, "Sweet - Love Is Like Oxygen");
    d->title(800 * rate, "");
    d->observe({801 * rate, Cue::radio10, 800}, false);
    CHECK(blocks.active(Content::ad));
    d->observe({891 * rate, Cue::speech, 0}, false);
    CHECK(!blocks.active(Content::ad));
    std::cout << "Radio 10: paired audio and title markers, repeated blanks, missing exit\n";
}

void skyBoundaries() {
    Breaks blocks;
    auto d = detectorFor("sky", blocks);
    CHECK(d->profile().adDuration(27 * 60000, false) == ms(365512));
    CHECK(d->profile().adDuration(55 * 60000, true) == ms(368739));
    d->connect(true);
    d->title(rate, "");
    d->observe({ms(1500), Cue::sky, 604}, false); // joined at the closing ident
    CHECK(!blocks.active(Content::ad));
    d->title(5 * rate, "Dana - It's Gonna Be A Cold Cold X-mas");
    d->title(100 * rate, "");
    CHECK(!blocks.active(Content::ad)); // empty ICY alone also appears outside music
    d->observe({101 * rate, Cue::sky, 507}, false);
    CHECK(blocks.active(Content::ad));
    d->title(200 * rate, "");
    d->observe({461 * rate, Cue::sky, 441}, false);
    CHECK(!blocks.active(Content::ad));
    d->connect(false);
    d->title(520 * rate, ""); // confirmed commercial on a fresh sideband session
    CHECK(blocks.active(Content::ad));
    d->observe({521 * rate, Cue::sky, 665}, false); // opening ident overlaps cue
    CHECK(blocks.active(Content::ad));
    d->title(560 * rate, "");
    d->observe({800 * rate, Cue::sky, 528}, false);
    d->title(ms(798500), ""); // delayed last separator cannot restart the break
    CHECK(!blocks.active(Content::ad));
    d->title(900 * rate, "");
    d->observe({1300 * rate, Cue::speech, 32}, false);
    CHECK(!blocks.active(Content::ad));
    std::cout << "Sky Radio: paired ident, commercial cues and missing exits\n";
}

void campaignBoundaries(std::string_view station, Cue ident) {
    // A 29.996 s commercial starts immediately after the regular closing
    // ident. Test both orders in which the metadata and the tone can arrive.
    for (bool cueFirst : {true,false}) {
        Breaks timeline;
        auto detector = detectorFor(station, timeline);
        detector->connect(false);
        detector->title(0, "Paul McCartney - Wonderful Christmas Time");
        detector->observe({11 * rate, ident, 696}, false);
        if (cueFirst) detector->commercial(ms(110960), ms(29996));
        detector->observe({111 * rate, ident, 696}, false);
        if (!cueFirst) detector->commercial(ms(110960), ms(29996));
        detector->observe({ms(112690), Cue::campaignEnd, 640}, false);
        detector->observe({ms(112730), Cue::campaign, 785}, false);
        detector->observe({ms(140820), Cue::campaignEnd, 668}, false);
        detector->observe({144 * rate, Cue::speech, 900}, false);
        const auto* spot = timeline.next(ms(110960), {});
        CHECK(spot && spot->begin <= ms(110960) && spot->end >= ms(140956));
        CHECK(spot->end < ms(141300));
        CHECK(!timeline.next(142 * rate, {}));
        CHECK(!timeline.next(ms(110960), {12, false}));
        CHECK(timeline.entries().size() == (cueFirst ? 1u : 2u));
        detector->commercial(ms(141150), ms(201)); // final separator, received late
        CHECK(!timeline.next(142 * rate, {}));
    }
    std::cout << station << ": timed campaign before and after the closing ident\n";
}

struct Replacement {
    int songMs, returnStart, returnEnd;
    int markerMs = 0, targetMs = 0;
};

struct Clip {
    std::string station, path;
    int skipMs;
    std::vector<Replacement> expected;
    int originMs = 0;
};

void replay(const Clip& clip) {
    const bool manual = clip.skipMs > 0;
    const int bytesPerMs = clip.station == "radio10" || clip.station == "sky" ? 16 : 24;
    const int interval = clip.station == "npo2" ? 64000 : 16000;
    std::map<int, std::string> events;
    for (const auto& row : fixtures::readTable("docs/data/station-events.tsv", 3)) {
        if (row[0] == clip.path) events.emplace(std::stoi(row[1]), row[2]);
    }
    CHECK(!events.empty());

    Frame pressed = -1, last = -1;
    std::vector<Frame> left, returned;
    std::vector<int> targets;
    Engine engine(clip.station, [&](const Rendered& trace) {
        if (trace.stage == Stage::leave && !trace.progress) {
            CHECK(left.size() == returned.size() && left.size() < clip.expected.size());
            left.push_back(trace.radioAt);
        }
        if (trace.stage == Stage::rejoin && !trace.progress) {
            CHECK(returned.size() + 1 == left.size());
            returned.push_back(trace.radioAt);
        }
        if (trace.stage == Stage::away) {
            CHECK(std::all_of(trace.pcm.begin(), trace.pcm.end(), [](Stereo s) { return !s.left && !s.right; }));
        } else {
            CHECK(trace.radioAt >= 0);
            if (last >= 0 && (trace.stage != Stage::rejoin || trace.progress)) CHECK(trace.radioAt == last);
            last = trace.radioAt + trace.pcm.size();
            if (!manual) for (const auto& block : clip.expected)
                CHECK(last <= ms(block.markerMs + 500) || trace.radioAt >= ms(block.returnStart));
        }
    });
    engine.external(true);
    if (manual && clip.station == "klassiek") {
        // 15:20:18 to 15:30:53 relative to the 15:24:19 start of the recording.
        engine.metadata({"Jean Sibelius", "De bard, op.64", "", -241000, 394000});
    }
    int request = 0, played = 0, end = -1, received = 0;
    std::array<Stereo, 960> out;
    std::ifstream input("captures/stations/" + clip.path, std::ios::binary | std::ios::ate);
    const int size = int(input.tellg());
    CHECK(input);
    // Recreate each ICY connection on its original grid. Resend the
    // byte-identical overlaps, including the two reconnects inside the ad.
    auto connection = [&](int start, int count) {
        engine.connect(interval);
        input.seekg(start);
        for (int i = 1; i <= count; ++i) {
            const int offset = start + i * interval;
            const int before = received;
            received = std::max(received, offset / bytesPerMs);
            std::vector<uint8_t> block(interval);
            CHECK(input.read(reinterpret_cast<char*>(block.data()), block.size()));
            const auto event = events.find(offset);
            const auto length = event == events.end() ? 0 : (event->second.size() + 15) / 16;
            block.push_back(uint8_t(length));
            if (event != events.end()) {
                block.insert(block.end(), event->second.begin(), event->second.end());
                events.erase(event);
                block.resize(interval + 1 + 16 * length);
            }
            engine.feed(block, received + clip.originMs);
            for (int tick = before / 20; tick < received / 20; ++tick) {
                if (manual && played == clip.skipMs && left.empty()) {
                    CHECK(!engine.snapshot().artist.empty());
                    pressed = last;
                    engine.skip();
                }
                if (played == end) {
                    engine.externalEnded(request);
                    end = -1;
                }
                if (engine.render(out) == 960) played += 20;
                const auto source = engine.external();
                if (source.state != External::State::requested) continue;
                CHECK(targets.size() < clip.expected.size() && end < 0);
                const auto duration = clip.expected[targets.size()].songMs;
                request = source.request;
                targets.push_back(engine.rank({}).targetMs);
                CHECK(engine.externalStarted(request, duration));
                end = played + duration;
            }
        }
    };
    if (clip.path != "radio10-replay.mp3") {
        connection(0, size / interval);
    } else {
        connection(0, 431);
        connection(6457050 + 64000, 48);
        connection(7047627, 91);
    }
    CHECK(events.empty() && end < 0 && last > 0);
    if (clip.expected.empty()) CHECK(last > ms(received - 20000));
    CHECK(clip.expected.size() == left.size() && targets.size() == left.size() && left.size() == returned.size());
    std::cout << clip.path << " played through " << double(last)/rate << " s\n";
    for (size_t i = 0; i < targets.size(); ++i) {
        const auto& expected = clip.expected[i];
        std::cout << "  leave " << double(left[i])/rate << " s, return " << double(returned[i])/rate
                  << " s, planned " << targets[i] << " ms\n";
        CHECK(returned[i] >= ms(expected.returnStart) && returned[i] <= ms(expected.returnEnd));
        CHECK(last > returned[i] + 5 * rate);
        if (manual) CHECK(pressed >= 0 && left[i] == pressed);
        else CHECK(std::abs(left[i] + ms(750) - ms(expected.markerMs)) <= ms(150));
        if (expected.targetMs) CHECK(std::abs(targets[i] - expected.targetMs) < 4000);
    }
}
} // namespace

int main(int argc, char** argv) {
    boundaries();
    skyBoundaries();
    campaignBoundaries("sky", Cue::sky);
    campaignBoundaries("radio10", Cue::radio10);
    if (argc == 1) return 0;
    if (std::string_view(argv[1]) == "sky") {
        replay({"sky", "../2026-12-19/sky-00.mp3", 0, {{367000, 856300, 856800, 496120}}, 16 * 60000});
        // The Sky ident at 1126.21 s is followed by a separate government
        // commercial. The previous return at 1126.26 s leaked the whole spot.
        replay({"sky", "../live/sky-00.mp3", 0, {{407000, 1157040, 1157350, 754760},
            {370000, 2865700, 2866200, 2500890}}, 42 * 60000});
        replay({"sky", "sky-icy/sky-00.mp3", 0, {{371000, 633650, 634150, 267640}}, 51 * 60000});
        // Plain ICY has no context if the listener joins in the middle.
        // Check specifically that the closing ident doesn't eat the news.
        replay({"sky", "sky-join/sky-00.mp3", 0, {}, 55 * 60000});
    } else if (std::string_view(argv[1]) == "radio10") {
        replay({"radio10", "radio10-replay.mp3", 0, {{190000, 496500, 497000, 310490, 188000}}, 24 * 60000});
    } else {
        replay({"npo5", "live/npo5-00.mp3", 85000, {{200000, 261000, 263000}}});
        replay({"klassiek", "transition/klassiek-00.mp3", 50000, {{330000, 334000, 337000, 0, 345000}}});
        replay({"radio10", "live/radio10-00.mp3", 40000, {{169000, 159000, 161000}}});
        // The entire bulletin and traffic report between the two breaks
        // must be rendered without skipping even one sample.
        constexpr int hourStart = 53 * 60000 + 34000;
        replay({"npo5", "hour-start/npo5-00.mp3", 0, {{260000, 393000, 393200, 139300, 256000}}, hourStart});
        replay({"radio10", "hour-start/radio10-00.mp3", 0,
                {{310000, 434100, 434400, 128410, 308000}, {236000, 790600, 790900, 558330, 232000}}, hourStart});
        replay({"npo2", "hour-start/npo2-00.mp3", 0,
                {{192000, 391600, 391900, 203180}, {162000, 724100, 724400, 566740}}, hourStart});
        replay({"klassiek", "hour-start/klassiek-00.mp3", 0, {}, hourStart});
    }
}
