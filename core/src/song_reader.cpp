#include "song_reader.hpp"

#include <algorithm>
#include <array>

namespace radio {

SongReader::SongReader(const Song& file) : song(file), input(song.path, std::ios::binary) {}

size_t SongReader::read(std::span<Stereo> out) {
    size_t written = 0;
    while (!out.empty() && remaining() > 0) {
        if (offset == pcm.size()) {
            if (!input) break;
            std::array<uint8_t, 16384> data;
            input.read(reinterpret_cast<char*>(data.data()), data.size());
            pcm = decoder.decode({data.data(), size_t(input.gcount())}, input.eof());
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
