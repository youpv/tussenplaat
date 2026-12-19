#pragma once

#include "engine.hpp"
#include <deque>

namespace radio {

struct Programme {
    Frame start = 0;
    Track track;
    bool speechSlot = false;
    int64_t announcedMs = 0;
};

// ICY identifies the programme or song at an audio offset. Playlist updates may arrive
// later, so artwork and music history are resolved at the listener's cursor, not "now".
class Broadcast {
public:
    explicit Broadcast(std::string name) : station(std::move(name)) {}
    void playlist(Metadata entry);
    void title(Frame at, std::string text, int64_t utcMs = 0);
    void audio(Audio samples);
    void adStarted(Frame start);
    Programme at(Frame cursor, int64_t utcMs) const;
    std::optional<std::pair<Frame, Frame>> show(std::string_view name, Frame at) const;
    std::string artwork(const Track& track) const;
    Vibe recent(Frame cursor, int64_t utcMs) const;
    void discardBefore(Frame cursor);
private:
    std::string station;
    std::deque<Programme> marks;
    std::deque<std::pair<Frame, std::string>> showNames;
    std::deque<Metadata> tracks;
    MusicMeter meter;
};

} // namespace radio
