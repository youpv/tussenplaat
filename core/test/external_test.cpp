#include "output.hpp"
#include "playout.hpp"

#include <cstdio>

using namespace radio;
using namespace benchmark;

namespace {

using State = External::State;
constexpr Frame block = 960;       // one hardware buffer, 20 ms
constexpr Frame start = 25 * rate; // first sample of the break
constexpr Frame track = 40 * rate; // every song of the other app
constexpr Frame fadeIn = rate * 3 / 4, fadeOut = rate * 3 / 2;

// The same real MP3 carrier as playout_test, decoded through TimeShift.
class Carrier {
public:
    Song source;
    Carrier() {
        source.path = "build/external-test.mp3";
        std::ifstream input("assets/music/impactmoderato.mp3", std::ios::binary);
        std::ofstream output(source.path, std::ios::binary);
        CHECK(input && output);
        const std::string part(std::istreambuf_iterator<char>(input), {});
        CHECK(!part.empty());
        while (output.tellp() < 400 * 20000) output << part;
        source.frames = Frame(output.tellp()) * rate / 20000;
        CHECK(output);
    }
    ~Carrier() { std::remove(source.path.c_str()); }
};

// The music app on the phone. It keeps to the contract in engine.hpp and plays
// every song it starts to its natural end, whatever the engine does meanwhile.
struct App {
    enum class Answer { play, refuse, ignore };
    Answer answer = Answer::play;
    bool timed = false;
    Frame latency = 12 * block;
    int seen = 0, playing = 0, finished = 0;
    bool pending = false;
    Frame wait = 0, position = 0;

    void step(Playout& engine) {
        if (playing) {
            position += block;
            if (position >= track) end(engine);
        }
        const auto view = engine.external();
        if (view.state == State::requested && view.request != seen) {
            CHECK(view.request == seen + 1);
            seen = view.request;
            if (answer == Answer::refuse) engine.externalFailed(seen);
            pending = answer == Answer::play;
            wait = latency;
        } else if (pending) wait -= block;
        if (pending && wait <= 0) {
            pending = false;
            CHECK(!playing && engine.externalStarted(seen, timed ? int(track * 1000 / rate) : -1));
            CHECK(engine.external().state == State::playing);
            playing = seen;
            position = 0;
        }
    }

    void end(Playout& engine) {
        const auto before = engine.external();
        engine.externalEnded(playing);
        const auto after = engine.external();
        if (before.state == State::playing) {
            // The hint polled before the end and the decision at the end agree.
            CHECK(before.request == playing);
            if (before.more) CHECK(after.state == State::requested && after.request == playing + 1);
            else CHECK(after.state == State::returning && after.request == playing);
        } else {
            // Only a reported end time lets the radio in before the last sample.
            CHECK(timed && (before.state == State::returning || before.state == State::idle));
            CHECK(after.state == before.state && after.request == playing);
        }
        playing = 0;
        ++finished;
    }
};

struct Session {
    TimeShift stream;
    Broadcast info{"NPO Radio 2"};
    AirClock clock;
    Breaks timeline;
    std::unique_ptr<Detector> detector = detectorFor("npo2", timeline);
    Audit audit;
    Playout player;
    App app;
    std::ifstream input;
    bool audible = false;
    Frame delivered = 0;

    Session(const Carrier& carrier, const Song* song, bool external = true)
        : audit(carrier.source),
          player(stream, info, clock, timeline, detector->profile(),
                 [this](const Rendered& data) { audit.observe(data); }),
          input(carrier.source.path, std::ios::binary) {
        player.configure({});
        if (song) player.add(*song);
        player.external(external);
        stream.connect(0);
    }

    void step() {
        std::array<uint8_t,400> data;
        std::array<Stereo,block> output;
        delivered += block;
        CHECK(input.read(reinterpret_cast<char*>(data.data()), data.size()));
        stream.feed(data, [&](Frame begin, Audio pcm) {
            clock.observe(begin, begin + pcm.size(), delivered * 1000 / rate);
        }, {});
        // The other app played during this buffer when it was already playing.
        const int during = app.playing;
        const Frame remaining = track - app.position;
        const int n = player.render(output);
        if (n) audible = true;
        if (audible) CHECK(n == int(block));
        if (during) {
            // Its sound comes from Android. The engine adds silence, or the
            // radio fade at either end, and never a local file or the block.
            const auto stage = audit.last;
            CHECK(stage == Stage::away || stage == Stage::leave || stage == Stage::rejoin);
            if (stage == Stage::leave) CHECK(track - remaining < fadeIn);
            if (stage == Stage::rejoin) CHECK(app.timed && remaining <= fadeOut);
        }
        app.step(player);
    }

