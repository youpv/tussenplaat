#pragma once

#include "benchmark.hpp"
#include "song_reader.hpp"
#include <cstring>

namespace benchmark {

// Independently decode the originals in order. Never seek the reference decoder,
// even when the implementation drops a whole commercial block from its cursor.
class Audit {
public:
    explicit Audit(Song broadcast, bool verbose = false) : original(broadcast), verbose(verbose) {}
    void observe(const Rendered& s) {
        const auto n = Frame(s.pcm.size());
        CHECK(n > 0 && n <= Frame(radio.size()));
        last = s.stage;
        if (s.radioAt >= 0) {
            CHECK(s.radioAt >= original.position());
            if (original.position() == 0) {
                // The first complete MP3 frame that satisfies the lookahead
                // can overshoot its target by a fraction of a packet.
                CHECK(s.radioAt < 1152);
            } else if (s.radioAt != original.position()) {
                skipped.push_back({original.position(), s.radioAt});
                if (verbose) std::cout << "  resume " << seconds(s.radioAt) << "s after "
                    << seconds(s.radioAt - original.position()) << "s excluded\n";
            }
            while (original.position() < s.radioAt) {
                size_t skip = std::min<Frame>(trash.size(), s.radioAt - original.position());
                CHECK(original.read(std::span(trash).first(skip)) == skip);
            }
            CHECK(original.read(std::span(radio).first(n)) == size_t(n));
        }
        if (s.stage == Stage::radio) {
            CHECK(!current && !incoming);
            CHECK(!std::memcmp(s.pcm.data(), radio.data(), n*sizeof(Stereo)));
            cleanFrames += n;
            return;
        }
        if (s.stage == Stage::jump) return;
        if (s.stage == Stage::leave || s.stage == Stage::away || s.stage == Stage::rejoin) return outside(s, n);
        CHECK(s.song);
        read(current, *s.song, s.songAt, std::span(music).first(n));
        if (s.incoming) read(incoming, *s.incoming, s.incomingAt, std::span(second).first(n));
        if (s.stage != Stage::music) {
            CHECK(s.fade >= rate/4 && s.progress + n <= s.fade);
            if (s.stage == Stage::handoff || s.stage == Stage::back) {
                CHECK(s.songAt + (s.fade - s.progress) == s.song->frames);
                CHECK(s.fade == rate * 3 / 2);
            }
            if (s.progress == 0) {
                if (s.stage == Stage::back) ++returns;
                CHECK(fading == 0);
            }
            CHECK(fading == s.progress);
            fading += n;
            if (fading == s.fade) fading = 0;
        } else CHECK(fading == 0);

        for (Frame i = 0; i < n; ++i) {
            const double x = s.fade ? double(s.progress+i)/(s.fade-1) : 0;
            const double w = (3-2*x)*x*x;
            auto checkChannel = [&](int16_t Stereo::*channel) {
                const double a = music[i].*channel * double(s.song->gain);
                double expected = a;
                switch (s.stage) {
                case Stage::enter: expected = (1-w)*(radio[i].*channel) + w*a; break;
                case Stage::back: expected = (1-w)*a + w*(radio[i].*channel); break;
                case Stage::handoff: expected = (1-w)*a + w*(second[i].*channel)*s.incoming->gain; break;
                default: break;
                }
                CHECK(std::abs(s.pcm[i].*channel - std::clamp(std::lround(expected),-32768L,32767L)) <= 1);
            };
            checkChannel(&Stereo::left);
            checkChannel(&Stereo::right);
        }
        if (current->remaining() == 0) {
            CHECK(s.stage == Stage::back || s.stage == Stage::handoff);
            CHECK(s.progress + n == s.fade);
            current = std::move(incoming);
            ++completed;
        }
    }

    void check() const {
        CHECK(!current && !incoming && fading == 0);
        CHECK(cleanFrames > 0 && started == completed && completed >= returns);
    }

    Frame radioPosition() const { return original.position(); }
    int started = 0, completed = 0, returns = 0;
    // The external source: fades of the radio alone, and silence in between.
    int departures = 0, rejoins = 0;
    Frame silence = 0, rejoinFade = 0;
    Stage last = Stage::radio;
    Frame cleanFrames = 0;
    Intervals skipped;
private:
    SongReader original;
    bool verbose;
    std::array<Stereo, 960> radio{}, music{}, second{};
    std::array<Stereo, 8192> trash{};
    std::unique_ptr<SongReader> current, incoming;
    Frame fading = 0;

    void outside(const Rendered& s, Frame n) {
        CHECK(!current && !incoming && !s.song && !s.incoming);
        if (s.stage == Stage::away) {
            CHECK(s.radioAt < 0 && fading == 0);
            for (auto v : s.pcm) CHECK(v.left == 0 && v.right == 0);
            silence += n;
            return;
        }
        CHECK(s.radioAt >= 0 && s.fade > 1 && s.progress + n <= s.fade && fading == s.progress);
        if (s.progress == 0) {
            ++(s.stage == Stage::leave ? departures : rejoins);
            if (s.stage == Stage::rejoin) rejoinFade = s.fade;
        }
        for (Frame i = 0; i < n; ++i) {
            const double x = double(s.progress+i)/(s.fade-1);
            const double w = (3-2*x)*x*x, gain = s.stage == Stage::rejoin ? w : 1-w;
            CHECK(std::abs(s.pcm[i].left - std::lround(gain*radio[i].left)) <= 1);
            CHECK(std::abs(s.pcm[i].right - std::lround(gain*radio[i].right)) <= 1);
        }
        fading += n;
        if (fading == s.fade) fading = 0;
    }

    void read(std::unique_ptr<SongReader>& reader, const Song& song, Frame at, std::span<Stereo> out) {
        if (!reader) {
            CHECK(at == 0);
            reader = std::make_unique<SongReader>(song);
            ++started;
            if (verbose) std::cout << "  full track " << song.track.title << " (" << seconds(song.frames) << "s)\n";
        }
        CHECK(reader->song.path == song.path && at == reader->position());
        CHECK(reader->read(out) == out.size());
    }
};

} // namespace benchmark
