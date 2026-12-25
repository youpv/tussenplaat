#include "playout.hpp"

namespace radio {

struct Engine::Impl {
    TimeShift stream;
    Breaks breaks;
    std::unique_ptr<Detector> detector;
    Features features;
    Broadcast info;
    AirClock clock;
    Playout player;
    Samples history, opening;
    Frame prefix = 0, connectionStart = 0;
    Frame inserted = 0;
    bool resumed = false;

    Impl(std::string_view station, Monitor monitor)
        : detector(detectorFor(station, breaks)), features(detector->profile().signatures),
          info(detector->profile().name),
          player(stream, info, clock, breaks, detector->profile(), std::move(monitor)) {}

    void title(Frame at, std::string text, Frame spot = 0) {
        const auto previous = breaks.active(Content::ad);
        if (spot > 0) detector->commercial(at, spot);
        else detector->title(at, text);
        if (!previous) {
            if (auto* ad = breaks.active(Content::ad)) info.adStarted(ad->begin);
        }
        info.title(at, std::move(text), clock.at(at));
        player.titlesChanged();
    }

    // Part of the broadcast is gone. A break from before the gap may have ended
    // in it, and nothing will ever announce that end.
    void gap(Frame at, int64_t nowMs) {
        for (auto type : {Content::ad, Content::news, Content::talk}) {
            const auto* open = breaks.active(type);
            if (open && nowMs - clock.at(open->begin) > 4 * 60'000) breaks.finish(type, at);
        }
        if (resumed) player.live(at);
    }

    void analyse(Audio data) {
        auto observe = [&](Signal s) {
            s.time -= prefix;
            if (s.cue == Cue::speech && s.time >= 0) info.speech(s.time, s.score, clock.at(s.time));
            const bool programme = s.time >= 0 && info.at(s.time, clock.at(s.time)).speechSlot;
            const auto previous = breaks.active(Content::ad);
            detector->observe(s, programme);
            if (!previous) {
                if (auto* ad = breaks.active(Content::ad)) info.adStarted(ad->begin);
            }
        };
        if (history.empty()) return features.feed(data, observe);
        opening.insert(opening.end(), data.begin(), data.end());
        if (opening.size() < 2*rate) return;
        const auto before = earlierAudio(history, opening);
        prefix = Frame(before.size());
        features.feed(before, observe);
        features.feed(opening, observe);
        Samples{}.swap(history);
        Samples{}.swap(opening);
    }
};

Engine::Engine(const std::string& station, Monitor monitor)
    : impl(std::make_unique<Impl>(station, std::move(monitor))) {}
Engine::~Engine() = default;

void Engine::configure(Options o) { impl->player.configure(o); }
void Engine::programmes(std::vector<Show> ignored) { impl->player.programmes(std::move(ignored)); }

void Engine::avoid(std::vector<Track> songs, std::vector<std::string> artists, bool skipBandsIL) {
    impl->player.avoid(std::move(songs), std::move(artists), skipBandsIL);
}

void Engine::connect(int interval, bool resumed) {
    impl->resumed = resumed;
    impl->connectionStart = impl->stream.head();
    impl->inserted = 0;
    impl->detector->connect(interval > 0);
    impl->clock.connect();
    impl->stream.connect(interval);
}

void Engine::history(Bytes mp3) {
    if (impl->stream.head() || mp3.size() > 384*1024) return;
    // This one-off lower-rate prefix can recover the preceding separator when
    // tuning into an ad. Only the main stream reaches the buffer and the mixer.
    Mp3 decoder;
    auto& history = impl->history;
    while (!mp3.empty() && history.size() < 34*rate) {
        auto part = mp3.first(std::min<size_t>(mp3.size(),8192));
        mp3 = mp3.subspan(part.size());
        auto samples = decoder.decode(part, mp3.empty());
        history.insert(history.end(), samples.begin(), samples.end());
    }
}

void Engine::feed(Bytes bytes, int64_t receivedAtMs, bool eof) {
    auto& p = *impl;
    p.stream.feed(bytes, [&](Frame start, Audio data) {
        if (p.stream.takeGap()) p.gap(start, receivedAtMs);
        p.resumed = false;
        p.clock.observe(start, start + Frame(data.size()), receivedAtMs);
        p.info.audio(data);
        p.analyse(data);
    }, [&](Frame at, std::string title) {
        p.title(at, std::move(title));
    }, eof);
}

void Engine::preRoll(int durationMs) {
    // A personalised insertion precedes the station itself. Its duration
    // comes from the stream. The next MP3 cue was 30–35 ms later.
    auto& p = *impl;
    if (p.inserted || p.breaks.active(Content::ad)) return;
    p.inserted = Frame(durationMs) * rate / 1000;
    p.breaks.begin(Content::ad, p.connectionStart);
    p.breaks.finish(Content::ad, p.connectionStart + p.inserted + 80 * rate / 1000);
}

void Engine::streamTitle(std::string title, int behindMs, int spotMs, int64_t spotStartMs) {
    if (behindMs < 0 || behindMs > 60'000 || !impl->stream.head()) return;
    const bool commercial = title.empty() && spotMs > 0 && spotMs <= 120'000;
    // Triton times the 128 kbps stream by bytes received. Up to 4095 bytes
    // (256 ms) are still waiting in the MP3 decoder. Without these the tail
    // of a timed spot can be returned to the listener before it has ended.
    const Frame pending = commercial ? Frame(impl->stream.pendingBytes()) * rate / 16'000 : 0;
    const Frame at = std::max<Frame>(0, impl->stream.head() + pending - Frame(behindMs) * rate / 1000);
    // A new connection can repeat the last commercial even in the middle
    // of the news. On Sky the NIX18 cue was 113–128 s old on two joins.
    // Only check this on the first programme cue, also after a pre-roll.
    if (commercial && at <= impl->connectionStart + impl->inserted + rate &&
        spotStartMs > 0 && impl->clock.at(at) - spotStartMs > spotMs + 30'000) return;
    impl->title(at, std::move(title), commercial ? Frame(spotMs) * rate / 1000 : 0);
    // A delayed title may correct the initial programme label retroactively.
    // Speech inferred during that interval cannot end the newly confirmed song.
    if (behindMs && !impl->info.at(at, impl->clock.at(at)).speechSlot)
        impl->breaks.finish(Content::talk, at);
}

void Engine::metadata(Metadata track) { impl->info.playlist(std::move(track)); }
void Engine::folder(std::vector<Song> songs) { impl->player.folder(std::move(songs)); }
void Engine::add(Song song) { impl->player.add(std::move(song)); }
std::vector<std::string> Engine::heard() const { return impl->player.heard(); }
void Engine::remember(const std::vector<std::string>& paths) { impl->player.remember(paths); }
int Engine::render(std::span<Stereo> out) { return impl->player.render(out); }
void Engine::skip() { impl->player.skip(); }
void Engine::live() { impl->player.live(); }
Ranking Engine::rank(const std::vector<Candidate>& tracks) const { return impl->player.rank(tracks); }
Snapshot Engine::snapshot() const { return impl->player.snapshot(); }
void Engine::external(bool available) { impl->player.external(available); }
External Engine::external() const { return impl->player.external(); }
bool Engine::externalStarted(int request, int remainingMs) { return impl->player.externalStarted(request, remainingMs); }
void Engine::externalRemaining(int request, int remainingMs) { impl->player.externalRemaining(request, remainingMs); }
void Engine::externalEnded(int request) { impl->player.externalEnded(request); }
void Engine::externalFailed(int request) { impl->player.externalFailed(request); }

} // namespace radio
