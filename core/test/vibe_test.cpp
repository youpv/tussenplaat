#include "benchmark.hpp"
#include "library.hpp"
#include <numeric>
#include <set>

using namespace radio;

static void evaluate(const char* set, const std::vector<Song>& songs, Frame expected) {
    Library pool;
    for (auto song : songs) pool.add(std::move(song));
    const auto count = pool.size();
    CHECK(count == songs.size());
    const bool classics = std::string_view(set) == "top2000";
    // Deliberately give the negative controls a precise era and duration match.
    for (const auto* genre : {"Happy Hardcore", "gabber", "hardstyle", "techno"}) {
        Song wrong{{"Control",genre,{styleOf(genre),1982,112,.58f}}, genre, expected, 1, true};
        pool.add(std::move(wrong));
    }
    pool.add({{"Control","Too fast",{Style::pop,1982,182,.58f}}, "fast", expected, 1, true});
    CHECK(pool.size() == count);

    std::deque<Track> played;
    int trials = 0, compatible = 0, styleMatches = 0, wins = 0, eras = 0;
    double tempo = 0, energy = 0, age = 0, chosen = 0, average = 0;
    const auto ads = benchmark::labels("ad");
    std::vector<Frame> windows{expected};
    for (auto interval : ads) windows.push_back(interval.end - interval.begin);
    for (auto track : fixtures::history(set)) {
        played.push_back(std::move(track));
        if (played.size() < 4) continue;
        const Vibe reference = recentVibe(played);
        if (classics) CHECK(reference.style == Style::rock);
        for (auto target : windows) {
            const Song* song = pool.select(reference,target);
            CHECK(song);
            auto v = song->track.vibe;
            CHECK(v.style != Style::excluded && v.style != Style::unknown && v.bpm <= 165);
            const float distance = vibeDistance(v,reference);
            CHECK(std::isfinite(distance));
            const bool rockOrPop = v.style == Style::rock || v.style == Style::pop;
            if (classics) CHECK(rockOrPop && v.era <= 2000);
            styleMatches += v.style == reference.style;
            compatible += v.style == reference.style || v.style == Style::pop ||
                          reference.style == Style::pop || (reference.style == Style::rock && rockOrPop) ||
                          (reference.style == Style::soul && v.style == Style::funk) ||
                          (reference.style == Style::funk && v.style == Style::soul);
            if (reference.era) {
                ++eras;
                age += std::abs(reference.era-v.era);
            }
            tempo += std::abs(reference.bpm-v.bpm);
            energy += std::abs(reference.energy-v.energy);
            double baseline = 0;
            for (const auto& other : songs) baseline += vibeDistance(other.track.vibe,reference);
            baseline /= songs.size();
            average += baseline;
            chosen += distance;
            wins += distance < baseline;
            ++trials;
        }
    }
    CHECK(eras && trials);
    const auto* pick = pool.select(recentVibe(played),expected);
    std::cout << std::fixed << std::setprecision(3) << set << "  tracks=" << played.size()
              << " trials=" << trials << " compatible=" << compatible << " exact_style=" << styleMatches
              << " mean_abs_years=" << age/eras << " bpm=" << tempo/trials << " energy=" << energy/trials
              << " distance=" << chosen/trials << " library_mean=" << average/trials
              << " beats_mean=" << wins << " final=" << pick->track.title << '\n';
    CHECK(compatible >= trials*.90 && wins >= trials*.90);
    CHECK(tempo/trials < 22 && energy/trials < .18 && age/eras < 18);
    CHECK(chosen < .72*average);
}

static void longProgramme(const std::vector<Song>& songs) {
    Library pool;
    for (auto song : songs) pool.add(std::move(song));
    std::deque<Track> morning;
    for (const auto& row : fixtures::readTable("docs/data/history.tsv", 7)) {
        if (row[0] != "npo2" || row[1] >= "2026-12-19T12:00") continue;
        auto profile = trackProfile(row[2], row[3]);
        profile.bpm = std::stof(row[4]);
        profile.energy = std::stof(row[5]);
        morning.push_back({row[2], row[3], profile});
    }
    const auto vibe = recentVibe(morning);
    std::set<std::string> distinct;
    std::deque<std::string> last;
    int count = 0;
    for (Frame t = 0; t < 7200LL*rate; ) {
        const auto* song = pool.select(vibe, 0, true);
        CHECK(song && vibeDistance(song->track.vibe, vibe) <= .40f);
        CHECK(std::find(last.begin(), last.end(), song->path) == last.end());
        pool.played(*song);
        t += song->frames - rate*3/2;
        last.push_front(song->path);
        if (last.size() > 6) last.pop_back();
        distinct.insert(song->path);
        ++count;
    }
    CHECK(distinct.size() >= 7);
    std::cout << "Two-hour rotation after the 11:51 song: " << count << " tracks, "
              << distinct.size() << " distinct, no repeats within six selections\n";
}

int main() {
    auto songs = fixtures::library();
    Breaks timeline;
    auto detector = detectorFor("npo2",timeline);
    for (const char* set : {"top2000","npo2"}) evaluate(set, songs, detector->profile().expectedAd);
    longProgramme(songs);
}
