#include "library.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace radio {

void Library::add(Song song) {
    if (!std::isfinite(vibeDistance(song.track.vibe, {})) || song.frames <= 0) return;
    if (std::none_of(songs.begin(), songs.end(), [&](const Song& e) { return e.path == song.path; }))
        songs.push_back(std::move(song));
}

const Song* Library::select(Vibe recent, Frame target, bool extended) const {
    const Song* best = nullptr;
    float minimum = std::numeric_limits<float>::infinity();
    int bestRotation = -1;
    for (const auto& song : songs) {
        const auto& v = song.track.vibe;
        float cost = vibeDistance(v, recent);
        // Keep the music recognisable when an unrelated track is an exact fit.
        if (recent.style == Style::rock && v.style != Style::rock && v.style != Style::pop) cost += .6f;
        if (recent.era && v.era && std::abs(recent.era - v.era) > 30) cost += .21f;
        if (std::abs(v.energy - recent.energy) > .32f) cost += .22f;
        const auto played = std::find(history.begin(), history.end(), song.path);
        const auto age = int(played - history.begin());
        // A two-hour programme repeated the same four songs with a three-song
        // memory. Rotate through the compatible pool before reusing a track.
        // For ordinary ad breaks the duration still matters.
        const int rotation = extended && cost <= .40f ? age + 1 : 0;
        if (song.personal) cost -= .12f;
        if (target > 0) {
            // Missing the end by a little is cheaper than needing another full song.
            const float delta = float(song.frames - target) / rate;
            cost += std::abs(delta) * (delta < 0 ? .0045f : .0035f);
        }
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

} // namespace radio
