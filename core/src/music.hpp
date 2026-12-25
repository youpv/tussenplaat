#pragma once

#include "audio.hpp"
#include <array>
#include <deque>
#include <optional>

namespace radio {

enum class Style { unknown, pop, rock, acoustic, soul, funk, excluded };

struct Vibe {
    Style style = Style::unknown;
    int era = 0;
    float bpm = 0;
    float energy = -1;
};

struct Track {
    std::string artist;
    std::string title;
    Vibe vibe;
};

struct Song {
    Track track;
    std::string path;
    Frame frames;
    float gain;
    bool personal = false;
};

// A track of the listener's own music app, with its full duration.
struct Candidate {
    std::string artist, title;
    int durationMs = 0;
    Vibe tags{};
};

std::string key(std::string_view text);
// What a station plays when its own titles say too little about it.
std::optional<Vibe> stationVibe(std::string_view station);
bool classical(std::string_view artist, std::string_view title);
Style styleOf(std::string_view genre);
Vibe trackProfile(std::string_view artist, std::string_view title = {});

// Measure percussive onsets and tone balance in 10 ms slices. The same meter runs
// on imported songs and broadcast music so mastering volume has less influence.
class MusicMeter {
public:
    void feed(Audio samples);
    Vibe measure(Vibe tags = {}) const;
    float gain() const;
private:
    int count = 0;
    static constexpr int phases = 5, step = rate / (100 * phases);
    struct Band { double power = 0; float logPower = 0; };
    std::array<Band, phases> highs{}, lows{}, full{};
    float previous = 0, bass = 0;
    double sum = 0, highSum = 0, bassSum = 0, total = 0, totalHigh = 0;
    float peak = 0;
    size_t ticks = 0;
    std::vector<float> envelope;
};

std::optional<Song> scanSong(const std::string& path, Track track);
// The same song from an earlier scan, with its tempo and energy in the track.
Song knownSong(const std::string& path, Track track, Frame frames, float gain);
Vibe recentVibe(const std::deque<Track>& history);
float vibeDistance(Vibe song, Vibe recent);

} // namespace radio
