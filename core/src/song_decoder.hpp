#pragma once

#include "audio.hpp"
#include "song_file.hpp"

#include <memory>

namespace radio {

// Band-limited conversion to the 48 kHz output clock. Linear interpolation
// loses 3 dB at 15 kHz on a 44.1 kHz file, which defeats a lossless source.
class Resampler {
public:
    explicit Resampler(int hz);
    void feed(std::span<const float> stereo, Samples& out);
    void finish(Samples& out);
private:
    void produce(Samples& out, int64_t until);
    int hz, step, phases, half;
    std::vector<float> table, pending;
    int64_t first, received = 0, produced = 0;
};

// One file, decoded in chunks of 48 kHz stereo. The contents decide the
// format: MP3, FLAC or WAV. The file name is never consulted.
class SongDecoder {
public:
    explicit SongDecoder(const std::string& path);
    ~SongDecoder();
    // An empty chunk doesn't mean the end. Only done() does.
    Samples next();
    bool done() const { return ended; }
    bool failed() const { return broken; }
private:
    struct Lossless;
    SongFile input;
    Mp3 mp3;
    std::unique_ptr<Lossless> lossless;
    bool ended = false, broken = false;
};

} // namespace radio
