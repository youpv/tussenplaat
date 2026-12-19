#pragma once

#include "music.hpp"

namespace radio {

class Library {
public:
    void add(Song song);
    size_t size() const { return songs.size(); }
    const Song* select(Vibe recent, Frame target, bool extended = false) const;
    void played(const Song& song);
private:
    std::vector<Song> songs;
    std::deque<std::string> history;
};

} // namespace radio
