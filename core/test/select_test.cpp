#include <map>
#include "broadcast.hpp"
#include "benchmark.hpp"
#include "library.hpp"
#include "test.hpp"

using namespace radio;

namespace {

using Order = std::vector<int>;

void measuredChoices(const char* set) {
    std::vector<Candidate> queue;
    for (const auto& r : fixtures::readTable("assets/music/spotify.tsv", 8)) {
        if (r.front() == "uri" || r[5] == "classical") continue;
        queue.push_back({r[1], r[2], std::stoi(r[3]),
            {styleOf(r[5]), std::stoi(r[6]), std::stof(r[4]), std::stof(r[7])}});
    }
    const auto ads = benchmark::labels("ad");
    const bool classics = std::string_view(set) == "top2000";
    std::deque<Track> played;
    int trials = 0, compatible = 0, within = 0, nearEra = 0;
    double drift = 0, energy = 0, tempo = 0;
    for (auto track : fixtures::history(set)) {
        played.push_back(std::move(track));
        if (played.size() < 4) continue;
        const auto vibe = recentVibe(played);
        for (auto ad : ads) {
            const auto goal = int((ad.end - ad.begin) * 1000 / rate);
            auto choices = queue;
            choices.push_back({"Angerfist", "Happy Hardcore", goal + 3000, vibe});
            const auto ranks = rank(choices, vibe, "NPO Radio 2", goal);
            CHECK(!ranks.empty() && std::find(ranks.begin(), ranks.end(), int(queue.size())) == ranks.end());
            const auto& song = choices[ranks.front()];
            const auto v = song.tags;
            const int error = std::abs(song.durationMs - 3000 - goal);
            const bool related = v.style == vibe.style || v.style == Style::pop || vibe.style == Style::pop ||
                (v.style == Style::soul && vibe.style == Style::funk) || (v.style == Style::funk && vibe.style == Style::soul);
            compatible += related;
            nearEra += !vibe.era || std::abs(vibe.era - v.era) <= 20;
            within += error <= 20'000;
            drift += error / 1000.;
            energy += std::abs(v.energy - vibe.energy);
            tempo += std::abs(v.bpm - vibe.bpm);
            if (classics) CHECK(related && v.era <= 2000);
            ++trials;
        }
    }
    std::cout << set << " Spotify: " << compatible << "/" << trials << " related, " << nearEra
              << " within 20 years, " << within << " within 20 s, mean absolute delta " << drift/trials
              << " s, " << energy/trials << " energy, " << tempo/trials << " bpm\n";
    CHECK(trials > 0 && compatible >= trials*.90 && nearEra >= trials*.75 && drift/trials < 35);
}

void musicFolder() {
    Library local;
    Song regular{{"Default", "Back-up", {Style::pop}}, "pack", 90*rate, 1};
    Song untagged{{"", "Local song", {}}, "mine", 3*60*rate, 1, true};
    Song muted{{"Ed Sheeran", "Perfect", {Style::pop}}, "ed", 90*rate, 1, true};
    Song fast{{"Test", "Too fast", {Style::pop, 1997, 180}}, "fast", 90*rate, 1, true};
    local.add(regular);
    local.avoid({}, {"Ed Sheeran"});
    local.folder({muted, untagged, fast});
    CHECK(local.size() == 3);
    CHECK(local.select({Style::pop}, 90*rate)->path == "mine");
    local.folder({muted});
    CHECK(local.select({Style::pop}, 90*rate)->path == "pack");
    local.folder({regular});
    CHECK(local.size() == 1);
    local.folder({});
    CHECK(local.size() == 1);
}

// A day of breaks with a folder of 38 songs by five artists.
void variety() {
    const auto day = [](std::vector<std::string> heard, int breaks) {
        Library local;
        std::vector<Song> songs;
        for (int i = 0; i < 38; ++i) songs.push_back({{"Artist " + std::to_string(i % 5), "Song " + std::to_string(i),
            {i % 3 ? Style::pop : Style::rock, 1975 + i, 90.f + i, .3f + .01f * i}}, std::to_string(i), (170 + 4*i)*rate, 1, true});
        local.folder(songs);
        local.remember(heard);
        std::vector<const Song*> picks;
        std::vector<Song> result;
        for (int i = 0; i < breaks; ++i) {
            const auto* song = local.select({Style::pop, 1986, 110, .55f}, (200 + i % 3 * 20)*rate);
            CHECK(song);
            result.push_back(*song);
            local.played(*song);
        }
        return std::pair{result, local.heard()};
    };
    const auto [songs, heard] = day({}, 76);
    std::map<std::string, int> last, count;
    int closest = 99, sameArtist = 0;
    for (int i = 0; i < int(songs.size()); ++i) {
        const auto& path = songs[i].path;
        if (last.contains(path)) closest = std::min(closest, i - last[path]);
        last[path] = i;
        ++count[path];
        if (i) sameArtist += songs[i].track.artist == songs[i-1].track.artist;
    }
    std::cout << "variety: " << count.size() << "/38 songs in 76 breaks, " << closest
              << " songs before a repeat, same artist twice in a row " << sameArtist << "x\n";
    CHECK(closest >= 19 && count.size() >= 34 && sameArtist <= 4);
    // A restart continues. It doesn't begin with the same song again.
    const auto before = day({}, 3), after = day(before.second, 3);
    for (const auto& a : before.first) for (const auto& b : after.first) CHECK(a.path != b.path);
}

void ranking() {
    // NPO Radio 2 on the calibration afternoon: rock of the eighties.
    const Vibe recent{Style::rock, 1986, 116, .67f};
    CHECK(rank({}, recent, "NPO Radio 2", 0).empty());
    CHECK(rank({{"Angerfist", "Raise Your Fist", 240'000}, {"Unknown", "Happy Hardcore Mix", 200'000}},
               recent, "NPO Radio 2", 180'000).empty());
    const std::vector<Candidate> queue{
        {"Norah Jones", "Don't Know Why", 186'000},          // known, another style
        {"An Artist Nobody Profiled", "A Song", 200'000},    // unknown
        {"DJ Paul Elstak", "Rainbow In The Sky", 215'000},   // never
        {"U2", "With Or Without You", 296'000},              // the style of the hour
        {"Coldplay", "Clocks", 307'000},                     // related era
        {"Johann Sebastian Bach", "Cello Suite No. 1", 150'000}};
    // No target: style alone. Unknown tracks sit between matches and mismatches.
    CHECK(rank(queue, recent, "NPO Radio 2", 0) == (Order{3, 4, 1, 0}));
    // The same queue for the classical station: the composer first, no hardcore.
    CHECK(rank(queue, {}, "NPO Klassiek", 0) == (Order{5}));
    CHECK(rank({{"The Killers", "Mr. Brightside", 220000}}, {}, "NPO Klassiek", 220000).empty());
    const std::vector<Candidate> longWork{
        {"Electric Light Orchestra", "Mr. Blue Sky", 303000},
        {"Johannes Brahms", "Symphony No. 3", 0},
        {"Johann Sebastian Bach", "Cello Suite No. 1", 332000}};
    CHECK(rank(longWork, {}, "NPO Klassiek", 1'800'000) == (Order{2, 1}));
    CHECK(rank(longWork, recent, "NPO Radio 2", 300000) == (Order{0}));
    // Heard length is the duration minus 3 s. Equal scores keep the queue order.
    const std::vector<Candidate> lengths{{"U2", "One", 276'000}, {"U2", "One", 183'000}, {"U2", "One", 183'000},
                                         {"U2", "One", 0}, {"U2", "One", 120'000}};
    CHECK(rank(lengths, recent, "NPO Radio 2", 180'000) == (Order{1, 2, 0, 3, 4}));
    CHECK(rank(lengths, recent, "NPO Radio 2", 273'000) == (Order{0, 3, 1, 2, 4}));
    CHECK(rank(lengths, recent, "NPO Radio 2", 0) == (Order{0, 1, 2, 3, 4}));
    // A perfect length never makes a mismatch win from a match of the usual length.
    CHECK(rank({{"Norah Jones", "Sunrise", 183'000}, {"U2", "One", 276'000}}, recent, "NPO Radio 2", 180'000) ==
          (Order{1, 0}));
    CHECK(classical("Royal Concertgebouw Orchestra", "") && classical("Glenn Gould", "Goldberg Variations, BWV 988"));
    CHECK(!classical("Burt Bacharach", "Travel On") && !classical("Blondie", "Atomic"));
}

// ICY titles recorded on 19 December, starting at 15:06 CET.
void stations() {
    Broadcast five("NPO Radio 5");
    five.title(0, "NPO Radio 5 - Magical Mystery Tour - KRO-NCRV", 1'000);
    CHECK(five.at(rate, 2'000).speechSlot && !five.remainder(rate, 2'000));
    CHECK(five.show("Magical Mystery Tour", rate));
    five.title(30 * rate, "Tavares - Heaven Must Be Missing An Angel", 31'000);
    const auto song = five.at(60 * rate, 61'000);
    CHECK(!song.speechSlot && song.track.artist == "Tavares");
    const auto rest = five.remainder(60 * rate, 61'000);
    CHECK(rest && rest->title == 30 * rate && rest->next < 0 && !rest->endMs);
    // Tavares has no profile. The station fills in the era and the style.
    const auto vibe = five.recent(60 * rate, 61'000);
    CHECK(vibe.style == Style::pop && vibe.era >= 1970 && vibe.era <= 1980);
    // Singing or a brief spoken interruption on its own does not end a title.
    for (int i = 0; i < 10; ++i) five.speech((70 * 2 + i) * rate/2, 1450, 71000 + i * 500);
    CHECK(five.remainder(60 * rate, 61'000)->next == -1);
    five.speech(75 * rate, 800, 76000);
    for (int i = 0; i < 5; ++i) five.speech((267 * 2 + i) * rate/2, 1330, 268000 + i * 500);
    five.title(269 * rate + rate/3, "NPO Radio 5 - Magical Mystery Tour - KRO-NCRV", 270333);
    CHECK(five.remainder(60 * rate, 61'000)->next == 261 * rate + rate/2);

    Broadcast ten("Radio 10");
    ten.title(0, "Billy Ocean - Love Really Hurts Without You", 1'000);
    ten.playlist({"Billy Ocean", "Love Really Hurts Without You", "", -4'000, 176'000});
    ten.title(170 * rate, "Blondie - Atomic", 171'000);
    auto left = ten.remainder(60 * rate, 61'000);
    CHECK(left && left->endMs == 176'000 && left->next == 170 * rate && !left->nextMs);
    ten.playlist({"Blondie", "Atomic", "", 164'000, 380'000});
    left = ten.remainder(60 * rate, 61'000);
    CHECK(left && left->nextMs == 164'000);
    // Pressed in the 5-9 s that the title trails the new song: that song counts.
    left = ten.remainder(166 * rate, 167'000);
    CHECK(left && left->title == 170 * rate && left->endMs == 380'000 && left->next < 0);
    // The same entry published again hours later confirms nothing.
    Broadcast again("Radio 10");
    again.title(0, "Miss Montreal - Being Alone At Christmas", 1'000);
    again.playlist({"Miss Montreal", "Being Alone At Christmas", "", 7'200'000, 7'400'000});
    left = again.remainder(60 * rate, 61'000);
    CHECK(left && !left->endMs);
    CHECK(ten.recent(60 * rate, 61'000).era >= 1975 && ten.recent(60 * rate, 61'000).era <= 1990);
    Broadcast starts("Radio 10");
    for (int i = 0; i < 5; ++i)
        starts.playlist({"Band", std::to_string(i), "", 1'000'000 + i * 210'000, 0});
    starts.title(10 * rate, "Band - 4", 1'875'000);
    CHECK(starts.estimatedSongEnd(45 * rate, 1'910'000) == 185 * rate);
    CHECK(starts.remainder(45 * rate, 1'910'000)->endMs == 0);

    Broadcast classic("NPO Klassiek");
    classic.title(0, "NPO Klassiek - NTR ZaterdagMatinee: superster Orli\xc5\x84ski - NTR", 1'000);
    CHECK(classic.at(rate, 2'000).speechSlot && !classic.remainder(rate, 2'000));
    CHECK(classic.recent(rate, 2'000).style == Style::acoustic);
    // 15:31:24–16:14:28. Joining in the middle must still replace the whole remainder.
    const Metadata work{"Pjotr Iljitsj Tsjaikovski", "Symfonie nr.1, op.13 in g kl.t., \"Winterdromen\" - compleet",
                        "", 1'000'000, 3'584'000};
    classic.playlist(work);
    classic.title(2 * rate, work.artist + " - " + work.title + " - Radio Filharmonisch Orkest", 1'816'000);
    const auto remainder = classic.remainder(602 * rate, 2'416'000);
    CHECK(remainder && remainder->endMs == work.endMs);
    for (int i = 0; i <= 10; ++i) classic.speech((610 * 2 + i) * rate/2, 1400, 2'424'000 + i * 500);
    CHECK(classic.remainder(602 * rate, 2'416'000)->next < 0);
    classic.speech(616 * rate, 600, 2'430'000);
    for (int i = 0; i <= 10; ++i) classic.speech((1715 * 2 + i) * rate/2, 1400, 3'529'000 + i * 500);
    CHECK(classic.remainder(602 * rate, 2'416'000)->next == 1709 * rate + rate/2);
    // NPO Radio 2 keeps its measured history and no station prior.
    CHECK(!stationVibe("NPO Radio 2") && Broadcast("NPO Radio 2").recent(0, 0).era == 0);
}

} // namespace

int main() {
    musicFolder();
    variety();
    ranking();
    measuredChoices("top2000");
    measuredChoices("npo2");
    stations();
    std::cout << "selection: ranked queues, station context and remaining song lengths\n";
}
