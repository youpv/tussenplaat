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

} // namespace

void Library::add(Song song) {
    if (!std::isfinite(vibeDistance(song.track.vibe, {})) || song.frames <= 0) return;
    if (std::none_of(songs.begin(), songs.end(), [&](const Song& e) { return e.path == song.path; }))
        songs.push_back(std::move(song));
}

void Library::avoid(std::vector<Track> songs) {
    rules.clear();
    for (const auto& track : songs) {
        auto artist = key(track.artist), title = key(track.title);
        if (!artist.empty() && !title.empty()) rules.emplace_back(std::move(artist), std::move(title));
    }
    std::sort(rules.begin(), rules.end());
}

bool Library::avoids(std::string_view artist, std::string_view title) const {
    // Match both fields in full. A cover version or a longer title with
    // the same prefix must remain eligible.
    return !rules.empty() && std::binary_search(rules.begin(), rules.end(), std::pair{key(artist), key(title)});
}

const Song* Library::select(Vibe recent, Frame target, bool extended) const {
    const Song* best = nullptr;
    float minimum = std::numeric_limits<float>::infinity();
    int bestRotation = -1;
    for (const auto& song : songs) {
        if (avoids(song.track.artist, song.track.title)) continue;
        const auto& v = song.track.vibe;
        float cost = fit(v, recent);
        const auto played = std::find(history.begin(), history.end(), song.path);
        const auto age = int(played - history.begin());
        // A two-hour programme repeated the same four songs with a three-song
        // memory. Rotate through the compatible pool before reusing a track.
        // For ordinary ad breaks the duration still matters.
        const int rotation = extended && cost <= .40f ? age + 1 : 0;
        if (song.personal) cost -= .12f;
        if (target > 0) cost += length(float(song.frames - target) / rate);
        if (played != history.end() && age < 3) cost += .48f / (1 + age);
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
    if (history.size() > 120) history.pop_back();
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
