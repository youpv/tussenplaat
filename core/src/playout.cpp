#include "playout.hpp"

#include <algorithm>
#include <cmath>

namespace radio {
namespace {

int millis(Frame samples) { return int(samples * 1000 / rate); }

int16_t sample(float v) {
    return static_cast<int16_t>(std::clamp(std::lround(v), -32768L, 32767L));
}

// Complementary gains, zero slope at each end. Consume the last sample of
// the outgoing file even when it falls in the middle of a hardware buffer.
void blend(std::span<Stereo> from, float a, Audio to, float b, Frame offset, Frame length) {
    for (size_t i = 0; i < from.size(); ++i) {
        const float x = length < 2 ? 1.f : float(offset+i) / float(length-1);
        const float weight = x*x*(3-2*x);
        const float left = a*(1-weight), right = b*weight;
        from[i] = {sample(left*from[i].left + right*to[i].left),
                   sample(left*from[i].right + right*to[i].right)};
    }
}

} // namespace

Playout::Playout(TimeShift& stream, Broadcast& info, AirClock& clock, Breaks& breaks,
                 const StationProfile& profile, Monitor monitor)
    : stream(stream), info(info), clock(clock), breaks(breaks), profile(profile), monitor(std::move(monitor)) {}

void Playout::configure(Options value) {
    value.lookahead = std::clamp(value.lookahead, 10, 15);
    if (value.lookahead > options.lookahead && stage == Stage::radio) waiting = true;
    // Reducing the lookahead must never discard already buffered programme.
    // Only the explicit live command can request a seek.
    options = value;
}

void Playout::programmes(std::vector<Show> ignored) {
    // Replacing a selection never disposes of a song already in playback.
    // At EOF the new rules decide where it's safe to return.
    if (current && current->type == Content::show) {
        current = nullptr;
        reason = Content::manual;
    }
    shows.clear();
    for (auto& slot : ignored) shows.push_back({std::move(slot)});
    alignShows();
    if (song && !current && !toLive) {
        if (const auto* block = next(cursor); block && block->begin <= cursor) {
            current = block;
            reason = block->type;
        }
    }
}

void Playout::alignShows() {
    for (auto& [slot, span] : shows) {
        if (slot.endMs == 0) {
            const auto heard = info.show(slot.name, cursor);
            if (heard) {
                span.begin = heard->first;
                span.end = heard->second;
            } else if (current != &span) span.begin = span.end = 0;
            continue;
        }
        span.begin = clock.position(slot.startMs);
        span.end = clock.position(slot.endMs);
        // The presenter took over at 11:59:54. The Ster exit was 10.095 s
        // before noon on the recording clock, immediately before the host.
        // Include that introduction without skipping the previous DJ.
        for (const auto& ad : breaks.entries()) {
            if (ad.type == Content::ad && ad.end <= span.begin &&
                span.begin - ad.end <= 12*rate) span.begin = ad.end;
        }
    }
}

const Break* Playout::next(Frame at) const {
    auto* block = breaks.next(at, options);
    for (const auto& choice : shows) {
        const auto& span = choice.interval;
        if (span.end > at && span.end > span.begin && (!block || span.begin <= block->begin))
            block = &span;
    }
    return block;
}

void Playout::skip() {
    if (stage == Stage::radio && started && library.size()) manual = true;
}

void Playout::live() {
    toLive = true;
    manual = false;
}

void Playout::transition(Stage next, Frame length) {
    stage = next;
    fadePosition = 0;
    fadeLength = length;
}

Frame Playout::safeReturn(Frame desired) {
    // At 09:02 just 1.62 s separated the bulletin and the next Ster marker.
    // A return there leaves only 120 ms to fade out again. Keep both fades
    // intact by waiting for the first gap long enough for the round trip.
    while (desired != openEnd) {
        auto block = next(desired);
        if (!block || block->begin >= desired + fadeOut + fadeIn) break;
        current = block;
        reason = block->type;
        desired = block->end;
    }
    return desired;
}

Frame Playout::target() const {
    if (!current) return 0;
    Frame finish = current->end;
    if (reason == Content::show && (finish == openEnd || finish - edge() > 4*60*rate)) return 0;
    if (finish == openEnd) {
        const Frame predicted = reason == Content::ad ? profile.expectedAd :
                                reason == Content::news ? profile.expectedNews : profile.expectedTalk;
        finish = current->begin + predicted;
    }
    // A previous overrun is useful here: pick a shorter song to consume that
    // delay on the next break, without dropping any intervening programme.
    return std::max<Frame>(1, finish - edge() + fadeOut);
}

bool Playout::choose(std::unique_ptr<SongReader>& reader) {
    const auto duration = target();
    const auto* file = library.select(recent, duration, reason == Content::show && !duration);
    if (!file) return false;
    reader = std::make_unique<SongReader>(*file);
    library.played(*file);
    return true;
}

bool Playout::startMusic(const Break* block) {
    current = block;
    reason = block ? block->type : Content::manual;
    recent = info.recent(cursor, clock.at(cursor));
    if (!choose(song)) return false;
    manual = false;
    Frame overlap = block ? std::clamp(block->begin - cursor, Frame(0), fadeIn) : fadeIn;
    transition(overlap ? Stage::enter : Stage::music, overlap);
    return true;
}

bool Playout::finishMusic() {
    // Decide only when all that remains in this song is the final crossfade.
    // Once the first sample of another file is mixed, it too must reach EOF.
    // A listener can recognise an ad and press skip before the first marker.
    // Keep the programme following that break, even if it is already buffered.
    if (!current && !toLive) {
        const auto* identified = next(cursor);
        if (identified && identified->begin <= edge()) {
            current = identified;
            reason = identified->type;
        }
    }
    const Frame resume = safeReturn(toLive || !current ? edge() : current->end);
    // Allow for the overlapping tails plus up to one socket read of jitter.
    // Both sides of the fade are already available before it starts.
    const auto reserve = lead() - fadeIn - fadeOut - rate/2;
    if (resume != openEnd && stream.head() - resume >= reserve) {
        cursor = resume;
        current = nullptr;
        toLive = false;
        transition(Stage::back, song->remaining());
    } else {
        if (!choose(incoming)) return false;
        transition(Stage::handoff, song->remaining());
    }
    return true;
}

int Playout::radio(std::span<Stereo> out) {
    if (waiting || stream.head() - cursor < 5*rate) {
        waiting = true;
        if (stream.head() - cursor < lead()) return 0;
        if (!started) cursor = edge();
        started = true;
        waiting = false;
    }
    const auto* block = next(cursor);
    if (toLive) {
        const auto dest = edge();
        const auto* there = next(dest);
        if (dest > cursor + fadeIn && (!there || there->begin >= dest + 2*fadeIn)) {
            const Frame n = block ? std::clamp(block->begin - cursor, Frame(0), fadeIn) : fadeIn;
            departing.resize(n);
            if (n > 0 && stream.read(cursor, departing) != size_t(n)) return 0;
            cursor = dest;
            block = there;
            toLive = false;
            if (n > 0) {
                transition(Stage::jump, n);
                return jump(out);
            }
        } else if (dest <= cursor + fadeIn) toLive = false;
    }
    if (manual || (block && block->begin - cursor <= fadeIn)) {
        const auto* cause = block && block->begin - cursor <= fadeIn ? block : nullptr;
        if (startMusic(cause)) return music(out);
        // Startup can coincide with a break before the first file has been scanned.
        if (!cause || cause->end > edge()) return 0;
        cursor = cause->end;
        current = nullptr;
        return 0;
    }
    if (block) out = out.first(std::min<Frame>(out.size(), block->begin - cursor - fadeIn));
    const auto n = stream.read(cursor, out);
    if (n && monitor) monitor({Stage::radio, out.first(n), cursor});
    cursor += Frame(n);
    return int(n);
}

int Playout::jump(std::span<Stereo> out) {
    auto n = size_t(std::min<Frame>(out.size(), fadeLength - fadePosition));
    auto dest = std::span(other).first(n);
    if (stream.read(cursor, dest) != n) return 0;
    std::copy_n(departing.data()+fadePosition, n, out.data());
    blend(out.first(n), 1, dest, 1, fadePosition, fadeLength);
    if (monitor) monitor({Stage::jump, out.first(n), cursor, nullptr, -1, nullptr, -1, fadePosition, fadeLength});
    cursor += Frame(n);
    fadePosition += Frame(n);
    if (fadePosition == fadeLength) transition(Stage::radio, 0);
    return int(n);
}

int Playout::music(std::span<Stereo> out) {
    if (stage == Stage::music && song->remaining() <= fadeOut && !finishMusic()) return 0;
    const Frame limit = stage == Stage::music ? song->remaining() - fadeOut : fadeLength - fadePosition;
    const auto n = size_t(std::min<Frame>(out.size(),limit));
    out = out.first(n);
    auto aux = std::span(other).first(n);
    const bool withRadio = stage == Stage::enter || stage == Stage::back;
    if (withRadio && stream.read(cursor, aux) != n) return 0;
    Rendered slice{stage, out, withRadio ? cursor : -1, &song->song, song->position(),
                   incoming ? &incoming->song : nullptr, incoming ? incoming->position() : -1,
                   fadePosition, fadeLength};
    if (song->read(out) != n) return 0;
    const auto gain = song->song.gain;
    if (stage == Stage::music) {
        for (auto& s : out) s = {sample(s.left*gain), sample(s.right*gain)};
    } else if (stage == Stage::handoff) {
        if (incoming->read(aux) != n) return 0;
        blend(out, gain, aux, incoming->song.gain, fadePosition, fadeLength);
    } else if (stage == Stage::back) {
        blend(out, gain, aux, 1, fadePosition, fadeLength);
    } else {
        // The primary buffer contains the incoming music. Reverse the gains.
        blend(aux, 1, out, gain, fadePosition, fadeLength);
        std::copy(aux.begin(), aux.end(), out.begin());
    }
    if (monitor) monitor(slice);
    if (withRadio) cursor += Frame(n);
    if (stage != Stage::music) {
        fadePosition += Frame(n);
        if (fadePosition == fadeLength) {
            if (stage == Stage::back) {
                song.reset();
                transition(Stage::radio, 0);
            } else {
                if (stage == Stage::handoff) song = std::move(incoming);
                transition(Stage::music, 0);
            }
        }
    }
    return int(n);
}

int Playout::render(std::span<Stereo> out) {
    alignShows();
    int written = 0;
    while (!out.empty()) {
        auto part = out.first(std::min(out.size(),size_t(quantum)));
        int n = stage == Stage::radio ? radio(part) : stage == Stage::jump ? jump(part) : music(part);
        if (n <= 0) break;
        written += n;
        out = out.subspan(n);
    }
    // A socket stall consumes the buffer, but it doesn't move a listener
    // closer to the live broadcast. Only use this clock for the display.
    // All reads and transitions still require audio actually received.
    onAir = std::max(stream.head(), onAir + written);
    if (current && current->type == Content::show && stage != Stage::enter) {
        // A two-hour show would otherwise retain ~173 MB of discarded radio.
        // Keep the protected live edge and everything following the show.
        cursor = std::max(cursor, std::min(edge(), current->end));
    }
    stream.discardBefore(cursor);
    clock.discardBefore(cursor);
    info.discardBefore(cursor);
    if (!current || current->type == Content::show) breaks.discardBefore(cursor);
    return written;
}

Snapshot Playout::snapshot() const {
    Snapshot state;
    state.librarySize = int(library.size());
    state.buffering = !song && waiting;
    state.bufferedMs = millis(std::min(lead(), stream.head() - cursor));
    state.pendingLive = toLive && song;
    state.delayMs = millis(std::max<Frame>(0, std::max(onAir, stream.head()) - lead() - cursor));
    if (song) {
        state.filler = true;
        state.artist = song->song.track.artist;
        state.title = song->song.track.title;
        state.elapsedMs = millis(song->position());
        state.durationMs = millis(song->song.frames);
        switch (reason) {
        case Content::ad: state.status = "Reclame overslaan"; break;
        case Content::news: state.status = "Nieuws overslaan"; break;
        case Content::talk: state.status = "Presentatie overslaan"; break;
        case Content::show:
            for (const auto& selection : shows)
                if (&selection.interval == current) state.status = selection.slot.name + " overslaan";
            break;
        case Content::manual: state.status = "Eigen muziek"; break;
        }
    } else {
        auto programme = info.at(cursor, clock.at(cursor));
        state.artist = programme.track.artist;
        state.title = programme.track.title;
        if (!programme.speechSlot) state.artwork = info.artwork(programme.track);
        state.status = options.skipAds ? "Reclamefilter aan" : "Reclamefilter uit";
    }
    return state;
}

} // namespace radio
