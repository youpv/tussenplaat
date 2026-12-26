#include "engine.hpp"
#include "output.hpp"
#include "playout.hpp"

#include <cstdio>

using namespace radio;
using namespace benchmark;

namespace {

// Use a real, redistributable 160 kbit/s MP3 as the radio carrier in the
// portable tests. make replay instead feeds the original NPO audio and ICY.
class Carrier {
public:
    Song source;
    Carrier() {
        source.path = "build/playout-test.mp3";
        std::ifstream input("assets/music/impactmoderato.mp3", std::ios::binary);
        std::ofstream output(source.path, std::ios::binary);
        CHECK(input && output);
        const std::string part(std::istreambuf_iterator<char>(input), {});
        CHECK(!part.empty());
        while (output.tellp() < 1200 * 20000) output << part;
        source.frames = Frame(output.tellp()) * rate / 20000;
        CHECK(output);
    }
    ~Carrier() { std::remove(source.path.c_str()); }
};

struct Session {
    TimeShift stream;
    Broadcast info{"NPO Radio 2"};
    AirClock clock;
    Breaks timeline;
    std::unique_ptr<Detector> detector = detectorFor("npo2", timeline);
    Audit audit;
    Playout player;
    std::ifstream input;
    bool audible = false;
    Frame delivered = 0;

    Session(const Carrier& carrier, const Song& song, Options options)
        : audit(carrier.source),
          player(stream, info, clock, timeline, detector->profile(),
                 [this](const Rendered& data) { audit.observe(data); }),
          input(carrier.source.path, std::ios::binary) {
        player.configure(options);
        player.add(song);
        stream.connect(0);
    }

