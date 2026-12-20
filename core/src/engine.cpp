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
    bool inserted = false;

    Impl(std::string_view station, Monitor monitor)
        : detector(detectorFor(station, breaks)), features(detector->profile().signatures),
          info(detector->profile().name),
          player(stream, info, clock, breaks, detector->profile(), std::move(monitor)) {}

    void title(Frame at, std::string text) {
        const auto previous = breaks.active(Content::ad);
        detector->title(at, text);
        if (!previous) {
            if (auto* ad = breaks.active(Content::ad)) info.adStarted(ad->begin);
        }
        info.title(at, std::move(text), clock.at(at));
        player.titlesChanged();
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

void Engine::connect(int interval) {
    impl->connectionStart = impl->stream.head();
    impl->inserted = false;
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
    p.inserted = true;
    p.breaks.begin(Content::ad, p.connectionStart);
    p.breaks.finish(Content::ad, p.connectionStart + Frame(durationMs + 80) * rate / 1000);
}

void Engine::streamTitle(std::string title, int behindMs) {
    if (behindMs < 0 || behindMs > 60'000 || !impl->stream.head()) return;
    const Frame at = std::max<Frame>(0, impl->stream.head() - Frame(behindMs) * rate / 1000);
    impl->title(at, std::move(title));
    // A delayed title may correct the initial programme label retroactively.
    // Speech inferred during that interval cannot end the newly confirmed song.
    if (behindMs && !impl->info.at(at, impl->clock.at(at)).speechSlot)
        impl->breaks.finish(Content::talk, at);
}

void Engine::metadata(Metadata track) { impl->info.playlist(std::move(track)); }
void Engine::folder(std::vector<Song> songs) { impl->player.folder(std::move(songs)); }
void Engine::add(Song song) { impl->player.add(std::move(song)); }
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
