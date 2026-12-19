#pragma once

#include "music.hpp"
#include <memory>

namespace radio {

struct Options {
    int lookahead = 12;
    bool skipAds = true;
    bool skipNews = false;
    bool skipTalk = false;
};

struct Snapshot {
    std::string artist, title, artwork, status;
    int delayMs = 0, bufferedMs = 0, elapsedMs = 0, durationMs = 0, librarySize = 0;
    bool filler = false, pendingLive = false, buffering = true;
};

struct Metadata {
    std::string artist, title, artwork;
    int64_t startMs, endMs;
};

// The station guide uses absolute instants. A name with no times is a
// fallback for stations that are currently publishing only ICY titles.
struct Show {
    std::string name;
    int64_t startMs = 0, endMs = 0;
};

enum class Stage { radio, enter, music, handoff, back, jump };

// An observer can verify actual output, including both source positions in an
// overlap. The views and song pointers are valid only during the callback.
struct Rendered {
    Stage stage;
    Audio pcm;
    Frame radioAt = -1;
    const Song* song = nullptr;
    Frame songAt = -1;
    const Song* incoming = nullptr;
    Frame incomingAt = -1;
    Frame progress = 0, fade = 0;
};
using Monitor = std::function<void(const Rendered&)>;

// On device the JNI adapter serializes commands, input and rendering. Offline replays drive
// the same interface directly with the original input clock and no Android dependencies.
class Engine {
public:
    explicit Engine(const std::string& station, Monitor monitor = {});
    ~Engine();
    void configure(Options options);
    void programmes(std::vector<Show> ignored);
    void connect(int icyInterval);
    void history(Bytes mp3);
    void feed(Bytes data, int64_t receivedAtMs, bool eof = false);
    void metadata(Metadata track);
    void add(Song song);
    int render(std::span<Stereo> out);
    void skip();
    void live();
    Snapshot snapshot() const;
private:
    struct Impl;
    std::unique_ptr<Impl> impl;
};

} // namespace radio
