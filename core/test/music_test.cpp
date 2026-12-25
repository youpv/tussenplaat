#include "music.hpp"
#include "song_reader.hpp"
#include "test.hpp"

#include <fcntl.h>
#include <fstream>
#include <filesystem>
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

// 0.6 s of 15 kHz after 15.4 s of silence at 44.1 kHz. The tone must keep its
// strength on the way to 48 kHz, and a WAV copy must give the same samples.
static void losslessFiles() {
    const std::string flac = "core/test/tone.flac", wav = "build/tone.wav";
    const auto song = scanSong(flac, {"Queen", "Test", {Style::rock}});
    CHECK(song && song->frames == 16 * rate);
    Samples pcm(size_t(song->frames));
    CHECK(SongReader(*song).read(pcm) == pcm.size());
    double before = 0, tone = 0;
    for (int i = 0; i < 15 * rate; ++i) before = std::max<double>(before, std::abs(pcm[i].left));
    for (int i = 0; i < rate / 4; ++i) tone += std::pow(double(pcm[15 * rate + 3 * rate / 5 + i].left), 2);
    const auto loud = std::sqrt(tone / (rate / 4));
    CHECK(before == 0);
    // A sine at half of full scale. Linear interpolation would leave 67% of it.
    CHECK(std::abs(loud / (32768 * .5 / std::sqrt(2)) - 1) < .02);

    const int hz = 96000, frames = hz * 16;
    std::vector<uint8_t> file(44 + size_t(frames) * 6);
    const auto put = [&](size_t at, uint32_t value, int bytes) {
        for (int i = 0; i < bytes; ++i) file[at + i] = uint8_t(value >> (8 * i));
    };
    std::memcpy(file.data(), "RIFF....WAVEfmt ", 16);
    std::memcpy(file.data() + 36, "data", 4);
    put(4, uint32_t(file.size() - 8), 4);
    put(16, 16, 4); put(20, 1, 2); put(22, 2, 2); put(24, hz, 4); put(28, hz * 6, 4); put(32, 6, 2); put(34, 24, 2);
    put(40, uint32_t(frames) * 6, 4);
    for (int i = 0; i < frames; ++i) {
        // Left can be heard. Right lies above the 48 kHz output's range.
        put(44 + size_t(i) * 6, uint32_t(int(4e6 * std::sin(i * 2 * 3.14159265358979 * 1000 / hz))), 3);
        put(47 + size_t(i) * 6, uint32_t(int(4e6 * std::sin(i * 2 * 3.14159265358979 * 30000 / hz))), 3);
    }
    std::ofstream(wav, std::ios::binary).write(reinterpret_cast<const char*>(file.data()), std::streamsize(file.size()));
    const auto high = scanSong(wav, {"Queen", "Test", {Style::rock}});
    CHECK(high && high->frames == 16 * rate);
    CHECK(SongReader(*high).read(pcm) == pcm.size());
    double left = 0, right = 0;
    for (int i = rate; i < 15 * rate; ++i) {
        left = std::max<double>(left, std::abs(pcm[i].left));
        right = std::max<double>(right, std::abs(pcm[i].right));
    }
    CHECK(std::abs(left - 4e6 / 256) < 40 && right < 40);
    std::ofstream(wav, std::ios::binary).write("RIFF", 4);
    CHECK(!scanSong(wav, {}));
    std::cout << "lossless: 44.1 kHz FLAC and 96 kHz 24-bit WAV, tone " << loud << ", alias " << right << "\n";
}

// A song is opened again long after it was measured. By then it can be cut
// short or gone, for instance on a card that was removed.
static void changedFile() {
    const std::string path = "build/changed.mp3", document = "content://music/1";
    std::filesystem::copy_file("assets/music/beachbum.mp3", path, std::filesystem::copy_options::overwrite_existing);
    // Android hands out a descriptor instead of a path.
    SongFile::opener = [](const std::string& name) {
        return name == "content://music/1" ? ::open("build/changed.mp3", O_RDONLY) : -1;
    };
    const auto song = scanSong(document, {"Kevin MacLeod", "Beach Bum", {}});
    const auto file = scanSong(path, {"Kevin MacLeod", "Beach Bum", {}});
    CHECK(song && file && song->frames == file->frames && song->gain == file->gain);
    CHECK(!scanSong("content://music/2", {}));
    std::filesystem::resize_file(path, 400'000); // 20 s
    SongReader reader(*song);
    std::array<Stereo, 960> audio;
    while (reader.remaining()) CHECK(reader.read(audio) == audio.size() || !reader.remaining());
    CHECK(!reader.failed() && reader.position() > 19 * rate && reader.position() < 23 * rate);
    std::filesystem::remove(path);
    CHECK(SongReader(*song).failed());
    SongFile::opener = nullptr;
    std::cout << "changed file: ends within a fade, a missing one is recognised\n";
}

int main(int argc, char** argv) {
    CHECK(argc >= 2);
    changedFile();
    for (int i = 1; i < argc; ++i) fullSong(argv[i]);
    genreFilter(argv[1]);
    losslessFiles();
}
