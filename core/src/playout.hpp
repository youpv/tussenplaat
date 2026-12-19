#pragma once

#include "breaks.hpp"
#include "broadcast.hpp"
#include "clock.hpp"
#include "library.hpp"
#include "song_reader.hpp"
#include "timeshift.hpp"

namespace radio {

// Input and output have independent clocks. While a song plays, the cursor
// parked at the break keeps the first clean radio samples alive in TimeShift.
class Playout {
public:
    Playout(TimeShift& stream, Broadcast& info, AirClock& clock, Breaks& breaks,
            const StationProfile& profile, Monitor monitor = {});
    int render(std::span<Stereo> out);
    void configure(Options options);
    void add(Song song) { library.add(std::move(song)); }
    void skip();
    void live();
    Snapshot snapshot() const;
private:
    static constexpr int quantum = rate / 50;
    static constexpr Frame fadeIn = rate * 3 / 4;
    static constexpr Frame fadeOut = rate * 3 / 2;
    TimeShift& stream;
    Broadcast& info;
    AirClock& clock;
    Breaks& breaks;
    const StationProfile& profile;
    Monitor monitor;
    Options options;
    Library library;

    Frame cursor = 0, onAir = 0, fadePosition = 0, fadeLength = 0;
    Stage stage = Stage::radio;
    bool started = false, waiting = true, toLive = false, manual = false;
    Content reason = Content::manual;
    const Break* current = nullptr;
    Vibe recent;
    std::unique_ptr<SongReader> song, incoming;
    std::array<Stereo, quantum> other{};
    Samples departing;

    Frame lead() const { return options.lookahead * rate; }
    Frame edge() const { return std::max<Frame>(0, stream.head() - lead()); }
    Frame safeReturn(Frame desired) const;
    Frame target() const;
    bool choose(std::unique_ptr<SongReader>& reader);
    bool startMusic(const Break* block);
    bool finishMusic();
    void transition(Stage stage, Frame length);
    int radio(std::span<Stereo> out);
    int music(std::span<Stereo> out);
    int jump(std::span<Stereo> out);
};

} // namespace radio
