#include "song_reader.hpp"

#include <algorithm>

namespace radio {

SongReader::SongReader(const Song& file) : song(file), decoder(song.path) {}

size_t SongReader::read(std::span<Stereo> out) {
    size_t written = 0;
    while (!out.empty() && remaining() > 0) {
        if (offset == pcm.size()) {
            if (decoder.done()) break;
            pcm = decoder.next();
            offset = 0;
            if (pcm.empty()) continue;
        }
        const size_t n = std::min({pcm.size() - offset, out.size(), size_t(remaining())});
        std::copy_n(pcm.data() + offset, n, out.data());
        cursor += n;
        written += n;
        offset += n;
        out = out.subspan(n);
    }
    return written;
}

} // namespace radio
