#include "timeshift.hpp"

#include <algorithm>

namespace radio {

void TimeShift::connect(size_t interval) {
    icy = Icy(interval);
    joining = !tail.empty();
    prefix.clear();
    overlap = 0;
}

void TimeShift::feed(Bytes network, const Listener& listen, const Metadata& title, bool eof) {
    icy.feed(network, [&](Bytes data) { ingest(data, listen, false); },
             [&](std::string value) {
                 if (!joining && !overlap) title(received, std::move(value));
             });
    if (eof) ingest({}, listen, true);
}

void TimeShift::ingest(Bytes data, const Listener& listen, bool eof) {
    // Icecast can send a burst from before the disconnect. Never replay that prefix twice.
    if (joining) {
        prefix.insert(prefix.end(), data.begin(), data.end());
        if (prefix.size() < 2048 && !eof) return;
        joining = false;
        data = prefix;
        auto probe = data.first(std::min<size_t>(data.size(), 2048));
        auto match = std::find_end(tail.begin(), tail.end(), probe.begin(), probe.end());
        overlap = tail.end() - match;
        if (!overlap) {
            decoder = Mp3{};
            fresh = gap = true;
            tail.clear();
        }
    }
    const size_t skip = std::min(data.size(), overlap);
    overlap -= skip;
    data = data.subspan(skip);
    if (data.empty() && !eof) return;
    if (tail.size() >= 2 * 1024 * 1024) tail.erase(tail.begin(), tail.end() - 1024 * 1024);
    if (!data.empty()) tail.insert(tail.end(), data.begin(), data.end());

    const Frame begin = received;
    auto decoded = decoder.decode(data, eof, [&](Bytes packet, int phase, int count) {
        if (fresh || blocks.empty() || blocks.back().size >= rate) {
            blocks.push_back({received, phase, fresh, {}});
            fresh = false;
        }
        auto& current = blocks.back();
        current.bytes.insert(current.bytes.end(), packet.begin(), packet.end());
        current.size += count;
        received += count;
    });
    if (!decoded.empty()) listen(begin, decoded);
}

size_t TimeShift::read(Frame at, std::span<Stereo> out) {
    if (blocks.empty() || at < blocks.front().start || at >= received) return 0;
    auto it = std::upper_bound(blocks.begin(), blocks.end(), at,
                               [](Frame f, const Block& b) { return f < b.start; }) - 1;
    size_t done = 0;
    while (it != blocks.end() && !out.empty()) {
        if (cached != it->start || int(pcm.size()) != it->size) {
            // Prime the MP3 bit reservoir, synthesis filters and fractional resampler before a seek.
            const auto first = it == blocks.begin() || it->fresh ? it : it - 1;
            Mp3 reader(first->phase);
            if (first != it) reader.decode(first->bytes, true);
            pcm = reader.decode(it->bytes, true);
            cached = it->start;
            if (int(pcm.size()) != it->size) return done;
        }
        const size_t offset = at - it->start;
        const size_t count = std::min(out.size(), pcm.size() - offset);
        std::copy_n(pcm.data() + offset, count, out.data());
        done += count;
        at += count;
        out = out.subspan(count);
        ++it;
    }
    return done;
}

void TimeShift::discardBefore(Frame at) {
    // The block immediately before the playhead is needed for MP3 decoder priming.
    while (blocks.size() > 2 && blocks[2].start <= at) blocks.pop_front();
}

} // namespace radio
