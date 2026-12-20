#pragma once

#include "engine.hpp"
#include <deque>

namespace radio {

struct Programme {
    Frame start = 0;
    Track track;
    bool speechSlot = false;
    int64_t announcedMs = 0;
    Frame presenter = -1; // audible handover before a late ICY programme title
};

// The song on air at a position, for replacing what is left of it.
struct Remainder {
    Frame title = 0;    // where its ICY title began
    Frame next = -1;    // the first later title or programme name, -1 until one arrives
    int64_t endMs = 0;  // end in the playlist when ICY confirmed that entry, else 0
    int64_t startMs = 0; // confirmed playlist start, within 15 s of the title
    int64_t nextMs = 0; // playlist start of that next title when ICY confirmed it, else 0
};

// ICY identifies the programme or song at an audio offset. Playlist updates may arrive
// later, so artwork and music history are resolved at the listener's cursor, not "now".
class Broadcast {
public:
    explicit Broadcast(std::string name) : station(std::move(name)) {}
    void playlist(Metadata entry);
    void title(Frame at, std::string text, int64_t utcMs = 0);
    void audio(Audio samples);
    void speech(Frame at, int score, int64_t utcMs);
    void adStarted(Frame start);
    Programme at(Frame cursor, int64_t utcMs) const;
    std::optional<std::pair<Frame, Frame>> show(std::string_view name, Frame at) const;
    std::string artwork(const Track& track) const;
    Vibe recent(Frame cursor, int64_t utcMs) const;
    // Empty when no song title is on air there: a presenter, or no ICY at all.
    std::optional<Remainder> remainder(Frame cursor, int64_t utcMs) const;
    // A planning hint for playlists that only publish starts. Never a seek point.
    Frame estimatedSongEnd(Frame cursor, int64_t utcMs) const;
    const std::deque<Programme>& titles() const { return marks; }
    void discardBefore(Frame cursor);
private:
    std::string station;
    std::deque<Programme> marks;
    std::deque<std::pair<Frame, std::string>> showNames;
    std::deque<Metadata> tracks;
    MusicMeter meter;
    Frame speechSince = -1;
};

} // namespace radio
