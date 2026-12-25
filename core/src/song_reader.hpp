#pragma once

#include "music.hpp"
#include "song_decoder.hpp"

namespace radio {

// Keep an open descriptor and one decoded chunk. A long personal track does not
// need to be held as uncompressed stereo in the phone's memory.
class SongReader {
public:
    explicit SongReader(const Song& file);
    size_t read(std::span<Stereo> out);
    Frame position() const { return cursor; }
    Frame remaining() const { return end - cursor; }
    // The file is gone or unreadable. Nothing was played yet.
    bool failed() const { return decoder.failed(); }
    const Song song;
private:
    SongDecoder decoder;
    Samples pcm;
    size_t offset = 0;
    Frame cursor = 0, end;
};

} // namespace radio
