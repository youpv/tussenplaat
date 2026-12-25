#pragma once

#include "music.hpp"

namespace radio {

class Library {
public:
    void add(Song song);
    void folder(std::vector<Song> tracks);
    void remove(const std::string& path);
    size_t size() const;
    const Song* select(Vibe recent, Frame target, bool extended = false) const;
    void played(const Song& song);
    // Paths of the songs that were played, the last one first. A new engine
    // takes them over, or every start would begin with the same best match.
    std::vector<std::string> heard() const { return {history.begin(), history.end()}; }
    void remember(const std::vector<std::string>& paths) { history.assign(paths.begin(), paths.end()); }
    void avoid(std::vector<Track> songs, std::vector<std::string> artists = {}, bool skipBandsIL = false);
    bool avoids(std::string_view artist, std::string_view title) const;
    bool hasRules() const { return !rules.empty() || !artistRules.empty(); }
private:
    std::vector<Song> songs, fromFolder;
    const Song* selectFrom(const std::vector<Song>& pool, Vibe recent, Frame target, bool extended) const;
    std::vector<std::pair<std::string, std::string>> rules;
    std::vector<std::string> artistRules;
    std::deque<std::string> history;
};

// Indices of the tracks that may be played, best first. See Ranking in engine.hpp.
std::vector<int> rank(const std::vector<Candidate>& tracks, Vibe recent,
                      std::string_view station, int targetMs);

} // namespace radio
