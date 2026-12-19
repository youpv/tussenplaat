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

const Song* Library::select(Vibe recent, Frame target) const {
    const Song* best = nullptr;
    float minimum = std::numeric_limits<float>::infinity();
    for (const auto& song : songs) {
        const auto& v = song.track.vibe;
        float cost = vibeDistance(v, recent);
        // Keep the music recognisable when an unrelated track is an exact fit.
        if (recent.style == Style::rock && v.style != Style::rock && v.style != Style::pop) cost += .6f;
        if (recent.era && v.era && std::abs(recent.era - v.era) > 30) cost += .21f;
        if (std::abs(v.energy - recent.energy) > .32f) cost += .22f;
        if (song.personal) cost -= .12f;
        if (target > 0) {
            // Missing the end by a little is cheaper than needing another full song.
            const float delta = float(song.frames - target) / rate;
            cost += std::abs(delta) * (delta < 0 ? .0045f : .0035f);
        }
        const auto played = std::find(history.begin(), history.end(), song.path);
        if (played != history.end()) cost += .48f / (1 + (played - history.begin()));
        if (cost < minimum) {
            best = &song;
            minimum = cost;
        }
    }
    return best;
}

void Library::played(const Song& song) {
    history.push_front(song.path);
    if (history.size() > 3) history.pop_back();
}

} // namespace radio
