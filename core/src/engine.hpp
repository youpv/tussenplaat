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
    // The filler is the listener's own music app. Artist, title and times are
    // then empty: the adapter already has them from that app.
    bool external = false;
    int64_t utcMs = 0;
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

// Which of the tracks the listener's music app can start now (its queue, or
// tracks it prepared earlier) suits this moment best. order holds indices into
// the list that was passed, best first, and leaves out known mismatches such as
// hardcore. Equal scores keep the order of the list. An empty list, or one with
// only mismatches, gives an empty order so the adapter can use local music.
// targetMs is how long the music should be heard, 0 when
// there is no preference: a detected break, or the rest of the radio song that
// skip() would replace right now. The ranking compares it with durationMs
// minus the 3 s the adapter stops before the end of a track.
// Call it once external() shows a new request, or before skip() for a preview.
struct Ranking {
    std::vector<int> order;
    int targetMs = 0;
};

// leave, away and rejoin only occur with the external source: radio fading to
// silence, silence while the other app plays, and radio fading back in.
enum class Stage { radio, enter, music, handoff, back, jump, leave, away, rejoin };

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

// Optional second filler source: the music app the listener has already set
// up on Android (Spotify through its MediaSession). Its sound never passes
// through the engine. While the source is available, every filler (detected
// break, skip button, ignored programme) fades the radio to silence in the
// usual 750 ms and raises ONE request instead of opening a local file. The
// block itself is never rendered. render() keeps returning full buffers (of
// silence) and feed() keeps filling TimeShift for the whole song.
//
//   adapter                             engine
//   external(true)                      idle
//   poll external()                     requested with a new id: start one whole song
//   externalStarted(id, remainingMs)    playing. false: too late, pause the app again
//   externalRemaining(id, remainingMs)  optional, see below
//   externalEnded(id)                   natural end. Next poll: returning (pause the
//                                       app) or requested with a new id (next song)
//   externalFailed(id)                  refused, unavailable or dropped out
//
// Every callback repeats the id of its request. An id other than the newest,
// or a callback in the wrong state, is ignored, so late callbacks are harmless.
//
// requested   Raised when the radio starts to fade (at once when it is already
//             silent). No externalStarted within 3 s of rendered audio counts as
//             a failure. A failure before the first sample starts a local song
//             from its first sample once the radio is silent. The radio cursor
//             stays parked at the block, so nothing is skipped or dropped.
//             After any failure the rest of that filler is local (or silent
//             until the radio can resume when there is no local file). The
//             next filler asks again.
// playing     A song is never cut short, also when the radio resumed earlier.
//             The return is decided at externalEnded(id): the radio then fades in
//             from silence in 750 ms at the same safe position the local music
//             uses (including a pending live()), or a new request follows when the
//             block is not over yet. externalFailed(id) while playing does the
//             same, but continues with local music when the block is not over.
// remainingMs Pass it only when the app's position and duration are
//             trustworthy, else -1 (withdraw or correct it later with
//             externalRemaining). The engine counts it down in rendered frames
//             and uses it for one thing: fading the radio in during the last
//             1.5 s of the song when the return is already possible. Without
//             it, or when the block is not over, only externalEnded(id) decides.
//             There is no watchdog: an app that is paused or killed mid-song
//             must be reported with externalFailed(id).
// returning   The radio is fading in. The app must be silent at the end of its
//             song at the latest. It stays that way in idle and off.
// more        Hint while playing: when the song ended now, the engine would ask
//             for another one. Lets the adapter decide before the track changes
//             whether the app may run on into its next song.
// enough      The listener has only just tuned in, during a break that is now
//             over. They asked for the radio, so silence the app and report
//             externalFailed(id). Never raised once half of the song was heard.
//
// external(false) while requested falls back to local music. While playing the
// song still runs to its end and only the songs after it are local. Without
// external(true) nothing in this section applies and the local mode is as before.
struct External {
    enum class State { off, idle, requested, playing, returning };
    State state = State::off;
    int request = 0;
    bool more = false;
    bool enough = false;
};

// On device the JNI adapter serializes commands, input and rendering. Offline replays drive
// the same interface directly with the original input clock and no Android dependencies.
class Engine {
public:
    explicit Engine(const std::string& station, Monitor monitor = {});
    ~Engine();
    void configure(Options options);
    void programmes(std::vector<Show> ignored);
    void avoid(std::vector<Track> songs, std::vector<std::string> artists = {}, bool skipBandsIL = false);
    // resumed: the listener paused. When more was missed than the server
    // repeats, continue live instead of playing up to the hole and jumping.
    void connect(int icyInterval, bool resumed = false);
    void history(Bytes mp3);
    void feed(Bytes data, int64_t receivedAtMs, bool eof = false);
    // Out-of-band title from the same stream, relative to the write head.
    // Confirmed commercial messages carry their slot length and original
    // broadcast time. ICY blanks and ordinary music titles have neither.
    void streamTitle(std::string title, int behindMs, int spotMs = 0, int64_t spotStartMs = 0);
    void preRoll(int durationMs);
    void metadata(Metadata track);
    void folder(std::vector<Song> songs);
    void add(Song song);
    // Paths of the local songs that were played, the last one first.
    std::vector<std::string> heard() const;
    void remember(const std::vector<std::string>& paths);
    int render(std::span<Stereo> out);
    // During a song on the radio, skip() replaces all that is left of that
    // song: the radio stays parked and resumes at the first sample after it,
    // however long the replacing music lasts. Music that ends sooner is
    // followed by more music, never by the same song. The end comes from the
    // playlist once ICY confirmed its start, from the first later title or
    // detected break, or else from waiting for a new title for at most eight
    // minutes of that title. With a presenter, a stale title or no title at
    // all it is the plain button: one song, then the radio where it is then.
    void skip();
    void live();
    Ranking rank(const std::vector<Candidate>& tracks) const;
    Snapshot snapshot() const;
    void external(bool available);
    External external() const;
    bool externalStarted(int request, int remainingMs = -1);
    void externalRemaining(int request, int remainingMs);
    void externalEnded(int request);
    void externalFailed(int request);
private:
    struct Impl;
    std::unique_ptr<Impl> impl;
};

} // namespace radio
