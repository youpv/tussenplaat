#include "broadcast.hpp"
#include "clock.hpp"
#include "test.hpp"
#include "timeshift.hpp"

#include <algorithm>
#include <cstring>
#include <fstream>

using namespace radio;

static void icyPackets() {
    const std::string text = "StreamTitle='Guns N' Roses - November Rain';";
    std::string stream = "abcd";
    stream += char(3);
    stream += text;
    stream.resize(5 + 48, 0);
    stream += "efgh";
    stream += char(0);
    stream += "ijkl";
    for (size_t chunk = 1; chunk <= stream.size(); ++chunk) {
        Icy icy(4);
        std::string song, sound;
        auto raw = Bytes(reinterpret_cast<const uint8_t*>(stream.data()), stream.size());
        for (size_t i = 0; i < stream.size(); i += chunk) {
            icy.feed(raw.subspan(i, std::min(chunk, raw.size() - i)), [&](Bytes data) {
                sound.append(reinterpret_cast<const char*>(data.data()), data.size());
            }, [&](std::string value) {
                CHECK(sound == "abcd" && song.empty());
                song = std::move(value);
            });
        }
        CHECK(sound == "abcdefghijkl");
        CHECK(song == "Guns N' Roses - November Rain");
    }
    for (const std::string name : {"Muziekcaf\xe9", "Muziekcafé"}) {
        std::string bytes = "a\x04StreamTitle='NPO Radio 2 - " + name + " - AVROTROS';";
        bytes.resize(66);
        Broadcast radio("NPO Radio 2");
        Icy(1).feed(Bytes(reinterpret_cast<const uint8_t*>(bytes.data()), bytes.size()),
                    [](Bytes) {}, [&](const auto& title) { radio.title(0, title); });
        CHECK(radio.show("Muziekcafé", rate));
    }
}

static void streamClock() {
    AirClock clock;
    clock.connect();
    CHECK(clock.at(0) == 0);
    clock.observe(0, rate, 100000);
    clock.observe(rate, 21*rate, 100500);
    clock.observe(21*rate, 22*rate, 101900);
    CHECK(clock.at(10*rate) == 89500);
    clock.connect();
    clock.observe(22*rate, 43*rate, 180000);
    CHECK(clock.at(21*rate) == 100500);
    CHECK(clock.at(42*rate) == 179000);
    clock.discardBefore(23*rate);
    CHECK(clock.at(21*rate) == 0 && clock.at(39*rate) == 176000);
}