    // Causal recognition, as in playout_test: both ends arrive after their audio.
    void ad(Frame duration, bool& begun, bool& ended) {
        const Frame finish = start + duration;
        if (!begun && stream.head() >= start + rate * 5/2) {
            timeline.begin(Content::ad, start);
            begun = true;
        }
        if (!ended && begun && stream.head() >= finish + rate * 2) {
            timeline.finish(Content::ad, finish);
            ended = true;
        }
    }

    void finished(Frame duration) const {
        const auto view = player.snapshot();
        CHECK(!view.filler && !view.external && !view.pendingLive);
        CHECK(audit.started == audit.completed && audit.completed >= audit.returns);
        CHECK(audit.skipped.size() == 1 && audit.skipped[0].begin == start &&
              audit.skipped[0].end == start + duration);
        CHECK(!app.playing && !app.pending && player.external().state == State::idle);
    }
};

int cases = 0;

// A break shorter or longer than the songs of the other app, with and without
// a trustworthy end time. One request per whole song and no local file.
void breakOf(const Carrier& carrier, const Song& song, Frame duration, bool timed, int songs) {
    Session s(carrier, &song);
    s.app.timed = timed;
    bool begun = false, ended = false, stale = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        if (s.player.external().state == State::playing) {
            const auto view = s.player.snapshot();
            CHECK(view.filler && view.external && view.status == "Reclame overslaan" && view.artist.empty());
        }
        if (s.app.playing == 2 && !stale) {
            // Callbacks of the first song that arrive late change nothing.
            stale = true;
            s.player.externalEnded(1);
            s.player.externalFailed(1);
            s.player.externalRemaining(1, 0);
            CHECK(!s.player.externalStarted(1) && !s.player.externalStarted(3));
            const auto view = s.player.external();
            CHECK(view.state == State::playing && view.request == 2);
        }
    }
    s.finished(duration);
    CHECK(s.app.seen == songs && s.app.finished == songs && stale == (songs > 1));
    CHECK(s.audit.started == 0 && s.audit.departures == 1 && s.audit.rejoins == 1);
    // With an end time the radio rises under the last 1.5 s. Without one it
    // starts at the natural end, and then needs only the short fade.
    CHECK(s.audit.rejoinFade == (timed ? fadeOut : fadeIn));
    // The fade out need not start on a buffer boundary, the app's clock does.
    const Frame silence = songs * (track + s.app.latency) - fadeIn - (timed ? fadeOut : 0);
    CHECK(s.audit.silence >= silence && s.audit.silence <= silence + block);
    ++cases;
}

// The end time arrives only in the last second, or is withdrawn after a seek.
void corrected(const Carrier& carrier, const Song& song, bool withdraw) {
    Session s(carrier, &song);
    s.app.timed = withdraw;
    const Frame duration = 14*rate;
    bool begun = false, ended = false, told = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        if (!told && s.app.playing && s.app.position == (withdraw ? 10 : 39)*rate) {
            told = true;
            s.player.externalRemaining(s.app.playing, withdraw ? -1 : 1000);
            s.app.timed = !withdraw;
        }
    }
    s.finished(duration);
    CHECK(told && s.app.seen == 1 && s.app.finished == 1 && s.audit.rejoins == 1);
    CHECK(s.audit.rejoinFade == (withdraw ? fadeIn : Frame(rate)));
    ++cases;
}

// Refused, or never answered, before the first sample: a local song from its
// first sample, the radio still parked at the break.
void unavailable(const Carrier& carrier, const Song& song, App::Answer answer, Frame duration) {
    Session s(carrier, &song);
    s.app.answer = answer;
    bool begun = false, ended = false, late = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        if (!late && s.audit.started == 1) {
            late = true;
            CHECK(!s.player.externalStarted(1, 1000));
            const auto view = s.player.snapshot();
            CHECK(view.filler && !view.external && view.title == "Beach Bum");
        }
    }
    s.finished(duration);
    CHECK(late && s.app.seen == 1 && s.app.finished == 0);
    CHECK(s.audit.departures == 1 && s.audit.rejoins == 0 && s.audit.returns == 1);
    CHECK(s.audit.completed == (duration > song.frames + 5*rate ? 2 : 1));
    const Frame silence = answer == App::Answer::refuse ? 0 : 3*rate - fadeIn;
    CHECK(s.audit.silence >= silence && s.audit.silence <= silence + block);
    ++cases;
}

