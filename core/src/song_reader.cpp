#include "song_reader.hpp"

#include <algorithm>

namespace radio {

SongReader::SongReader(const Song& file) : song(file), decoder(song.path), end(song.frames) {}

size_t SongReader::read(std::span<Stereo> out) {
    size_t written = 0;
    while (!out.empty() && remaining() > 0) {
        if (offset == pcm.size()) {
            if (decoder.done()) {
                // Shorter than it was measured: replaced, or on a card that was
                // removed. End within a normal fade instead of never.
                end = std::min(end, cursor + rate * 3 / 2);
                const size_t n = std::min(out.size(), size_t(remaining()));
                std::fill_n(out.begin(), n, Stereo{});
                cursor += Frame(n);
                written += n;
                break;
            }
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