    template<class Receive> void step(Receive receive, int packets = 1) {
        std::array<uint8_t,400> data;
        std::array<Stereo,960> output;
        delivered += output.size();
        while (packets-- > 0) {
            CHECK(input.read(reinterpret_cast<char*>(data.data()), data.size()));
            stream.feed(data, [&](Frame start, Audio pcm) {
                clock.observe(start, start + pcm.size(), delivered * 1000 / rate);
            }, {});
        }
        receive(stream.head());
        const int n = player.render(output);
        if (n) audible = true;
        if (audible) CHECK(n == int(output.size()));
    }
};

constexpr Frame start = 25 * rate;
int cases = 0, songs = 0, returns = 0;

void record(const Session& s) {
    s.audit.check();
    ++cases;
    songs += s.audit.completed;
    returns += s.audit.returns;
    CHECK(!s.player.snapshot().filler && !s.player.snapshot().pendingLive);
}

void isolated(const Carrier& carrier, const Song& song, Frame duration, int ahead) {
    Session s(carrier, song, {ahead});
    const Frame finish = start + duration;
    bool begun = false, ended = false;
    while (s.audit.radioPosition() < finish + rate * 4) {
        s.step([&](Frame head) {
            // Causal recognition. The start and end arrive after their actual audio.
            if (!begun && head >= start + rate * 5/2) {
                s.timeline.begin(Content::ad, start);
                begun = true;
            }
            if (!ended && begun && head >= finish + rate * 2) {
                s.timeline.finish(Content::ad, finish);
                ended = true;
            }
        });
    }
    record(s);
    CHECK(s.audit.skipped.size() == 1 && s.audit.returns == 1);
    CHECK(s.audit.skipped[0].begin == start && s.audit.skipped[0].end == finish);
    if (duration <= song.frames) CHECK(s.audit.completed == 1);
    if (duration > song.frames + 5*rate) CHECK(s.audit.completed > 1);
}

// Songs in the listener's folder come first, but their files can be gone.
void missingFiles(const Carrier& carrier, const Song& song) {
    Session s(carrier, song, {});
    std::vector<Song> gone(3, song);
    for (size_t i = 0; i < gone.size(); ++i) gone[i].path = "build/gone-" + std::to_string(i) + ".mp3";
    s.player.folder(gone);
    s.timeline.begin(Content::ad, start);
    s.timeline.finish(Content::ad, start + 40*rate);
    while (s.audit.radioPosition() < start + 44*rate) s.step([](Frame){});
    record(s);
    CHECK(s.audit.completed == 1 && s.player.snapshot().librarySize == 1);
}

void controls(const Carrier& carrier, const Song& song) {
    Session s(carrier, song, {12, false});
    s.timeline.begin(Content::ad, start);
    s.timeline.finish(Content::ad, start + 5*rate);
    while (s.audit.radioPosition() < start + 8*rate) s.step([](Frame){});
    CHECK(s.audit.skipped.empty() && s.audit.started == 0);
    s.player.skip();
    for (int i = 0; i < 250; ++i) s.step([](Frame){});
    CHECK(s.player.snapshot().filler);
    s.player.live();
    s.player.skip();
    CHECK(s.player.snapshot().pendingLive);
    while (s.audit.completed == 0) s.step([](Frame){});
    record(s);
    CHECK(s.audit.completed == 1 && s.audit.returns == 1);
    CHECK(s.player.snapshot().delayMs < 100);
}

void manualBeforeAds(const Carrier& carrier, const Song& song, Frame duration) {
    Session s(carrier, song, {});
    const Frame finish = start + duration;
    while (s.audit.radioPosition() < start - 17*rate) s.step([](Frame){});
    s.player.skip();
    bool begun = false, ended = false;
    while (s.audit.returns == 0 || s.player.snapshot().filler) {
        s.step([&](Frame head) {
            if (!begun && head >= start + 2*rate) {
                CHECK(s.player.snapshot().filler);
                s.timeline.begin(Content::ad, start);
                begun = true;
            }
            if (!ended && head >= finish + 2*rate) {
                s.timeline.finish(Content::ad, finish);
                ended = true;
            }
        });
    }
    record(s);
    CHECK(ended && s.audit.skipped.size() == 1 && s.audit.returns == 1);
    CHECK(s.audit.skipped.front().end == finish);
}

void delayedBreak(const Carrier& carrier, const Song& song, bool stall, bool adjust) {
    Session s(carrier, song, {});
    // Let the first song build 30 s of extra delay. The second ad then
    // becomes known well before the listener has heard the preceding DJ.
    const Frame finish = start + song.frames - 30*rate - 9*rate/4;
    const Frame ad = finish + 52*rate;
    const Frame end = ad + 17*rate;
    s.timeline.begin(Content::ad, start);
    s.timeline.finish(Content::ad, finish);
    while (s.audit.radioPosition() < ad - 32*rate) s.step([](Frame){});
    CHECK(s.audit.completed == 1 && s.audit.skipped.size() == 1);
    int smallest = s.player.snapshot().delayMs;
    CHECK(smallest >= 29950 && smallest <= 30050);
    bool seen = false;
    int held = 0;
    // The whole block is in the buffer by the time the listener gets there.
    while (s.audit.skipped.size() == 1) {
        int packets = 1;
        if (stall && held < 1500) { packets = 0; ++held; }
        else if (stall && held == 1500) { packets += held; ++held; }
        s.step([&](Frame head) {
            if (!seen && head >= ad + 3*rate) {
                s.timeline.begin(Content::ad, ad);
                seen = true;
                if (adjust) s.player.configure({11});
            }
            if (seen && head >= end + 2*rate) s.timeline.finish(Content::ad, end);
        }, packets);
        if (s.audit.skipped.size() == 1) smallest = std::min(smallest, s.player.snapshot().delayMs);
        CHECK(!s.player.snapshot().filler);
    }
    std::cout << "Delayed ad: network stall=" << stall << " adjust lookahead=" << adjust
              << ", minimum " << smallest << " ms, " << s.player.snapshot().delayMs << " ms after it" << std::endl;
    CHECK(seen && smallest >= 29950 && s.player.snapshot().delayMs < smallest - (adjust ? 15900 : 16900));
    while (s.audit.radioPosition() < end + 2*rate) s.step([](Frame){});
    record(s);
    // The last 750 ms before the block still sound, underneath the continuation.
    CHECK(s.audit.skipped.size() == 2 && s.audit.skipped.back().begin == ad - rate*3/4 &&
          s.audit.skipped.back().end == end && s.audit.completed == 1);
}

// Two minutes behind, the connection returns with audio that no longer meets
// what was received. After a pause the listener continues live at once. During
// a dropout everything already received is still played first.
void gap(bool resumed) {
    const auto load = [](const char* path) {
        std::ifstream input(path, std::ios::binary);
        CHECK(input);
        return std::vector<uint8_t>(std::istreambuf_iterator<char>(input), {});
    };
    const auto before = load("assets/music/skinnyleonard.mp3"), after = load("assets/music/soulgroove.mp3");
    Frame at = 0;
    Engine player("npo2", [&](const Rendered& part) { if (part.radioAt >= 0) at = part.radioAt; });
    std::array<Stereo, 960> output;
    const auto feed = [&](const std::vector<uint8_t>& bytes, size_t from, size_t until) {
        for (size_t i = from; i < std::min(until, bytes.size()); i += 4096)
            player.feed(Bytes(bytes).subspan(i, std::min({size_t(4096), until - i, bytes.size() - i})), 0);
    };
    player.connect(0);
    feed(before, 0, before.size() / 4);
    CHECK(player.render(output) == 960);
    feed(before, before.size() / 4, before.size());
    CHECK(player.render(output) == 960);
    const Frame delay = Frame(player.snapshot().delayMs) * rate / 1000, lost = at + delay + 12*rate;
    CHECK(delay > 60*rate);
    player.connect(0, resumed);
    feed(after, 0, after.size() / 2);
    for (int i = 0; i < 100; ++i) CHECK(player.render(output) == 960);
    if (resumed) {
        CHECK(at > lost && player.snapshot().delayMs < 2100);
    } else {
        CHECK(at < lost - 60*rate);
        for (Frame i = 0; i < delay + 14*rate; i += 960) CHECK(player.render(output) == 960);
        CHECK(at > lost);
    }
}

// Tuned in during a break that ends at `finish`, counted from the first packet
// of the opening burst. The end is recognised two seconds later.
struct TuneIn {
    double silence = 0, music = 0;
    Frame resumed = -1;
    int delayMs = 0;
};

TuneIn tuneIn(const Carrier& carrier, Frame finish, bool elsewhere, bool announced = false) {
    const auto song = scanSong("assets/music/soulgroove.mp3", {"Jason Shaw", "Soul Groove", {Style::soul}});
    CHECK(song && song->frames > 180*rate);
    TimeShift stream;
    Broadcast info("NPO Radio 2");
    AirClock clock;
    Breaks breaks;
    const auto detector = detectorFor("npo2", breaks);
    TuneIn result;
    Playout player(stream, info, clock, breaks, detector->profile(), [&](const Rendered& part) {
        const double seconds = double(part.pcm.size()) / rate;
        if (part.stage == Stage::radio && result.resumed < 0) result.resumed = part.radioAt;
        if (part.stage != Stage::radio) result.music += seconds;
    });
    player.add(*song);
    player.external(elsewhere);
    stream.connect(0);
    breaks.begin(Content::ad, 0);
    if (announced) breaks.finish(Content::ad, finish);
    std::ifstream input(carrier.source.path, std::ios::binary);
    std::array<uint8_t, 400> data;
    const auto packet = [&] {
        CHECK(input.read(reinterpret_cast<char*>(data.data()), data.size()));
        stream.feed(data, [&](Frame at, Audio pcm) { clock.observe(at, at + pcm.size(), 0); }, {});
        if (stream.head() >= finish + 2*rate) breaks.finish(Content::ad, finish);
    };
    while (stream.head() < 21*rate) packet();
    std::array<Stereo, 960> output;
    while (result.resumed < 0) {
        const auto app = player.external();
        if (app.state == External::State::requested) CHECK(player.externalStarted(app.request, 200'000));
        if (app.enough) player.externalFailed(app.request);
        if (!player.render(output)) {
            // The start screen, never a hole in something that already plays.
            CHECK(result.music == 0 && player.snapshot().buffering);
            result.silence += .02;
        }
        packet();
    }
    result.delayMs = player.snapshot().delayMs;
    return result;
}

void tuningIn(const Carrier& carrier) {
    for (const bool elsewhere : {false, true}) {
        // Already known to end: a short wait, and no music at all.
        for (int seconds : {10, 14, 18}) {
            const auto start = tuneIn(carrier, seconds*rate, elsewhere);
            CHECK(start.music == 0 && start.silence < 9 && start.resumed == seconds*rate);
            CHECK(start.delayMs < 3000);
        }
        // Still going on: music until the radio is there, not until it ends.
        for (int seconds : {24, 40, 90}) {
            const auto start = tuneIn(carrier, seconds*rate, elsewhere);
            CHECK(start.silence == 0 && std::abs(start.music - (seconds - 21 + 11)) < 3);
            CHECK(start.resumed >= seconds*rate && start.resumed < (seconds + 2)*rate && start.delayMs < 3000);
        }
        // Announced beforehand, like a programme in the guide. Never wait for that.
        CHECK(tuneIn(carrier, 60*rate, elsewhere, true).silence == 0);
        // Halfway the song may finish. The radio waits, as in any other break.
        const auto start = tuneIn(carrier, 125*rate, elsewhere);
        CHECK(start.music > (elsewhere ? 199 : 180) && start.resumed >= 125*rate && start.resumed < 127*rate);
    }
    std::cout << "Tuning in during a break: back at its end, with at most half a song\n";
}

void skipShow(const Carrier& carrier, const Song& song) {
    Session s(carrier, song, {});
    s.player.programmes({{"Spijkers Met Koppen", 50'000, 375'000}});
    s.timeline.begin(Content::ad, start);
    s.timeline.finish(Content::ad, 45*rate);
    s.timeline.begin(Content::news, 53*rate);
    s.timeline.finish(Content::news, 88*rate);
    s.timeline.begin(Content::ad, 190*rate);
    s.timeline.finish(Content::ad, 224*rate);
    while (s.delivered < 330*rate) {
        s.step([](Frame){});
        if (s.delivered > 95*rate) {
            const auto view = s.player.snapshot();
            CHECK(view.filler && view.status == "Spijkers Met Koppen overslaan");
        }
    }
    // Audio from inside a discarded programme need not occupy memory for hours.
    std::array<Stereo, 960> inside;
    CHECK(s.stream.read(210*rate, inside) == 0);
    while (s.audit.radioPosition() < 380*rate) s.step([](Frame){});
    record(s);
    CHECK(s.audit.completed >= 6 && s.audit.returns == 1);
    CHECK(s.audit.skipped.size() == 1 && s.audit.skipped[0].begin == start);
    CHECK(s.audit.skipped[0].end == s.clock.position(375'000));
    std::cout << "Programme with news, speech and ads: " << s.audit.completed
              << " full songs and a single return at the scheduled end\n";
}

void changeShow(const Carrier& carrier, const Song& song) {
    Session s(carrier, song, {});
    while (s.audit.radioPosition() < 20*rate) s.step([](Frame){});
    s.player.programmes({{"Spijkers Met Koppen", 1'000, 375'000}});
    while (s.delivered < 40*rate) s.step([](Frame){});
    CHECK(s.player.snapshot().filler && !s.player.snapshot().pendingLive);
    s.player.programmes({});
    CHECK(s.player.snapshot().filler);
    while (!s.audit.completed) s.step([](Frame){});
    record(s);
    CHECK(s.audit.completed == 1 && s.audit.returns == 1);
    CHECK(s.player.snapshot().delayMs < 100);
}

void guideUnavailable(const Carrier& carrier, const Song& song) {
    Session s(carrier, song, {});
    s.player.programmes({{"Spijkers met koppen"}});
    s.info.title(start, "NPO Radio 2 - Spijkers Met Koppen - BNNVARA");
    for (int i = 0; i < 30; ++i)
        s.info.title((30+i*3)*rate, "Clean Pete - Track " + std::to_string(i));
    while (s.delivered < 180*rate) s.step([](Frame){});
    auto active = s.info.show("Spijkers met koppen", 155*rate);
    CHECK(active && active->first == start);
    s.info.title(182*rate, "NPO Radio 2 - Dit is Jorien! - AVROTROS");
    while (s.audit.radioPosition() < 187*rate && s.delivered < 300*rate) s.step([](Frame){});
    record(s);
    CHECK(s.audit.skipped.size() == 1 && s.audit.skipped.front().begin == start);
    CHECK(s.audit.skipped.front().end == 182*rate && s.audit.returns == 1);
}

void broadcast(const Carrier& carrier, const Song& song, const Intervals& ads, bool skipNews) {
    // Replay the recorded acoustic and speech scores in order across each
    // sandwich. The labels select the test windows, never the transitions.
    const auto input = signals();
    size_t index = 0;
    Intervals observed, bulletins;
    const auto news = labels("news");
    for (size_t i = 0; i < ads.size(); ++i) {
        const Frame offset = ads[i].begin - 30*rate;
        while (i+1 < ads.size() && ads[i+1].begin - ads[i].end < 300*rate) ++i;
        const Frame end = ads[i].end + 5*rate;
        const auto inside = crop(news, offset, end);
        bulletins.insert(bulletins.end(), inside.begin(), inside.end());
        Session s(carrier, song, {12,true,skipNews,false});
        while (index < input.size() && input[index].signal.time < offset) ++index;
        while (s.audit.radioPosition() + offset < end) {
            s.step([&](Frame head) {
                while (index < input.size() && input[index].signal.time <= head + offset) {
                    auto [cue, programme] = input[index++];
                    cue.time -= offset;
                    s.detector->observe(cue, programme);
                }
            });
        }
        record(s);
        CHECK(s.audit.returns > 0);
        for (auto skip : s.audit.skipped) observed.push_back({skip.begin+offset, skip.end+offset});
    }
    CHECK(overlap(ads, observed) == length(ads));
    if (skipNews) {
        CHECK(length(bulletins) > 0);
        CHECK(overlap(observed, bulletins) >= .9*length(bulletins));
        std::cout << "News option: " << seconds(overlap(observed, bulletins)) << "/"
                  << seconds(length(bulletins)) << " s of bulletins between ads skipped\n";
    } else {
        CHECK(observed.size() == ads.size());
        CHECK(overlap(observed, labels("dj")) == 0 && overlap(observed, news) == 0);
    }
}

} // namespace

int main() {
    const Carrier carrier;
    auto song = scanSong("assets/music/beachbum.mp3", {"Kevin MacLeod", "Beach Bum", {Style::rock, 1966}});
    CHECK(song);
    gap(true);
    gap(false);
    std::cout << "Gap in reception: live after a pause, buffered audio first after a dropout\n";
    tuningIn(carrier);
    skipShow(carrier, *song);
    changeShow(carrier, *song);
    guideUnavailable(carrier, *song);
    delayedBreak(carrier, *song, false, false);
    delayedBreak(carrier, *song, true, false);
    delayedBreak(carrier, *song, false, true);
    const auto ads = labels("ad");
    const Frame d = song->frames;
    const Frame simulated[] = {3*rate, 14*rate, d-1, d, d+1, d+4*rate, 5*d/2};
    for (int ahead : {10,12,15}) {
        for (Frame duration : simulated) isolated(carrier, *song, duration, ahead);
        for (auto span : ads) isolated(carrier, *song, span.end - span.begin, ahead);
    }
    controls(carrier, *song);
    missingFiles(carrier, *song);
    manualBeforeAds(carrier, *song, 10*rate);
    manualBeforeAds(carrier, *song, 70*rate);
    broadcast(carrier, *song, ads, false);
    broadcast(carrier, *song, ads, true);
    std::cout << cases << " playout cases, " << std::size(simulated) << " synthetic and "
              << ads.size() << " recorded durations, 10/12/15 s lookahead, track " << seconds(d)
              << " s, " << songs << " full songs, 0 truncated, " << returns
              << " verified crossfades to radio, 0 PCM discontinuities or underflows\n";
}
