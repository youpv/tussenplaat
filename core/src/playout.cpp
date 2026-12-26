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

void fade(std::span<Stereo> pcm, bool in, Frame offset, Frame length) {
    for (size_t i = 0; i < pcm.size(); ++i) {
        const float x = length < 2 ? 1.f : float(offset+i) / float(length-1);
        const float weight = x*x*(3-2*x), gain = in ? weight : 1-weight;
        pcm[i] = {sample(gain*pcm[i].left), sample(gain*pcm[i].right)};
    }
}

Frame frames(int ms) { return ms < 0 ? openEnd : Frame(ms) * rate / 1000; }

} // namespace

Playout::Playout(TimeShift& stream, Broadcast& info, AirClock& clock, Breaks& breaks,
                 const StationProfile& profile, Monitor monitor)
    : stream(stream), info(info), clock(clock), breaks(breaks), profile(profile), monitor(std::move(monitor)) {}

void Playout::configure(Options value) {
    // Up to 15 s is the listener's choice. A speaker in the room takes 4 s more.
    value.lookahead = std::clamp(value.lookahead, 10, 19);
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
    if ((song || stage == Stage::leave || stage == Stage::away) && !current && !toLive) {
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

// Only stream titles confirm a broadcast. A future playlist entry alone
// cannot silence the presenter, even when it matches a saved rule.
void Playout::titlesChanged() {
    if (!library.hasRules() && omitted.empty()) return;
    Frame active = -1;
    for (const auto& row : omitted) if (current == &row.interval) {
        active = row.title;
        current = nullptr;
    }
    omitted.clear();
    for (const auto& mark : info.titles()) {
        if (!mark.speechSlot && library.avoids(mark.track.artist, mark.track.title))
            omitted.push_back({mark.start, {Content::manual, mark.start}});
    }
    for (const auto& row : omitted) if (active == row.title) current = &row.interval;
}

// Where the song at a position ends, at or after from. openEnd while only a
// new title can tell. Empty when there is no song to replace: the plain button.
std::optional<Frame> Playout::songEnd(Frame at, int64_t utcMs, Frame from, Frame* opening) const {
    const auto rest = info.remainder(at, utcMs);
    if (!rest) return {};
    if (opening) {
        if (rest->title != at) return {};
        *opening = rest->startMs ? std::max<Frame>(0, std::min(at, clock.position(rest->startMs))) : at;
    }
    Frame end = openEnd;
    if (rest->endMs) end = clock.position(rest->endMs);
    if (rest->next >= 0) end = std::min(end, rest->next);
    if (rest->nextMs) end = std::min(end, clock.position(rest->nextMs));
    for (const auto& part : breaks.entries()) {
        if (part.begin == part.end || part.end <= at) continue;
        // Pressed during a break that was recognised later, or not filtered.
        if (part.begin <= at) return {};
        end = std::min(end, part.begin);
    }
    // The playlist says the song is over, or the title is older than any song.
    if (end == openEnd ? std::max(edge(), from) - rest->title >= longestSong : end <= at) return {};
    return end == openEnd ? end : std::max(end, from);
}

const Break* Playout::next(Frame at) const {
    auto* block = breaks.next(at, options);
    for (const auto& choice : shows) {
        const auto& span = choice.interval;
        if (span.end > at && span.end > span.begin && (!block || span.begin <= block->begin))
            block = &span;
    }
    for (const auto& row : omitted) {
        const auto& span = row.interval;
        if (span.end > at && span.end > span.begin && (!block || span.begin < block->begin))
            block = &span;
    }
    return block;
}

void Playout::skip() {
    if (stage == Stage::radio && started && (library.size() || source)) manual = true;
}

void Playout::live(Frame from) {
    toLive = true;
    liveFrom = from;
    if (from) tuned = 0;
    manual = false;
}

void Playout::transition(Stage next, Frame length) {
    stage = next;
    fadePosition = 0;
    fadeLength = length;
}

// Allow for the overlapping tails plus up to one socket read of jitter.
// Both sides of the fade are already available before it starts.
bool Playout::buffered(Frame at) const {
    return at != openEnd && stream.head() - at >= lead() - fadeIn - fadeOut - rate/2;
}

// Where the radio can resume right now, or openEnd while it can't, and the
// last block that is skipped on the way there.
Frame Playout::landing(const Break*& block) const {
    const Frame at = destination(block);
    return buffered(at) ? at : openEnd;
}

Frame Playout::destination(const Break*& block) const {
    block = current;
    if (toLive && edge() < liveFrom) return openEnd;
    // A listener can recognise an ad and press skip before the first marker.
    // Keep the programme following that break, even if it is already buffered.
    if (!block && !toLive) {
        const auto* identified = next(cursor);
        if (identified && identified->begin <= edge()) block = identified;
    }
    Frame desired = toLive || !block ? edge() : block->end;
    // At 09:02 just 1.62 s separated the bulletin and the next Ster marker.
    // A return there leaves only 120 ms to fade out again. Keep both fades
    // intact by waiting for the first gap long enough for the round trip.
    while (desired != openEnd) {
        const auto* following = next(desired);
        if (!following || following->begin >= desired + fadeOut + fadeIn) break;
        block = following;
        desired = following->end;
    }
    return desired;
}

bool Playout::resume() {
    const Break* block;
    const Frame at = landing(block);
    if (block != current) {
        current = block;
        reason = block->type;
    }
    if (at == openEnd) return false;
    cursor = at;
    current = nullptr;
    toLive = false;
    return true;
}

Frame Playout::target(bool queue) const {
    if (!current) return 0;
    Frame finish = current->end;
    if (reason == Content::show && (finish == openEnd || finish - edge() > 4*60*rate)) return 0;
    if (finish == openEnd) {
        if (reason == Content::manual) return 0;
        const Frame predicted = reason == Content::ad ? profile.adDuration(clock.at(current->begin), queue) :
                                reason == Content::news ? profile.expectedNews : profile.expectedTalk;
        finish = current->begin + predicted;
    }
    // A previous overrun is useful here: pick a shorter song to consume that
    // delay on the next break, without dropping any intervening programme.
    return std::max<Frame>(1, finish - edge() + fadeOut);
}

bool Playout::choose(std::unique_ptr<SongReader>& reader) {
    const auto duration = target();
    while (const auto* file = library.select(recent, duration, reason == Content::show && !duration)) {
        reader = std::make_unique<SongReader>(*file);
        library.played(*file);
        if (!reader->failed()) return true;
        // Deleted or moved since it was measured.
        library.remove(reader->song.path);
        reader.reset();
    }
    return false;
}

bool Playout::startMusic(const Break* block) {
    const Frame overlap = block ? std::clamp(block->begin - cursor, Frame(0), fadeIn) : fadeIn;
    if (!block) {
        skipAt = cursor;
        skipMs = clock.at(cursor);
        if (const auto end = songEnd(skipAt, skipMs, cursor + overlap)) {
            skipped = {Content::manual, cursor + overlap, *end};
            block = &skipped;
        }
    }
    current = block;
    reason = block ? block->type : Content::manual;
    recent = info.recent(cursor, clock.at(cursor));
    brief = block && !manual && block->type == Content::ad && tuned < tuning;
    if (source) {
        localOnly = localFirst = false;
        ask();
    } else if (!choose(song)) return false;
    manual = false;
    if (song) transition(overlap ? Stage::enter : Stage::music, overlap);
    else transition(overlap ? Stage::leave : Stage::away, overlap);
    return true;
}

bool Playout::finishMusic() {
    // Decide only when all that remains in this song is the final crossfade.
    // Once the first sample of another file is mixed, it too must reach EOF.
    if (resume()) {
        transition(Stage::back, song->remaining());
    } else {
        if (!choose(incoming)) return false;
        brief = false;
        transition(Stage::handoff, song->remaining());
    }
    return true;
}

int Playout::radio(std::span<Stereo> out) {
    if (waiting || stream.head() - cursor < 5*rate) {
        waiting = true;
        if (stream.head() - cursor < lead()) return 0;
        if (!started) {
            cursor = edge();
            // Only the last seconds of a break: its end has been received. Wait
            // for enough audio behind it instead of starting a song. An end in
            // the future, such as that of a whole programme, takes music.
            current = next(cursor);
            if (current && current->begin <= cursor + fadeIn) {
                const Break* last;
                const Frame end = destination(last);
                if (end <= stream.head() && !buffered(end)) {
                    current = nullptr;
                    return 0;
                }
                if (buffered(end)) cursor = end;
            }
            current = nullptr;
        }
        started = true;
        waiting = false;
    }
    const auto* block = next(cursor);
    if (toLive && edge() >= liveFrom) {
        const auto dest = edge();
        const auto* there = next(dest);
        if (dest > cursor + fadeIn && (!there || there->begin >= dest + 2*fadeIn)) {
            const Frame n = block ? std::clamp(block->begin - cursor, Frame(0), fadeIn) : fadeIn;
            if (!depart(dest, n)) return 0;
            block = there;
            toLive = false;
            if (n > 0) return jump(out);
        } else if (dest <= cursor + fadeIn) toLive = false;
    }
    if (manual || (block && block->begin - cursor <= fadeIn)) {
        const auto* cause = block && block->begin - cursor <= fadeIn ? block : nullptr;
        if (!manual) {
            // Far enough behind, the whole block has already been received. Go
            // straight past it: music would only add to the delay.
            current = cause;
            const Break* last;
            const Frame dest = landing(last);
            current = nullptr;
            if (dest != openEnd) {
                const Frame n = std::clamp(cause->begin - cursor, Frame(0), fadeIn);
                if (!depart(dest, n)) return 0;
                return n > 0 ? jump(out) : radio(out);
            }
        }
        if (startMusic(cause)) return song ? music(out) : away(out);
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
    tuned += Frame(n);
    return int(n);
}

// Move the radio, and keep its last moments to fade out over the new position.
bool Playout::depart(Frame dest, Frame length) {
    departing.resize(length);
    if (length > 0 && stream.read(cursor, departing) != size_t(length)) return false;
    cursor = dest;
    if (length > 0) transition(Stage::jump, length);
    return true;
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
    if (brief && stage == Stage::music) {
        // Past the middle it is nicer, and hardly longer, to hear the rest.
        if (2 * song->position() >= song->song.frames) brief = false;
        else if (resume()) {
            brief = false;
            transition(Stage::back, fadeOut);
        }
    }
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

void Playout::ask() {
    ++request;
    outside = Outside::requested;
    patienceLeft = patience;
    left = openEnd;
}

void Playout::fail() {
    // When nothing of this request was heard, the listener is still owed
    // music: a local song comes before any return to the radio. Either way
    // the rest of this filler stays local.
    localFirst = outside == Outside::requested;
    localOnly = true;
    outside = Outside::over;
    if (stage == Stage::away) settle();
}

// The other app is silent and owes nothing. Decide once what follows.
void Playout::settle() {
    if (localFirst && choose(song)) {
        outside = Outside::none;
        transition(Stage::music, 0);
    } else if (resume()) {
        outside = Outside::none;
        transition(Stage::rejoin, fadeIn);
    } else if (source && !localOnly) {
        brief = false;
        ask();
    } else if (choose(song)) {
        outside = Outside::none;
        transition(Stage::music, 0);
    }
    // With no local file either, stay silent until the radio can resume.
}

void Playout::external(bool available) {
    source = available;
    if (!available && outside == Outside::requested) fail();
}

bool Playout::externalStarted(int id, int remainingMs) {
    if (id != request || outside != Outside::requested) return false;
    outside = Outside::playing;
    left = frames(remainingMs);
    elapsed = 0;
    return true;
}

void Playout::externalRemaining(int id, int remainingMs) {
    if (id == request && outside == Outside::playing) left = frames(remainingMs);
}

void Playout::externalEnded(int id) {
    if (id != request || outside != Outside::playing) return;
    outside = Outside::over;
    if (stage == Stage::away) settle();
}

void Playout::externalFailed(int id) {
    if (id == request && (outside == Outside::requested || outside == Outside::playing)) fail();
}

External Playout::external() const {
    External view;
    view.request = request;
    view.state = outside == Outside::requested ? External::State::requested :
                 outside == Outside::playing ? External::State::playing :
                 stage == Stage::rejoin ? External::State::returning :
                 source ? External::State::idle : External::State::off;
    const Break* block;
    // Without a known length: less than half of an average song.
    view.enough = outside == Outside::playing && brief && landing(block) != openEnd &&
                  (left == openEnd ? elapsed < 100*rate : elapsed < left);
    view.more = outside == Outside::playing && landing(block) == openEnd;
    return view;
}

int Playout::away(std::span<Stereo> out) {
    if (stage == Stage::away) {
        if (outside == Outside::requested && patienceLeft <= 0) fail();
        else if (outside == Outside::over) settle();
        else if (outside == Outside::playing && left > 0 && left <= fadeOut && resume()) {
            // Only a reported end time gets here. The radio rises under the
            // last 1.5 s of the song; a late report keeps the minimum fade.
            outside = Outside::none;
            transition(Stage::rejoin, std::max(left, fadeIn));
        }
        if (song) return music(out);
    }
    if (stage == Stage::away) {
        std::fill(out.begin(), out.end(), Stereo{});
        if (monitor) monitor({stage, out});
    } else {
        out = out.first(size_t(std::min<Frame>(out.size(), fadeLength - fadePosition)));
        if (stream.read(cursor, out) != out.size()) return 0;
        fade(out, stage == Stage::rejoin, fadePosition, fadeLength);
        if (monitor) monitor({stage, out, cursor, nullptr, -1, nullptr, -1, fadePosition, fadeLength});
        cursor += Frame(out.size());
        fadePosition += Frame(out.size());
        if (fadePosition == fadeLength) transition(stage == Stage::rejoin ? Stage::radio : Stage::away, 0);
    }
    // Both countdowns follow the output clock, like the app that is playing.
    if (outside == Outside::requested) patienceLeft -= Frame(out.size());
    if (outside == Outside::playing) elapsed += Frame(out.size());
    if (outside == Outside::playing && left != openEnd) left -= Frame(out.size());
    return int(out.size());
}

int Playout::render(std::span<Stereo> out) {
    alignShows();
    for (auto& [title, span] : omitted) {
        if (span.end <= cursor && current != &span) continue;
        const auto end = songEnd(title, clock.at(title), title, &span.begin);
        span.end = end.value_or(span.begin);
        if (!end && current == &span) current = nullptr;
    }
    if (current == &skipped) {
        if (const auto end = songEnd(skipAt, skipMs, skipped.begin)) skipped.end = *end;
        else current = nullptr;
    }
    int written = 0;
    while (!out.empty()) {
        auto part = out.first(std::min(out.size(),size_t(quantum)));
        int n = stage == Stage::radio ? radio(part) : stage == Stage::jump ? jump(part) :
                song ? music(part) : away(part);
        if (n <= 0) break;
        written += n;
        out = out.subspan(n);
    }
    // A socket stall consumes the buffer, but it doesn't move a listener
    // closer to the live broadcast. Only use this clock for the display.
    // All reads and transitions still require audio actually received.
    onAir = std::max(stream.head(), onAir + written);
    if (current && current->type == Content::show && stage != Stage::enter && stage != Stage::leave) {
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

Ranking Playout::rank(const std::vector<Candidate>& tracks) const {
    Frame goal = 0;
    Vibe vibe = recent;
    if (song || stage == Stage::leave || stage == Stage::away) {
        goal = target(true);
        if (current == &skipped && skipped.end == openEnd) {
            const auto estimated = info.estimatedSongEnd(skipAt, skipMs);
            if (estimated >= 0) goal = std::max<Frame>(1, estimated - edge() + fadeOut);
        }
    } else {
        // Not asked yet: what skip() would have to fill at this moment.
        vibe = info.recent(cursor, clock.at(cursor));
        const auto end = songEnd(cursor, clock.at(cursor), cursor + fadeIn);
        if (end && *end != openEnd) goal = std::max<Frame>(1, *end - edge() + fadeOut);
    }
    auto order = radio::rank(tracks, vibe, profile.name, millis(goal));
    if (library.hasRules()) std::erase_if(order, [&](int i) {
        return library.avoids(tracks[i].artist, tracks[i].title);
    });
    return {std::move(order), millis(goal)};
}

Snapshot Playout::snapshot() const {
    Snapshot state;
    state.librarySize = int(library.size());
    state.utcMs = clock.at(cursor);
    state.buffering = !song && waiting;
    state.bufferedMs = millis(std::min(lead(), stream.head() - cursor));
    const bool elsewhere = stage == Stage::leave || stage == Stage::away;
    state.pendingLive = toLive && (song || elsewhere);
    state.delayMs = millis(std::max<Frame>(0, std::max(onAir, stream.head()) - lead() - cursor));
    if (song || elsewhere) {
        state.filler = true;
        state.external = !song;
        if (song) {
            state.artist = song->song.track.artist;
            state.title = song->song.track.title;
            state.elapsedMs = millis(song->position());
            state.durationMs = millis(song->song.frames);
        }
        switch (reason) {
        case Content::ad: state.status = "Reclame overslaan"; break;
        case Content::news: state.status = "Nieuws overslaan"; break;
        case Content::talk: state.status = "Presentatie overslaan"; break;
        case Content::show:
            for (const auto& selection : shows)
                if (&selection.interval == current) state.status = selection.slot.name + " overslaan";
            break;
        case Content::manual:
            state.status = current && current != &skipped ? "Nummer overslaan" : "Eigen muziek";
            break;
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
