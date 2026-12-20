#include "broadcast.hpp"

#include <algorithm>
#include <limits>

namespace radio {

namespace {

// Billy Ocean ended early, 35 s before the listed end. The conflicting
// publications during INXS and Ashe overlapped the real songs by 63–161 s.
constexpr int64_t overlapMs = 40'000;
// The first strong 3 s speech score lagged the host by 3–5 s on Radio 5
// and Klassiek. Leave room for his first words in the return fade.
constexpr Frame speechLead = rate * 11 / 2;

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
        if (!current.speechSlot) {
            current.track.vibe = meter.measure(current.track.vibe);
            if (programme && current.presenter < 0 && speechSince >= 0 &&
                at - speechSince >= rate * 3 / 2)
                current.presenter = std::max(current.start, speechSince - speechLead);
        }
    }
    meter = {};
    speechSince = -1;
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

void Broadcast::speech(Frame at, int score, int64_t utcMs) {
    if ((station != "NPO Klassiek" && station != "NPO Radio 5") ||
        marks.empty() || marks.back().speechSlot) return;
    if (score < 1280) {
        speechSince = -1;
        return;
    }
    if (speechSince < 0) speechSince = at;
    // At the end of De bard, the programme title arrived almost a minute
    // after the presenter. Require sustained speech AND a matching schedule.
    auto& song = marks.back();
    if (station != "NPO Klassiek" || song.presenter >= 0 || at - speechSince < 5 * rate) return;
    for (const auto& entry : tracks) {
        if (entry.startMs <= song.announcedMs && song.announcedMs < entry.endMs &&
            entry.endMs >= utcMs && entry.endMs - utcMs <= 60'000 &&
            sameSong(song.track, entry.artist, entry.title)) {
            song.presenter = std::max(song.start, speechSince - speechLead);
            break;
        }
    }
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
        // An early announcement for the next song cannot make a retired
        // label current again. Find the entry belonging to the heard cue.
        if (labelMs < it->startMs - overlapMs) continue;
        if (labelMs < it->endMs - overlapMs) {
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
    // Radio 5, Radio 10 and the classical station often play artists the
    // profiles don't know. The station itself then stands in as the oldest song.
    if (const auto prior = stationVibe(station)) {
        const auto known = std::count_if(played.begin(), played.end(), [](const Track& track) {
            return track.vibe.style != Style::unknown && track.vibe.style != Style::excluded;
        });
        if (known < 3) played.push_front({station, "", *prior});
    }
    return recentVibe(played);
}

std::optional<Remainder> Broadcast::remainder(Frame cursor, int64_t utcMs) const {
    auto label = std::find_if(marks.begin(), marks.end(),
                              [cursor](const Programme& p) { return p.start > cursor; });
    if (label == marks.begin()) return {};
    const auto now = at(cursor, utcMs);
    Track song = now.track;
    // The title trails the playlist by 5-9 s. A title that is still ahead can
    // belong to the song the listener already hears.
    const bool ahead = label != marks.end() && !label->speechSlot &&
        std::any_of(tracks.begin(), tracks.end(), [&](const Metadata& entry) {
            return entry.startMs <= utcMs && corroborates(*label, entry);
        });
    if (ahead) song = (label++)->track;
    else if (now.speechSlot) return {};
    const auto& heard = *(label - 1);
    Remainder rest{heard.start};
    // On Klassiek, one title can be an entire work. Winterdromen ran for
    // 43:04, with the same composer and work on ICY and in the playlist.
    const int64_t maxDurationMs = station == "NPO Klassiek" ? 3 * 60 * 60'000 : 10 * 60'000;
    for (const auto& entry : tracks) {
        // Only an entry that was on air when its title appeared counts. A
        // repeated or stale entry, or one in another time zone, fails this.
        if (corroborates(heard, entry)) rest.startMs = entry.startMs;
        if (sameSong(song, entry.artist, entry.title) && entry.endMs - entry.startMs <= maxDurationMs &&
            entry.startMs <= heard.announcedMs && heard.announcedMs < entry.endMs)
            rest.endMs = entry.endMs;
    }
    if (label != marks.end()) {
        rest.next = label->start;
        for (const auto& entry : tracks)
            if (!label->speechSlot && corroborates(*label, entry)) rest.nextMs = entry.startMs;
    }
    if (heard.presenter >= 0) rest.next = heard.presenter;
    return rest;
}

Frame Broadcast::estimatedSongEnd(Frame cursor, int64_t utcMs) const {
    const auto heard = at(cursor, utcMs);
    if (heard.speechSlot) return -1;
    std::vector<int64_t> intervals;
    int64_t start = 0, later = 0;
    for (auto it = tracks.rbegin(); it != tracks.rend() && intervals.size() < 10; ++it) {
        if (it->startMs > utcMs) continue;
        if (!start && sameSong(heard.track, it->artist, it->title) && utcMs - it->startMs <= 8 * 60'000)
            start = it->startMs;
        const auto end = it->endMs > it->startMs ? it->endMs : later;
        const auto length = end - it->startMs;
        if (end <= utcMs && length >= 60'000 && length <= 6 * 60'000) intervals.push_back(length);
        later = it->startMs;
    }
    if (intervals.size() < 3) return -1;
    auto median = intervals.begin() + intervals.size()/2;
    std::nth_element(intervals.begin(), median, intervals.end());
    const auto first = start ? cursor - (utcMs - start) * rate / 1000 : heard.start;
    return first + *median * rate / 1000;
}

void Broadcast::discardBefore(Frame cursor) {
    while (showNames.size() > 1 && showNames[1].first <= cursor) showNames.pop_front();
    while (marks.size() > 25 && marks[24].start < cursor) marks.pop_front();
    while (tracks.size() > 24) tracks.pop_front();
}

} // namespace radio
