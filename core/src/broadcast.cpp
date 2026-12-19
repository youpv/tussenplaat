#include "broadcast.hpp"

#include <algorithm>
#include <limits>

namespace radio {

namespace {

// Billy Ocean ended early, 35 s before the listed end. The conflicting
// publications during INXS and Ashe overlapped the real songs by 63–161 s.
constexpr int64_t overlapMs = 40'000;

bool sameSong(const Track& entry, std::string_view artist, std::string_view title) {
    if (key(artist) != key(entry.artist)) return false;
    const auto a = key(entry.title);
    const auto b = key(title);
    return a == b || (std::min(a.size(), b.size()) >= 5 && (a.starts_with(b) || b.starts_with(a)));
}

bool corroborates(const Programme& mark, const Metadata& item) {
    // On the calibration broadcast the usual title change was 5–9 s
    // after the API start. A late title by itself is still useful.
    const auto lag = mark.announcedMs - item.startMs;
    return lag >= 0 && lag <= 15'000 && sameSong(mark.track, item.artist, item.title);
}

} // namespace

void Broadcast::playlist(Metadata entry) {
    auto pos = std::lower_bound(tracks.begin(), tracks.end(), entry.startMs,
        [](const Metadata& a, int64_t time) { return a.startMs < time; });
    const auto confirmed = [this](const Metadata& song) {
        return std::any_of(marks.begin(), marks.end(),
                           [&](const Programme& p) { return corroborates(p, song); });
    };
    if (pos != tracks.begin() && (pos - 1)->endMs > entry.startMs + overlapMs) {
        if (!confirmed(entry) || confirmed(*(pos - 1))) return;
        pos = tracks.erase(pos - 1);
    }
    if (pos != tracks.end() && pos->startMs > entry.startMs && pos->startMs + overlapMs < entry.endMs) {
        if (!confirmed(entry) || confirmed(*pos)) return;
        pos = tracks.erase(pos);
    }
    if (pos != tracks.end() && pos->startMs == entry.startMs) *pos = std::move(entry);
    else tracks.insert(pos, std::move(entry));
}

void Broadcast::title(Frame at, std::string text, int64_t utcMs) {
    const auto pos = text.find(" - ");
    const bool programme = text.empty() || text == station || text.starts_with(station + " - ");
    auto artist = programme ? station : pos == std::string::npos ? "" : text.substr(0, pos);
    auto title = pos == std::string::npos ? std::move(text) : text.substr(pos + 3);
    if (!marks.empty()) {
        auto& current = marks.back();
        if (current.track.artist == artist && current.track.title == title) return;
        if (!programme && !current.speechSlot) {
            // A -> B -> A within even the shortest lookahead can be resolved
            // before the listener reaches B. Keep programme idents intact.
            if (marks.size() >= 2 && at - current.start < rate * 10 &&
                sameSong(marks[marks.size()-2].track, artist, title)) {
                marks.pop_back();
                meter = {};
                return;
            }
            for (const auto& entry : tracks)
                if (entry.startMs <= utcMs && entry.endMs > utcMs + overlapMs &&
                    corroborates(current, entry)) return;
        }
        if (!current.speechSlot) current.track.vibe = meter.measure(current.track.vibe);
    }
    meter = {};
    if (programme && !title.empty() && title != station) {
        const auto label = key(std::string_view(title).substr(0, title.rfind(" - ")));
        if (showNames.empty() || showNames.back().second != label)
            showNames.emplace_back(at, label);
    }
    marks.push_back({at, {artist, title, trackProfile(artist, title)}, programme, utcMs});
}

void Broadcast::audio(Audio samples) {
    if (!marks.empty() && !marks.back().speechSlot) meter.feed(samples);
}

void Broadcast::adStarted(Frame start) {
    // At 10:56 a song title appeared over the presenter 31 s before an ad,
    // then stayed there for most of the break. Exclude that short slot from
    // both music selections, even if the API later repeats the same title.
    for (auto it = marks.rbegin(); it != marks.rend(); ++it) {
        if (it->start > start) continue;
        if (!it->speechSlot && start-it->start < overlapMs*rate/1000)
            it->track.vibe.style = Style::excluded;
        break;
    }
}

Programme Broadcast::at(Frame cursor, int64_t utcMs) const {
    auto label = std::find_if(marks.rbegin(), marks.rend(),
                              [cursor](const Programme& p) { return p.start <= cursor; });
    if (label != marks.rend() && label->speechSlot) return *label;
    for (auto it = tracks.rbegin(); it != tracks.rend(); ++it) {
        if (it->startMs > utcMs) continue;
        if (label == marks.rend()) {
            if (it->endMs > utcMs)
                return {0, {it->artist, it->title, trackProfile(it->artist, it->title)}, false};
            continue;
        }
        const auto labelMs = utcMs - (cursor - label->start) * 1000 / rate;
        // Joining mid-song may give us the spurious text as the very first ICY
        // update. Correct it once the playlist arrives. Retire a stale cover
        // after the scheduled end rather than attributing speech to the artist.
        if (labelMs < it->endMs - overlapMs && labelMs >= it->startMs - overlapMs) {
            if (utcMs > it->endMs + 20'000) return {cursor, {station, "", {}}, true};
            if (utcMs < it->endMs && label == marks.rend() - 1 &&
                !sameSong(label->track, it->artist, it->title))
                return {label->start, {it->artist, it->title, trackProfile(it->artist, it->title)}, false};
        }
        break;
    }
    if (label != marks.rend()) return *label;
    return {0, {station, "", {}}, true};
}

std::string Broadcast::artwork(const Track& track) const {
    for (auto it = tracks.rbegin(); it != tracks.rend(); ++it)
        if (sameSong(track, it->artist, it->title)) return it->artwork;
    return {};
}

std::optional<std::pair<Frame, Frame>> Broadcast::show(std::string_view name, Frame at) const {
    // ICY replaces the show name with each track. Only a different
    // station-prefixed programme title ends it, not a song or an empty tag.
    const auto wanted = key(name);
    for (size_t i = 0; i < showNames.size(); ++i) {
        if (showNames[i].second != wanted) continue;
        const Frame end = i+1 < showNames.size() ? showNames[i+1].first : std::numeric_limits<Frame>::max();
        if (end > at) return std::pair{showNames[i].first, end};
    }
    return {};
}

Vibe Broadcast::recent(Frame cursor, int64_t utcMs) const {
    std::deque<Track> played;
    for (auto it = marks.rbegin(); it != marks.rend() && played.size() < 6; ++it) {
        if (it->start > cursor || it->speechSlot) continue;
        const auto next = it == marks.rbegin() ? cursor : (it - 1)->start;
        if (next - it->start < 20 * rate) continue;
        auto track = it->track;
        if (it == marks.rbegin()) track.vibe = meter.measure(track.vibe);
        played.push_front(std::move(track));
    }
    for (auto it = tracks.rbegin(); it != tracks.rend() && played.size() < 6; ++it) {
        if (it->startMs > utcMs || std::any_of(played.begin(), played.end(), [&](const Track& track) {
                return sameSong(track, it->artist, it->title);
            })) continue;
        played.push_front({it->artist, it->title, trackProfile(it->artist, it->title)});
    }
    return recentVibe(played);
}

void Broadcast::discardBefore(Frame cursor) {
    while (showNames.size() > 1 && showNames[1].first <= cursor) showNames.pop_front();
    while (marks.size() > 25 && marks[24].start < cursor) marks.pop_front();
    while (tracks.size() > 24) tracks.pop_front();
}

} // namespace radio
