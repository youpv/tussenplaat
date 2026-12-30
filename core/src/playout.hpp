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
    void programmes(std::vector<Show> ignored);
    void avoid(std::vector<Track> tracks, std::vector<std::string> artists = {}, bool skipBandsIL = false) {
        library.avoid(std::move(tracks), std::move(artists), skipBandsIL);
        titlesChanged();
    }
    void titlesChanged();
    std::vector<std::string> heard() const { return library.heard(); }
    void remember(const std::vector<std::string>& paths) { library.remember(paths); }
    void folder(std::vector<Song> songs) { library.folder(std::move(songs)); }
    void add(Song song) { library.add(std::move(song)); }
    void skip();
    // from: the first position that counts as live, after a gap in reception.
    void live(Frame from = 0);
    Ranking rank(const std::vector<Candidate>& tracks) const;
    Snapshot snapshot() const;
    // The contract of the external source is documented at External in engine.hpp.
    void external(bool available);
    External external() const;
    bool externalStarted(int request, int remainingMs = -1);
    void externalRemaining(int request, int remainingMs);
    void externalEnded(int request);
    void externalFailed(int request);
private:
    static constexpr int quantum = rate / 50;
    static constexpr Frame fadeIn = rate * 3 / 4;
    static constexpr Frame fadeOut = rate * 3 / 2;
    static constexpr Frame patience = 3 * rate;
    static constexpr Frame longestSong = 8 * 60 * rate;
    TimeShift& stream;
    Broadcast& info;
    AirClock& clock;
    Breaks& breaks;
    const StationProfile& profile;
    Monitor monitor;
    Options options;
    Library library;

    Frame cursor = 0, onAir = 0, fadePosition = 0, fadeLength = 0, liveFrom = 0;
    Stage stage = Stage::radio;
    bool started = false, waiting = true, toLive = false, manual = false;
    Content reason = Content::manual;
    const Break* current = nullptr;
    struct Selection {
        Show slot;
        Break interval{Content::show, 0, 0};
    };
    std::vector<Selection> shows;
    struct Omitted {
        Frame title;
        Break interval;
    };
    std::vector<Omitted> omitted;
    // What is left of the radio song the listener skipped, measured from the
    // position and time of the button. end stays open until it is known.
    Break skipped{Content::manual, 0, 0};
    Frame skipAt = 0;
    int64_t skipMs = 0;
    Vibe recent;
    std::unique_ptr<SongReader> song, incoming;
    std::array<Stereo, quantum> other{};
    Samples departing;

    // over: the song ended or the request failed, and the stage is not yet
    // silent enough to act on it.
    enum class Outside { none, requested, playing, over };
    Outside outside = Outside::none;
    bool source = false, localOnly = false, localFirst = false;
    int request = 0;
    Frame patienceLeft = 0, left = openEnd, elapsed = 0;

    // Someone who starts the radio during a break wants the radio, not a whole
    // song. The music they get meanwhile may end early. See startMusic().
    static constexpr Frame tuning = 15 * rate;
    Frame tuned = 0;
    bool brief = false;

    Frame lead() const { return options.lookahead * rate; }
    Frame edge() const { return std::max<Frame>(0, stream.head() - lead()); }
    void alignShows();
    std::optional<Frame> songEnd(Frame at, int64_t utcMs, Frame from, Frame* opening = nullptr) const;
    const Break* next(Frame at) const;
    Frame destination(const Break*& block) const;
    bool buffered(Frame at) const;
    Frame landing(const Break*& block) const;
    bool resume();
    void ask();
    void fail();
    void settle();
    int away(std::span<Stereo> out);
    Frame target(bool queue = false) const;
    bool choose(std::unique_ptr<SongReader>& reader);
    bool startMusic(const Break* block);
    bool finishMusic();
    void transition(Stage stage, Frame length);
    int radio(std::span<Stereo> out);
    int music(std::span<Stereo> out);
    bool depart(Frame dest, Frame length);
    int jump(std::span<Stereo> out);
};

} // namespace radio
