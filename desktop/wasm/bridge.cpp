#include "engine.hpp"
#include <array>
#include <cstring>

using namespace radio;
namespace {
std::unique_ptr<Engine> engine;
constexpr const char* ids[] = {"npo2", "npo5", "klassiek", "radio10", "sky"};
alignas(int) uint8_t transfer[384 * 1024];
Stereo output[960];
const char* field() { return reinterpret_cast<const char*>(transfer); }
const char* after(const char* p) { return p + std::strlen(p) + 1; }
}

// The worker writes zero-terminated UTF-8 fields or a bounded byte chunk into
// transfer. The browser never supplies raw pointers or file system paths.
#define WEB(name) extern "C" __attribute__((export_name(#name)))
extern "C" void publish(const char*, const char*, const char*, const char*, int, int, int, int, int, int, int, int, double);
extern "C" void measured(double frames, float gain, unsigned style, int era, float bpm, float energy);
extern "C" void trace(int stage, double radioAt, unsigned n, double songAt, double length,
                      double incomingAt, double incomingLength, int fadeProgress);

WEB(input) uint8_t* input() { return transfer; }
WEB(pcm) Stereo* pcm() { return output; }
WEB(start) void start(unsigned station, int audit) {
    if (station >= std::size(ids)) __builtin_trap();
    Monitor monitor;
    if (audit) monitor = [](const Rendered& block) {
        trace(int(block.stage), double(block.radioAt), block.pcm.size(), double(block.songAt),
              block.song ? double(block.song->frames) : 0, double(block.incomingAt),
              block.incoming ? double(block.incoming->frames) : 0, int(block.progress));
    };
    const auto heard = engine ? engine->heard() : std::vector<std::string>{};
    engine = std::make_unique<Engine>(ids[station], std::move(monitor));
    engine->remember(heard);
}
WEB(configure) void configure(int ahead, int ads, int news, int talk) {
    engine->configure({ahead, bool(ads), bool(news), bool(talk)});
}
WEB(connect) void connect(int interval, int resumed) { engine->connect(interval, resumed != 0); }
WEB(history) void history(unsigned n) {
    if (n <= sizeof transfer) engine->history({transfer, n});
}
WEB(feed) void feed(unsigned n, double at, int eof) {
    if (n <= sizeof transfer) engine->feed({transfer, n}, int64_t(at), eof);
}
WEB(metadata) void metadata(double startMs, double endMs) {
    const char* artist = field();
    const char* title = after(artist);
    engine->metadata({artist, title, after(title), int64_t(startMs), int64_t(endMs)});
}
WEB(preRoll) void preRoll(int durationMs) { engine->preRoll(durationMs); }
WEB(title) void title(int behindMs, int spotMs, double spotStartMs) {
    engine->streamTitle(field(), behindMs, spotMs, static_cast<int64_t>(spotStartMs));
}
WEB(programmes) void programmes(unsigned count) {
    // Transfer layout: pairs of UTC milliseconds followed by UTF-8 titles.
    if (count > 192) __builtin_trap();
    const char* name = field() + count * 2 * sizeof(double);
    std::vector<Show> ignored;
    for (unsigned i = 0; i < count; ++i) {
        double times[2];
        std::memcpy(times, transfer + i * sizeof times, sizeof times);
        ignored.push_back({name, int64_t(times[0]), int64_t(times[1])});
        name = after(name);
    }
    engine->programmes(std::move(ignored));
}
WEB(avoid) void avoid(unsigned count, unsigned artistCount, int skipBandsIL) {
    std::vector<Track> ignored;
    const char* artist = field();
    for (unsigned i = 0; i < count; ++i) {
        const char* title = after(artist);
        ignored.push_back({artist, title, {}});
        artist = after(title);
    }
    std::vector<std::string> artists;
    for (unsigned i = 0; i < artistCount; ++i) {
        artists.emplace_back(artist);
        artist = after(artist);
    }
    engine->avoid(std::move(ignored), std::move(artists), skipBandsIL != 0);
}
WEB(song) void song(int era, float bpm, float energy, double frames, float gain, int personal) {
    const char* file = field();
    const char* artist = after(file);
    const char* title = after(artist);
    Track track{artist, title, {styleOf(after(title)), era, bpm, energy}};
    if (frames > 0) {
        engine->add({std::move(track), file, Frame(frames), gain, bool(personal)});
    } else if (auto info = scanSong(file, std::move(track))) {
        info->personal = personal;
        const auto& tags = info->track.vibe;
        if (tags.style == Style::unknown || tags.style == Style::excluded || tags.bpm > 165) return;
        measured(double(info->frames), info->gain, unsigned(tags.style), tags.era, tags.bpm, tags.energy);
        engine->add(std::move(*info));
    }
}
WEB(render) int render() { return engine->render(output); }
// Spotify plays outside the engine. See External in engine.hpp.
WEB(external) void external(int available) { engine->external(available != 0); }
WEB(outside) int outside() {
    const auto view = engine->external();
    return view.request * 32 + int(view.enough) * 16 + int(view.more) * 8 + int(view.state);
}
WEB(externalStarted) int externalStarted(int id, int remainingMs) { return engine->externalStarted(id, remainingMs); }
WEB(externalRemaining) void externalRemaining(int id, int remainingMs) { engine->externalRemaining(id, remainingMs); }
WEB(externalEnded) void externalEnded(int id) { engine->externalEnded(id); }
WEB(externalFailed) void externalFailed(int id) { engine->externalFailed(id); }
WEB(skip) void skip() { engine->skip(); }
WEB(live) void live() { engine->live(); }
WEB(snapshot) void snapshot() {
    auto s = engine->snapshot();
    publish(s.artist.c_str(), s.title.c_str(), s.artwork.c_str(), s.status.c_str(), s.delayMs,
            s.bufferedMs, s.elapsedMs, s.durationMs, s.librarySize, s.filler, s.pendingLive, s.buffering, double(s.utcMs));
}

namespace {
std::vector<Candidate> candidates;
}
WEB(candidate) void candidate(int era, float bpm, float energy, int durationMs) {
    const char* artist = field();
    const char* title = after(artist);
    if (candidates.size() < 512)
        candidates.push_back({artist, title, durationMs, {styleOf(after(title)), era, bpm, energy}});
}
WEB(rank) int rank() {
    const auto result = engine->rank(candidates);
    candidates.clear();
    std::memcpy(transfer, &result.targetMs, sizeof(int));
    if (!result.order.empty())
        std::memcpy(transfer + sizeof(int), result.order.data(), result.order.size() * sizeof(int));
    return int(result.order.size());
}