// The app drops out halfway through a song. The radio resumes when the break
// is over, else local music takes the rest of it.
void dropout(const Carrier& carrier, const Song& song, Frame duration, int local) {
    Session s(carrier, &song);
    bool begun = false, ended = false, dropped = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        if (!dropped && s.app.playing && s.app.position >= 20*rate) {
            dropped = true;
            s.player.externalFailed(s.app.playing);
            s.app.playing = 0;
        }
    }
    s.finished(duration);
    CHECK(dropped && s.app.seen == 1 && s.audit.completed == local);
    CHECK(s.audit.rejoins == (local ? 0 : 1) && s.audit.returns == (local ? 1 : 0));
    ++cases;
}

// The skip button with no break, then "Naar live" during the song.
void manual(const Carrier& carrier, const Song* song, bool timed) {
    Session s(carrier, song);
    s.app.timed = timed;
    while (s.audit.radioPosition() < 20*rate) s.step();
    s.player.skip();
    while (!s.app.playing) s.step();
    auto view = s.player.snapshot();
    CHECK(view.filler && view.external && view.status == "Eigen muziek" && !view.pendingLive);
    s.player.live();
    s.player.skip();
    CHECK(s.player.snapshot().pendingLive && s.player.external().request == 1);
    while (s.audit.rejoins == 0 || s.player.external().state != State::idle) s.step();
    for (int i = 0; i < 100; ++i) s.step();
    view = s.player.snapshot();
    CHECK(!view.filler && !view.pendingLive && view.delayMs < 100);
    CHECK(s.app.seen == 1 && s.app.finished == 1 && s.audit.started == 0);
    CHECK(s.audit.skipped.size() == 1 && s.audit.departures == 1 && s.audit.rejoins == 1);
    ++cases;
}

