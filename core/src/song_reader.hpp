#pragma once

#include "music.hpp"
#include "song_file.hpp"

namespace radio {

// Keep an open descriptor and one decoded chunk. A long personal track does not
// need to be held as uncompressed stereo in the phone's memory.
class SongReader {
public:
    explicit SongReader(const Song& file);
    size_t read(std::span<Stereo> out);
    Frame position() const { return cursor; }
    Frame remaining() const { return song.frames - cursor; }
    const Song song;
private:
    SongFile input;
    Mp3 decoder;
    Samples pcm;
    size_t offset = 0;
    Frame cursor = 0;
};

} // namespace radio