static void titles() {
    Broadcast b("NPO Radio 2");
    b.playlist({"Billy Joel", "Piano Man", "piano.jpg", 2000, 9000});
    b.playlist({"Annie Lennox", "Why", "why.jpg", 100, 2200});
    CHECK(b.at(0, 180).track.title == "Why");
    CHECK(b.at(0, 2050).track.title == "Piano Man");
    b.title(10, "Billy Joel - Piano Man");
    b.title(200, "NPO Radio 2 - De T van Tannaz - Omroep Max");
    CHECK(b.at(10, 180).track.title == "Piano Man");
    CHECK(!b.at(199, 10000).speechSlot);
    CHECK(b.at(200, 2000).speechSlot);
    CHECK(b.artwork(b.at(20, 2000).track) == "piano.jpg");
    CHECK(b.recent(250, 2100).style == Style::acoustic);

    // The title of a song that never aired must not select the filler.
    Broadcast campaign("NPO Radio 2");
    campaign.title(0, "Fleetwood Mac - Everywhere", 0);
    campaign.title(192*rate, "Miss Montreal - Being alone at Christmas", 192000);
    campaign.playlist({"Miss Montreal", "Being Alone At Christmas", "", 179000, 354000});
    campaign.adStarted(223*rate);
    CHECK(campaign.recent(222*rate, 222000).style == Style::rock);
    campaign.title(357*rate, "NPO Radio 2 - RINKELDEKINKEL", 357000);
    CHECK(campaign.recent(640*rate, 640000).style == Style::rock);

    // 10:34 to 10:44 CET. The incorrect title reappeared during two
    // different records and both publications overlapped the real songs.
    Broadcast overlap("NPO Radio 2");
    overlap.title(6*rate, "Ashe - Stop The Wedding!", 6000);
    overlap.playlist({"Ashe", "Stop The Wedding!", "ashe.jpg", 0, 204000});
    overlap.title(64*rate, "Miss Montreal - Being alone at Christmas", 64000);
    CHECK(overlap.at(75*rate, 75000).track.artist == "Ashe");
    overlap.playlist({"Miss Montreal", "Being Alone At Christmas", "", 43000, 218000});
    overlap.title(208*rate, "NPO Radio 2 - RINKELDEKINKEL", 208000);
    overlap.title(214*rate, "Inxs - Disappear", 214000);
    const Metadata inxs{"Inxs", "Disappear", "inxs.jpg", 207000, 454000};
    overlap.playlist(inxs);
    overlap.title(283*rate, "Miss Montreal - Being alone at Christmas", 283000);
    overlap.playlist({"Miss Montreal", "Being Alone At Christmas", "", 391000, 566000});
    CHECK(overlap.at(410*rate, 410000).track.title == "Disappear");
    CHECK(overlap.at(500*rate, 500000).speechSlot);
    // Radio 10, 02:06:32 CET. The next playlist entry arrived five
    // seconds before its audio cue. A retired title must stay retired.
    Broadcast ten("Radio 10");
    ten.playlist({"Neil Young", "Heart Of Gold", "", 0, 183000});
    ten.title(3*rate, "Neil Young - Heart Of Gold", 3000);
    CHECK(ten.at(150*rate, 150000).track.artist == "Neil Young");
    CHECK(ten.at(205*rate, 205000).speechSlot);
    ten.playlist({"Madonna", "Hung Up", "", 305000, 545000});
    CHECK(ten.at(306*rate, 306000).speechSlot);
    ten.title(310*rate, "Madonna - Hung Up", 310000);
    CHECK(ten.at(311*rate, 311000).track.artist == "Madonna");

    Broadcast join("NPO Radio 2");
    join.title(0, "Miss Montreal - Being alone at Christmas", 283000);
    join.playlist(inxs);
    CHECK(join.at(90*rate, 373000).track.title == "Disappear");
    overlap.title(680*rate, "NPO Radio 2 - RINKELDEKINKEL", 680000);
    const Metadata stale{"Miss Montreal", "Being Alone At Christmas", "", 691000, 866000};
    overlap.title(712*rate, "Miss Montreal - Being alone at Christmas", 712000);
    overlap.playlist(stale);
    overlap.title(728*rate, "Eddie Vedder - Guaranteed", 728000);
    overlap.playlist({"Eddie Vedder", "Guaranteed", "eddie.jpg", 722000, 881000});
    overlap.playlist(stale);
    overlap.title(766*rate, "Miss Montreal - Being alone at Christmas", 766000);
    CHECK(overlap.at(792*rate, 792000).track.title == "Guaranteed");
    overlap.title(848*rate, "Miss Montreal - Being alone at Christmas", 848000);
    overlap.title(856*rate, "Eddie Vedder - Guaranteed", 856000);
    CHECK(overlap.at(850*rate, 850000).track.title == "Guaranteed");
    overlap.title(971*rate, "Billy Ocean - Get Outta Of My Dreams Get Into My Car", 971000);
    overlap.playlist({"Billy Ocean", "Get Outta Of My Dreams Get Into My Car", "", 965000, 1173000});
    overlap.title(1144*rate, "Fleetwood Mac - Everywhere", 1144000);
    overlap.playlist({"Fleetwood Mac", "Everywhere", "fleetwood.jpg", 1138000, 1356000});
    CHECK(overlap.at(1150*rate, 1150000).track.title == "Everywhere");
}

// Read a real MP3 over unaligned chunks, splice a reconnect with a duplicate prefix,
// then seek using the compressed archive. Every stereo sample must match direct decoding.
static void continuity(const std::string& path) {
    std::ifstream input(path, std::ios::binary);
    CHECK(input);
    std::vector<uint8_t> bytes(24000 * 80);
    input.read(reinterpret_cast<char*>(bytes.data()), bytes.size());
    bytes.resize(input.gcount());
    CHECK(bytes.size() > 20224);
    TimeShift stream;
    Samples observed;
    const auto listen = [&](Frame at, Audio pcm) {
        CHECK(at == Frame(observed.size()));
        observed.insert(observed.end(), pcm.begin(), pcm.end());
    };
    const auto title = [](Frame, std::string) { CHECK(false); };
    const auto send = [&](size_t start, size_t end, size_t chunk) {
        stream.connect(0);
        for (size_t i = start; i < end; i += chunk)
            stream.feed(Bytes(bytes).subspan(i, std::min(chunk, end - i)), listen, title);
    };
    send(0, bytes.size() / 2, 8179);
    send(bytes.size() / 2 - 10112, bytes.size(), 8192);
    stream.feed({}, listen, title, true);
    auto expected = Mp3().decode(bytes, true);
    CHECK(!expected.empty());
    CHECK(expected.size() == observed.size() && stream.head() == Frame(expected.size()));
    CHECK(!std::memcmp(expected.data(), observed.data(), expected.size() * sizeof(Stereo)));
    Samples out(960);
    for (Frame at = 0; at < stream.head(); at += out.size()) {
        auto n = stream.read(at, out);
        CHECK(Frame(n) == std::min<Frame>(stream.head() - at, out.size()));
        CHECK(!std::memcmp(out.data(), expected.data() + at, n * sizeof(Stereo)));
        stream.discardBefore(at);
    }
    CHECK(stream.read(0, out) == 0);
    std::cout << path << "  " << stream.head() << " stereo frames, 0 differences\n";
}

int main(int argc, char** argv) {
    CHECK(argc >= 2);
    icyPackets();
    streamClock();
    titles();
    for (int i = 1; i < argc; ++i) continuity(argv[i]);
}