// An ignored programme asks one song after another until its scheduled end.
void programme(const Carrier& carrier, const Song& song) {
    Session s(carrier, &song);
    s.player.programmes({{"Spijkers Met Koppen", 50'000, 175'000}});
    while (s.audit.radioPosition() < 180*rate) {
        s.step();
        if (s.app.playing) CHECK(s.player.snapshot().status == "Spijkers Met Koppen overslaan");
    }
    CHECK(!s.player.snapshot().filler && s.app.seen == 4 && s.app.finished == 4);
    CHECK(s.audit.started == 0 && s.audit.departures == 1 && s.audit.rejoins == 1);
    CHECK(s.audit.skipped.size() == 1 && s.audit.skipped[0].begin == s.clock.position(50'000) &&
          s.audit.skipped[0].end == s.clock.position(175'000));
    ++cases;
}

// The listener switches the source off while its first song is still awaited.
void switchedOff(const Carrier& carrier, const Song& song) {
    Session s(carrier, &song);
    s.app.answer = App::Answer::ignore;
    const Frame duration = 14*rate;
    bool begun = false, ended = false, off = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        if (!off && s.app.seen == 1) {
            off = true;
            s.player.external(false);
            CHECK(s.player.external().state == State::off && !s.player.externalStarted(1));
            s.player.external(true);
            CHECK(s.player.external().state == State::idle && s.player.external().request == 1);
        }
    }
    s.finished(duration);
    CHECK(off && s.app.seen == 1 && s.audit.completed == 1 && s.audit.silence == 0);
    ++cases;
}

// Never switched on: the local mode, and not a single request.
void localOnly(const Carrier& carrier, const Song& song) {
    Session s(carrier, &song, false);
    const Frame duration = 14*rate;
    bool begun = false, ended = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
        CHECK(s.player.external().state == State::off && s.player.external().request == 0);
    }
    s.audit.check();
    CHECK(s.audit.completed == 1 && s.audit.returns == 1 && s.audit.skipped.size() == 1);
    CHECK(s.audit.departures == 0 && s.audit.rejoins == 0 && s.audit.silence == 0);
    ++cases;
}

// No local file to fall back on: silence, and the radio as soon as it is safe.
void nothingLocal(const Carrier& carrier) {
    Session s(carrier, nullptr);
    s.app.answer = App::Answer::refuse;
    const Frame duration = 14*rate;
    bool begun = false, ended = false;
    while (s.audit.radioPosition() < start + duration + 4*rate) {
        s.ad(duration, begun, ended);
        s.step();
    }
    s.finished(duration);
    CHECK(s.app.seen == 1 && s.audit.started == 0 && s.audit.rejoins == 1 && s.audit.silence > 0);
    ++cases;
}

// A song title on the radio and the skip button. The radio stays parked and
// resumes at the first sample after that song, however long the music lasts.
struct Skip {
    int64_t endMs = 0;        // playlist end, with a start that ICY confirms
    int64_t shiftMs = 0;      // the playlist runs in another time zone
    Frame nextTitle = 0;      // a later ICY title
    Frame adBegin = 0, adEnd = 0;
    Frame titled = 5 * rate;  // where the title of the song began
    std::string title = "Miss Montreal - Being Alone At Christmas";
    bool external = true, live = false;
};

struct Outcome {
    Frame from = 0, to = 0, pressed = 0, listed = 0;
    int songs = 0, delayMs = 0, hintMs = 0;
};

Outcome skipSong(const Carrier& carrier, const Song& song, const Skip& test) {
    Session s(carrier, &song, test.external);
    Outcome result;
    bool titled = false, next = false, begun = false, ended = false, pressed = false;
    const auto done = [&] {
        return pressed && !s.player.snapshot().filler && !s.app.playing && !s.app.pending &&
               s.audit.last == Stage::radio && !s.audit.skipped.empty();
    };
    while (!done()) {
        if (!titled && s.stream.head() >= 6 * rate) {
            titled = true;
            const auto heard = s.clock.at(5 * rate);
            s.info.title(test.titled, test.title, heard - (5 * rate - test.titled) * 1000 / rate);
            if (test.endMs) s.info.playlist({"Miss Montreal", "Being Alone At Christmas", "",
                                             heard - 6000 + test.shiftMs, test.endMs + test.shiftMs});
        }
        if (test.nextTitle && !next && s.stream.head() >= test.nextTitle) {
            next = true;
            s.info.title(test.nextTitle, "Blondie - Atomic", s.clock.at(test.nextTitle));
        }
        if (test.adBegin && !begun && s.stream.head() >= test.adBegin + rate * 5/2) {
            begun = true;
            s.timeline.begin(Content::ad, test.adBegin);
        }
        if (begun && !ended && s.stream.head() >= test.adEnd + rate * 2) {
            ended = true;
            s.timeline.finish(Content::ad, test.adEnd);
        }
        if (!pressed && s.audit.radioPosition() >= 20 * rate) {
            pressed = true;
            result.pressed = s.audit.radioPosition();
            result.hintMs = s.player.rank({}).targetMs;
            CHECK(s.player.rank({}).order.empty());
            s.player.skip();
        }
        if (test.live && s.app.playing && s.app.position == 10 * rate) s.player.live();
        s.step();
        CHECK(s.delivered < 380 * rate);
    }
    for (int i = 0; i < 50; ++i) s.step();
    CHECK(s.audit.skipped.size() == 1 && !s.player.snapshot().filler);
    result.from = s.audit.skipped[0].begin;
    result.to = s.audit.skipped[0].end;
    result.listed = s.clock.position(test.endMs);
    result.songs = test.external ? s.app.finished : s.audit.completed;
    result.delayMs = s.player.snapshot().delayMs;
    CHECK(test.external ? s.audit.started == 0 && s.app.seen == result.songs : s.app.seen == 0);
    if (!test.external) s.audit.check();
    ++cases;
    return result;
}

void savedSongs(const Carrier& carrier, const Song& song) {
    // The title of the first song comes six seconds late. Its confirmed
    // playlist start, the matching next title and the presenter's handover
    // must all resolve on the decoded audio clock.
    Session s(carrier, &song);
    const Track first{"Herbie Hancock", "Rockit", {}}, other{"Another Artist", "Rockit", {}};
    s.player.avoid({first, {"Blondie", "Atomic", {}}});
    const std::vector<Candidate> choices{{"Herbie Hancock", "Rockit", 180000},
        {"Another Artist", "Rockit", 180000}, {"Herbie Hancock", "Rockit Again", 180000}};
    auto order = s.player.rank(choices).order;
    std::sort(order.begin(), order.end());
    CHECK(order == std::vector<int>({1, 2}));
    s.info.title(0, "Another Artist - Rockit", 0);
    s.info.playlist({"Herbie Hancock", "Rockit", "", 25'000, 45'000});
    s.info.playlist({"Blondie", "Atomic", "", 45'000, 55'000});
    s.player.titlesChanged();
    auto until = [&](int seconds) { while (s.stream.head() < seconds * rate) s.step(); };
    until(31);
    CHECK(!s.app.seen);
    s.info.title(31*rate, "HERBIE HANCOCK - Rockit!", 31'000);
    s.player.titlesChanged();
    until(46);
    CHECK(s.app.seen == 1);
    s.info.title(46*rate, "Blondie - Atomic", 46'000);
    s.player.titlesChanged();
    until(55);
    s.info.title(55*rate, "NPO Radio 2 - De middag", 55'000);
    s.player.titlesChanged();
    until(82);
    CHECK(s.app.finished == 1 && s.app.seen == 1);
    CHECK(s.audit.skipped.size() == 1);
    const auto gap = s.audit.skipped.front();
    CHECK(std::abs(gap.begin - 25*rate) < rate/5);
    CHECK(std::abs(gap.end - 55*rate) < rate/5);
    s.player.avoid({});
    CHECK(s.player.rank(choices).order.size() == 3);
    s.info.title(82*rate, "Herbie Hancock - Rockit", 82'000);
    s.player.titlesChanged();
    until(112);
    CHECK(s.app.seen == 1);
    Library test;
    test.add(song);
    test.avoid({song.track});
    CHECK(!test.select({}, 0));
    test.avoid({other});
    CHECK(test.select({}, 0));
    ++cases;
}

void savedArtists(const Carrier& carrier, const Song& song) {
    Session s(carrier, &song);
    s.player.avoid({}, {"Ella Langley", "Ed Sheeran"});
    // Both credits come from NPO Radio 2. A cover with the same title
    // following the two songs must be heard from its opening sample.
    auto announce = [&](int seconds, const char* title) {
        while (s.stream.head() < seconds * rate) s.step();
        s.info.title(seconds * rate, title, seconds * 1000);
        s.player.titlesChanged();
    };
    announce(0, "NPO Radio 2 - De middag");
    announce(25, "Ed Sheeran & Elton John - Merry Christmas");
    announce(40, "Ella Langley - Choosin' Texas");
    announce(55, "Another Artist - Choosin' Texas");
    while (s.stream.head() < 90 * rate) s.step();
    CHECK(s.app.finished == 1 && s.app.seen == 1);
    CHECK(s.audit.skipped.size() == 1);
    CHECK(s.audit.skipped.front().begin == 25 * rate && s.audit.skipped.front().end == 55 * rate);

    Library local;
    auto personal = song;
    personal.track.artist = "Riley Green ft. ELLA LANGLEY";
    local.add(personal);
    local.avoid({}, {"Ella Langley", "Ed Sheeran"});
    CHECK(!local.select({}, 0));
    CHECK(local.avoids("Elton John / Ed Sheeran", "Merry Christmas"));
    CHECK(local.avoids("Elton John", "Merry Christmas (feat. Ed Sheeran)"));
    CHECK(local.avoids("Riley Green", "Duet feat. Another Artist & Ella Langley"));
    CHECK(local.avoids("Another Artist", "Duet [with Ed Sheeran]"));
    CHECK(!local.avoids("Fred Sheeran", "Perfect"));
    CHECK(!local.avoids("Ella Langley Band", "Choosin' Texas"));
    CHECK(!local.avoids("Another Artist", "Perfect (Ed Sheeran cover)"));
    CHECK(!local.avoids("Another Artist", "Ed Sheeran"));
    local.avoid({}, {"Ed Sheeran"});
    CHECK(local.select({}, 0));
    CHECK(local.avoids("ED  SHEERAN", "Perfect"));
    ++cases;
}

void skips(const Carrier& carrier, const Song& song) {
    // Confirmed playlist end at 50 s: one 40 s song covers the 30 s that were
    // left, and the next broadcast is kept from its first sample.
    auto r = skipSong(carrier, song, {.endMs = 50'000});
    CHECK(r.from == r.pressed + fadeIn && r.to == r.listed && r.songs == 1);
    CHECK(r.delayMs > 9'000 && r.delayMs < 13'000);
    // The preview before the button: the rest of the song plus the fade.
    CHECK(std::abs(r.hintMs - (30'000 + 1'500)) < 300);
    // 70 s: the first song ends inside the radio song, so a second one follows.
    r = skipSong(carrier, song, {.endMs = 70'000});
    CHECK(r.to == r.listed && r.songs == 2 && r.delayMs > 29'000);
    // The song ended earlier than listed: the new title wins.
    r = skipSong(carrier, song, {.endMs = 70'000, .nextTitle = 45 * rate});
    CHECK(r.to == 45 * rate && r.songs == 1);
    // No playlist: wait for the new title, with no preference for a length.
    r = skipSong(carrier, song, {.nextTitle = 75 * rate});
    CHECK(r.to == 75 * rate && r.songs == 2 && r.hintMs == 0);
    // Ads straight after the song are part of the same absence.
    r = skipSong(carrier, song, {.endMs = 50'000, .adBegin = 50 * rate + 4800, .adEnd = 60 * rate});
    CHECK(r.from == r.pressed + fadeIn && r.to == 60 * rate && r.songs == 1);
    // An undetected ad under the old title: the break itself decides.
    r = skipSong(carrier, song, {.adBegin = 18 * rate, .adEnd = 40 * rate});
    CHECK(r.to == 40 * rate && r.songs == 1);
    // "Naar live" during the replacement returns to the live edge.
    r = skipSong(carrier, song, {.endMs = 50'000, .live = true});
    CHECK(r.songs == 1 && r.delayMs < 100);
    // Local music replaces the rest in whole files, with the same exact return.
    r = skipSong(carrier, song, {.endMs = 50'000, .external = false});
    CHECK(r.to == r.listed && r.songs >= 1);
    // Plain button, one song and the radio where it is then: a presenter, a
    // title that is older than any song, a playlist entry that is long over
    // or in another time zone with a title nobody refreshed.
    for (const Skip& plain : {Skip{.title = "NPO Radio 2 - Spijkers Met Koppen - BNNVARA"},
                              Skip{.titled = -470 * rate},
                              Skip{.endMs = 12'000},
                              Skip{.endMs = 50'000, .shiftMs = 3'600'000, .titled = -445 * rate},
                              Skip{.endMs = 50'000, .shiftMs = -7'200'000, .titled = -445 * rate}}) {
        r = skipSong(carrier, song, plain);
        CHECK(r.songs == 1 && r.delayMs < 100 && r.to - r.from < 45 * rate);
    }
}

void wiring() {
    Engine engine("npo2");
    CHECK(engine.external().state == State::off && engine.external().request == 0);
    engine.external(true);
    CHECK(engine.external().state == State::idle && !engine.external().more);
    CHECK(!engine.externalStarted(1));
    engine.externalRemaining(1, 1000);
    engine.externalEnded(1);
    engine.externalFailed(1);
    CHECK(engine.external().state == State::idle && !engine.snapshot().external);
    const auto ranking = engine.rank({{"Queen", "Radio Ga Ga", 343'000}, {"Angerfist", "Raise Your Fist", 240'000}});
    CHECK(ranking.order == std::vector<int>{0} && ranking.targetMs == 0);
    CHECK(engine.rank({}).order.empty());
    engine.skip();
    ++cases;
}

} // namespace

int main() {
    const Carrier carrier;
    auto song = scanSong("assets/music/beachbum.mp3", {"Kevin MacLeod", "Beach Bum", {Style::rock, 1966}});
    CHECK(song);
    wiring();
    localOnly(carrier, *song);
    for (bool timed : {false, true}) {
        breakOf(carrier, *song, 3*rate, timed, 1);
        breakOf(carrier, *song, 14*rate, timed, 1);
        breakOf(carrier, *song, 100*rate, timed, 3);
        manual(carrier, &*song, timed);
    }
    manual(carrier, nullptr, false);
    corrected(carrier, *song, false);
    corrected(carrier, *song, true);
    for (auto answer : {App::Answer::refuse, App::Answer::ignore}) {
        unavailable(carrier, *song, answer, 14*rate);
        unavailable(carrier, *song, answer, 70*rate);
    }
    dropout(carrier, *song, 14*rate, 0);
    dropout(carrier, *song, 100*rate, 2);
    programme(carrier, *song);
    switchedOff(carrier, *song);
    nothingLocal(carrier);
    skips(carrier, *song);
    savedSongs(carrier, *song);
    savedArtists(carrier, *song);
    std::cout << cases << " external source cases: whole songs only, no block or local file"
              << " under the other app, exact silence and fades, 0 underflows\n";
}
