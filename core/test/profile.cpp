#include "music.hpp"
#include <array>
#include <fstream>
#include <iomanip>
#include <iostream>

using namespace radio;

// Extract non-audible measurements for the portable music evaluation. Offsets point
// to the same compressed Icecast bytes as the replay, before stripping the MP3 frames.
int main(int argc, char** argv) {
    if (argc != 5) return 2;
    std::ifstream input(argv[1], std::ios::binary);
    input.seekg(std::stoll(argv[2]));
    auto remaining = std::stoll(argv[3]);
    Mp3 decoder;
    MusicMeter meter;
    std::array<uint8_t, 8192> network;
    Frame processed = 0;
    while (input && remaining > 0) {
        auto n = std::min<int64_t>(remaining, network.size());
        input.read(reinterpret_cast<char*>(network.data()), n);
        remaining -= input.gcount();
        auto samples = decoder.decode({network.data(), size_t(input.gcount())}, input.eof() || remaining == 0);
        meter.feed(samples);
        processed += samples.size();
    }
    if (processed < 15 * rate) return 3;
    auto measured = meter.measure(trackProfile(argv[4]));
    std::cout << std::fixed << std::setprecision(3) << measured.bpm << '\t' << measured.energy << '\n';
}
