#include "benchmark.hpp"

#include <cstring>
#include <filesystem>

using namespace radio;
using namespace benchmark;

namespace {

// Model one new connection per second. Use only complete signatures in the
// available audio, with no ICY title at all on the optional earlier segment.
// The independent two-MP3 test below checks real cross-encoder alignment.
struct Starts {
    int total = 0, inAd = 0, missed = 0, dj = 0, news = 0;
};

Starts simulate(const std::vector<Measurement>& input, Frame history, int lookahead) {
    const auto ads = labels("ad"), talk = labels("dj"), news = labels("news");
    const Frame burst = rate*64/3; // 512,000 bytes at 192 kbit/s
    const Frame cursor = burst - lookahead*rate;
    std::array<Frame,int(Cue::speech)+1> required{};
    for (const auto& sig : npo2Signatures()) required[int(sig.cue)] = sig.length();
    required[int(Cue::speech)] = 3*rate;
    Starts result;
    auto first = input.begin();
    for (Frame start = 0; start + burst < input.back().signal.time; start += rate) {
        Breaks timeline;
        auto detector = detectorFor("npo2", timeline);
        while (first != input.end() && first->signal.time < start-history) ++first;
        for (auto it = first; it != input.end() && it->signal.time <= start+burst; ++it) {
            auto [s, programme] = *it;
            s.time -= start;
            if (s.time + history >= required[int(s.cue)])
                detector->observe(s, s.time >= 0 && programme);
        }
        ++result.total;
        const auto* part = timeline.next(cursor, {});
        const bool covered = part && part->begin <= cursor;
        const Intervals firstSample{{start+cursor, start+cursor+1}};
        if (overlap(ads, firstSample)) {
            ++result.inAd;
            if (!covered) ++result.missed;
        } else if (covered) {
            if (overlap(talk, firstSample)) ++result.dj;
            if (overlap(news, firstSample)) ++result.news;
        }
    }
    std::cout << lookahead << " s ahead, " << seconds(history) << " s prior, "
              << result.total << " simulated starts, " << result.missed << "/" << result.inAd
              << " missed inside ads, " << result.dj << " DJ and " << result.news << " news skipped\n";
    return result;
}

std::vector<uint8_t> read(const std::string& path, Frame offset, size_t count) {
    std::ifstream input(path, std::ios::binary);
    std::vector<uint8_t> bytes(count);
    CHECK(input.seekg(offset));
    CHECK(input.read(reinterpret_cast<char*>(bytes.data()), count));
    return bytes;
}

void alignment() {
    const auto track = Mp3().decode(read("assets/music/impactmoderato.mp3", 0, 680000), true);
    const auto recording = Audio(track);
    const auto history = recording.first(rate*30);
    const auto live = recording.subspan(903*1152);
    const auto aligned = earlierAudio(history, live);
    CHECK(aligned.size() == rate*43/2 && aligned.data()+aligned.size() == live.data());
    CHECK(earlierAudio(history, recording.last(rate*3)).empty());
    CHECK(earlierAudio(history, Samples(rate*2)).empty());
    CHECK(earlierAudio(history, live.first(rate)).empty());
}

// Two independent Icecast connections to the same live broadcast. The
// lower-rate file starts at firstPacket in the full-rate reference recording.
// Simulate the measured 903-packet head start of the 96 kbit/s burst. Verify
// the very first 20 ms of output, before any new packets have arrived.
void paired(const std::string& mainPath, const std::string& historyPath, Frame firstPacket) {
    constexpr Frame packet = 1152, ahead = 903, burst = 896;
    constexpr Frame contextBytes = 384*1024;
    const Frame lowPackets = std::filesystem::file_size(historyPath) / 288;
    const Frame highPackets = std::filesystem::file_size(mainPath) / 576;
    const auto song = fixtures::library().front();
    int total = 0, matched = 0, inside = 0, missed = 0, missedAlone = 0, incorrect = 0;
    auto listen = [&](Frame when, bool ad) {
        const Frame mainPacket = when/packet - 389; // 21.336 s decoded, less the 12 s lead.
        const Frame lowPacket = mainPacket - firstPacket - ahead;
        if (lowPacket < 0 || lowPacket + (contextBytes+287)/288 > lowPackets ||
            mainPacket + burst > highPackets) return;
        const auto primary = read(mainPath, mainPacket*576, burst*576);
        const auto earlier = read(historyPath, lowPacket*288, contextBytes);
        const auto pcm = Mp3().decode(primary);
        const auto previous = Mp3().decode(earlier,true);
        const auto aligned = earlierAudio(previous, pcm);
        if (!aligned.empty()) {
            CHECK(aligned.data()+aligned.size() == previous.data()+ahead*packet);
            ++matched;
        }
        ++total;
        auto play = [&](bool withHistory) {
            Engine player("npo2");
            player.connect(0);
            player.add(song);
            if (withHistory) player.history(earlier);
            for (size_t pos=0; pos<primary.size(); pos+=8192)
                player.feed(Bytes(primary).subspan(pos,std::min<size_t>(8192,primary.size()-pos)),0);
            std::array<Stereo,960> output;
            CHECK(player.render(output) == int(output.size()));
            const auto view = player.snapshot();
            if (!view.filler) {
                CHECK(pcm.size()-12*rate == 389*packet);
                CHECK(!std::memcmp(pcm.data()+389*packet, output.data(), sizeof(output)));
            }
            return view.filler;
        };
        const bool got = play(true);
        if (ad) {
            ++inside;
            if (!play(false)) ++missedAlone;
            if (!got) ++missed;
        } else if (got) ++incorrect;
    };
    for (auto section : labels("ad"))
        for (auto at = section.begin+rate; at+rate < section.end; at+=rate) listen(at,true);
    for (auto type : {"news", "dj"})
        for (auto section : labels(type))
            if (section.end-section.begin > 3*rate) listen((section.begin+section.end)/2,false);
    std::cout << "Paired NPO bursts: " << matched << "/" << total << " aligned, "
              << inside << " ad starts, " << missedAlone << " missed alone, " << missed
              << " missed with history, " << incorrect << " false skips on talk/news\n";
    CHECK(total > inside && inside > 0 && matched == total);
    CHECK(missed == 0 && missed < missedAlone && incorrect == 0);
}

} // namespace

int main(int argc, char** argv) {
    if (argc == 4) {
        paired(argv[1], argv[2], std::stoll(argv[3]));
        return 0;
    }
    CHECK(argc == 1);
    alignment();
    const auto input = signals();
    for (int lead : {10,12,15}) {
        const auto alone = simulate(input, 0, lead);
        const auto earlier = simulate(input, rate*43/2, lead);
        CHECK(alone.inAd == earlier.inAd && earlier.inAd > 0);
        CHECK(earlier.missed < alone.missed && earlier.dj == 0 && earlier.news == 0);
    }
}
