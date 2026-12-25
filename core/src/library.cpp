#include "library.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace radio {

namespace {

float fit(Vibe v, Vibe recent) {
    float cost = vibeDistance(v, recent);
    // Keep the music recognisable when an unrelated track is an exact fit.
    if (recent.style == Style::rock && v.style != Style::rock && v.style != Style::pop) cost += .6f;
    if (recent.era && v.era && std::abs(recent.era - v.era) > 30) cost += .21f;
    if (std::abs(v.energy - recent.energy) > .32f) cost += .22f;
    return cost;
}

// Missing the end by a little is cheaper than needing another full song.
float length(float seconds) { return std::abs(seconds) * (seconds < 0 ? .0045f : .0035f); }

// Stations split duets with punctuation or words. In a title, only read
// explicit guest credits: a cover can name the original artist in its title.
bool credited(std::string_view text, const std::vector<std::string>& artists, bool title) {
    // A group name can itself include an ampersand or "and".
    if (!title && std::binary_search(artists.begin(), artists.end(), key(text))) return true;
    bool reading = !title, bracket = false;
    std::string name;
    const auto matches = [&] {
        return !name.empty() && std::binary_search(artists.begin(), artists.end(), name);
    };
    while (!text.empty()) {
        const auto end = text.find_first_of(" \t\r\n.,;+/&()[]");
        const auto token = text.substr(0, end);
        const auto word = key(token);
        const bool guest = word == "feat" || word == "ft" || word == "featuring" ||
            (bracket && (word == "with" || word == "met"));
        const bool duet = word == "and" || word == "en" || word == "x" || word == "×" ||
            word == "with" || word == "met" || word == "vs" || token == "-";
        if (guest || (reading && duet)) {
            if (matches()) return true;
            name.clear();
            reading = true;
        } else if (reading) name += word;
        if (end == std::string_view::npos) break;
        const char separator = text[end];
        text.remove_prefix(end + 1);
        if (separator == '.' || separator <= ' ') continue;
        if (matches()) return true;
        name.clear();
        if (separator == '(' || separator == '[') bracket = true;
        if (separator == ')' || separator == ']') {
            bracket = false;
            reading = !title;
        }
    }
    return matches();
}

} // namespace

void Library::add(Song song) {
    // The listener's own choice needs no known genre, like the songs in a folder.
    auto vibe = song.track.vibe;
    if (song.personal && vibe.style == Style::unknown) vibe.style = Style::pop;
    if (!std::isfinite(vibeDistance(vibe, {})) || song.frames <= 0) return;
    if (std::none_of(songs.begin(), songs.end(), [&](const Song& e) { return e.path == song.path; }))
        songs.push_back(std::move(song));
}

void Library::folder(std::vector<Song> tracks) {
    // An explicitly picked directory can contain untagged MP3s. Keep the
    // normal tempo and genre exclusions, even if it is the only directory.
    std::erase_if(tracks, [](const Song& song) {
        const auto& v = song.track.vibe;
        return song.frames <= 0 || v.style == Style::excluded || v.bpm > 165 ||
               styleOf(song.track.title) == Style::excluded;
    });
    fromFolder = std::move(tracks);
}

void Library::remove(const std::string& path) {
    const auto gone = [&](const Song& song) { return song.path == path; };
    std::erase_if(songs, gone);
    std::erase_if(fromFolder, gone);
}

size_t Library::size() const {
    return songs.size() + std::count_if(fromFolder.begin(), fromFolder.end(), [&](const Song& s) {
        return std::none_of(songs.begin(), songs.end(), [&](const Song& other) { return s.path == other.path; });
    });
}

void Library::avoid(std::vector<Track> songs, std::vector<std::string> artists, bool skipBandsIL) {
    rules.clear();
    for (const auto& track : songs) {
        auto artist = key(track.artist), title = key(track.title);
        if (!artist.empty() && !title.empty()) rules.emplace_back(std::move(artist), std::move(title));
    }
    std::sort(rules.begin(), rules.end());
    artistRules.clear();
    if (skipBandsIL) {
        static constexpr std::string_view names[] = {
#include "bands_il.inc"
        };
        for (auto artist : names) artistRules.push_back(key(artist));
    }
    for (const auto& artist : artists) {
        auto name = key(artist);
        if (!name.empty()) artistRules.push_back(std::move(name));
    }
    std::sort(artistRules.begin(), artistRules.end());
}

bool Library::avoids(std::string_view artist, std::string_view title) const {
    if (!rules.empty() && std::binary_search(rules.begin(), rules.end(), std::pair{key(artist), key(title)}))
        return true;
    return !artistRules.empty() && (credited(artist, artistRules, false) || credited(title, artistRules, true));
}

const Song* Library::select(Vibe recent, Frame target, bool extended) const {
    if (const auto* pick = selectFrom(fromFolder, recent, target, extended)) return pick;
    return selectFrom(songs, recent, target, extended);
}

