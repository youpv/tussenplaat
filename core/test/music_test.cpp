#include "music.hpp"
#include "song_reader.hpp"
#include "test.hpp"

#include <array>
#include <cmath>
#include <cstring>
#include <iomanip>
#include <sstream>

using namespace radio;

static void genreFilter(const std::string& path) {
    auto classic = trackProfile("Queen");
    CHECK(trackProfile("Queen", "Bohemian Rhapsody").era == 1975);
    CHECK(trackProfile("Billy Joel", "Piano Man").era == 1973);
    for (const auto& tag : {"Happy Hardcore", "EDM", "Hardstyle", "Gabber", "Dance / hardcore", "Techno"}) {
        CHECK(styleOf(tag) == Style::excluded);
        CHECK(!std::isfinite(vibeDistance({styleOf(tag), 1975, 107, .64f}, classic)));
    }
    CHECK(styleOf("R&B") == Style::soul);
    CHECK(styleOf("Pop/Rock") == Style::rock);
    CHECK(!std::isfinite(vibeDistance({Style::pop, 1975, 182, .64f}, classic)));
    CHECK(!std::isfinite(vibeDistance({Style::unknown, 2000, 100, .4f}, classic)));
    CHECK(scanSong(path, {"DJ Paul Elstak", "Rainbow in the Sky", {Style::pop}})->track.vibe.style == Style::excluded);
    CHECK(scanSong(path, {"Queen", "Happy Hardcore remix", {Style::rock}})->track.vibe.style == Style::excluded);
    CHECK(scanSong(path, {"Queen", "Radio Ga Ga", {}})->track.vibe.era == 1984);
    CHECK(!scanSong("missing-file.mp3", {}));
}

static void fullSong(const std::string& path) {
    const auto song = scanSong(path, {});
    CHECK(song);
    std::ifstream source(path, std::ios::binary);
    std::vector<uint8_t> bytes(std::istreambuf_iterator<char>(source), {});
    const auto expected = Mp3().decode(bytes, true);
    CHECK(song->frames == Frame(expected.size()));
    SongReader reader(*song);
    std::array<Stereo, 955> audio;
    Frame position = 0;
    while (reader.remaining()) {
        auto n = reader.read(audio);
        CHECK(n > 0);
        CHECK(!std::memcmp(expected.data() + position, audio.data(), n * sizeof(Stereo)));
        position += n;
        CHECK(reader.position() == position);
    }
    CHECK(position == song->frames && reader.read(audio) == 0);
    std::cout << path << "  " << position << " stereo frames read to EOF\n";
}

int main(int argc, char** argv) {
    CHECK(argc >= 2);
    for (int i = 1; i < argc; ++i) fullSong(argv[i]);
    genreFilter(argv[1]);
}