const Song* Library::selectFrom(const std::vector<Song>& pool, Vibe recent, Frame target, bool extended) const {
    // How many songs ago each path was played. A folder can hold thousands.
    std::vector<std::pair<std::string_view, int>> ages;
    for (const auto& path : history) ages.emplace_back(path, int(ages.size()));
    std::sort(ages.begin(), ages.end());
    const int never = int(ages.size());
    const auto played = [&](const Song& song) {
        const auto found = std::lower_bound(ages.begin(), ages.end(), std::pair<std::string_view, int>(song.path, 0));
        return found != ages.end() && found->first == song.path ? found->second : never;
    };
    std::vector<int> earlier;
    std::string last[2];
    for (const auto& song : pool) {
        if (avoids(song.track.artist, song.track.title)) continue;
        const int age = played(song);
        earlier.push_back(age);
        if (age < 2) last[age] = key(song.track.artist);
    }
    // Half of the songs have to be played before one returns. The other half
    // leaves something to choose from, for the station and the length.
    const auto middle = earlier.begin() + std::ptrdiff_t(earlier.size() / 2);
    std::nth_element(earlier.begin(), middle, earlier.end());
    const int recently = earlier.empty() ? 0 : *middle;

    const Song* best = nullptr;
    float minimum = std::numeric_limits<float>::infinity();
    int bestRotation = -1;
    for (const auto& song : pool) {
        if (avoids(song.track.artist, song.track.title)) continue;
        const auto& v = song.track.vibe;
        auto measured = v;
        if (measured.style == Style::unknown) measured.style = recent.style == Style::unknown ? Style::pop : recent.style;
        float cost = fit(measured, recent) + (v.style == Style::unknown ? .15f : 0);
        const int age = played(song);
        if (age < recently) continue;
        // A two-hour programme repeated the same four songs with a three-song
        // memory. Rotate through the compatible pool before reusing a track.
        // For ordinary ad breaks the duration still matters.
        const int rotation = extended && cost <= .40f ? age + 1 : 0;
        if (song.personal) cost -= .12f;
        if (target > 0) cost += length(float(song.frames - target) / rate);
        if (age < never) cost += .6f / (1 + float(age) / float(pool.size()));
        const auto artist = key(song.track.artist);
        if (!artist.empty()) cost += artist == last[0] ? .3f : artist == last[1] ? .15f : 0;
        if (rotation > bestRotation || (rotation == bestRotation && cost < minimum)) {
            best = &song;
            minimum = cost;
            bestRotation = rotation;
        }
    }
    return best;
}

void Library::played(const Song& song) {
    std::erase(history, song.path);
    history.push_front(song.path);
    if (history.size() > 250) history.pop_back();
}

std::vector<int> rank(const std::vector<Candidate>& tracks, Vibe recent,
                      std::string_view station, int targetMs) {
    const bool concert = key(station).find("klassiek") != std::string::npos;
    std::vector<std::pair<float, int>> scored;
    int longestMs = 0;
    for (size_t i = 0; i < tracks.size(); ++i) {
        const auto& track = tracks[i];
        const auto artist = trackProfile(track.artist, track.title);
        if (artist.style == Style::excluded || styleOf(track.title) == Style::excluded ||
            track.tags.style == Style::excluded || track.tags.bpm > 165) continue;
        const auto v = track.tags.style == Style::unknown ? artist : track.tags;
        // A known pop/rock artist takes precedence over words like "Orchestra".
        const bool work = v.style == Style::unknown && classical(track.artist, track.title);
        if (concert != work) continue;
        float cost;
        if (concert) {
            cost = .1f;
            if (track.tags.bpm > 0) {
                auto performance = track.tags;
                performance.style = Style::acoustic;
                cost = vibeDistance(performance, recent);
            }
        } else if (v.style == Style::unknown) {
            // Nothing is known about most tracks. That is neither a match nor a
            // mismatch: score them as a related style with an average tempo and
            // energy, between the known matches and the known mismatches.
            const float era = v.era && recent.era ? std::min(1.f, std::abs(v.era - recent.era) / 35.f) : .35f;
            cost = .39f * .37f + .23f * era + .18f * .4f + .20f * .4f;
        } else cost = fit(v, recent);
        longestMs = std::max(longestMs, track.durationMs);
        scored.emplace_back(cost, int(i));
    }
    if (targetMs > 0) {
        // A whole symphony can require several songs. An unknown duration
        // mustn't beat every known song just because the slot is very long.
        const auto bestShortfall = std::min(0, longestMs - 3000 - targetMs);
        for (auto& [cost, index] : scored) {
            // Leave room for the radio fade. Falling short needs an additional
            // recording, even when the missing part is only a few seconds.
            const auto duration = tracks[index].durationMs;
            const auto delta = (duration - 3000 - targetMs) / 1000.f;
            cost += duration > 0 ? length(delta) + (delta < -2 ? .12f : 0.f) :
                                   .35f + length(bestShortfall / 1000.f);
        }
    }
    std::stable_sort(scored.begin(), scored.end(),
                     [](const auto& a, const auto& b) { return a.first < b.first; });
    std::vector<int> order;
    for (const auto& entry : scored) order.push_back(entry.second);
    return order;
}

} // namespace radio
