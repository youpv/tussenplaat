#pragma once

#include "engine.hpp"
#include "fixtures.hpp"
#include <algorithm>
#include <map>

namespace fixtures {

// Reinsert ICY fields at the same compressed positions as the capture. The spacing
// is the greatest common divisor of the packet offsets across reconnected streams.
// Empty metadata bytes only exercise the network parser and never advance the clock.
class Recording {
public:
    static constexpr int interval = 128;
    static constexpr int64_t bytesPerSecond = 24000;

    explicit Recording(const std::string& directory) : input(directory + "/npo2.mp3", std::ios::binary) {
        CHECK(input);
        input.seekg(0, std::ios::end);
        length = input.tellg();
        input.seekg(0);
        CHECK(length > 0 && length % 576 == 0);
        for (auto& fields : readTable(directory + "/events.tsv")) {
            CHECK(fields.size() >= 3);
            int64_t position = std::stoll(fields[0]);
            CHECK(position >= 0 && position <= length);
            if (fields[1] == "origin") originMs = std::stoll(fields[2]);
            else if (fields[1] == "icy") {
                CHECK(position % interval == 0 && fields[2].size() <= 4080);
                titles.emplace(position, std::move(fields[2]));
            } else if (fields[1] == "track") {
                CHECK(fields.size() == 6);
                playlist.emplace(position, radio::Metadata{fields[4], fields[5], "",
                                  std::stoll(fields[2]), std::stoll(fields[3])});
            } else CHECK(false);
        }
        CHECK(originMs > 0);
        nextTitle = titles.begin();
        nextTrack = playlist.begin();
    }

    int64_t clock() const { return originMs + position * 1000 / bytesPerSecond; }
    int64_t frames() const { return length * 2; }
    int64_t remaining() const { return length - position; }

    template<class AudioSink, class PlaylistSink>
    void deliver(int64_t bytes, AudioSink feed, PlaylistSink metadata) {
        const auto limit = std::min(length, position + bytes);
        std::array<uint8_t, 8192> block;
        while (position < limit) {
            while (nextTrack != playlist.end() && nextTrack->first <= position) {
                metadata(nextTrack->second);
                ++nextTrack;
            }
            auto end = std::min<int64_t>(limit, position + block.size());
            if (nextTrack != playlist.end()) end = std::min(end, nextTrack->first);
            auto count = end - position;
            input.read(reinterpret_cast<char*>(block.data()), count);
            CHECK(input.gcount() == count);
            wire.clear();
            size_t used = 0;
            while (position < end) {
                const auto n = std::min<int64_t>(end - position, interval - position % interval);
                wire.insert(wire.end(), block.data()+used, block.data()+used+n);
                position += n;
                used += n;
                if (position % interval) continue;
                if (nextTitle != titles.end() && position == nextTitle->first) {
                    const auto& text = nextTitle->second;
                    const size_t records = (text.size()+15) / 16;
                    wire.push_back(uint8_t(records));
                    wire.insert(wire.end(), text.begin(), text.end());
                    wire.insert(wire.end(), records*16 - text.size(), 0);
                    ++nextTitle;
                } else {
                    wire.push_back(0);
                }
            }
            feed(radio::Bytes(wire), clock(), position == length);
        }
    }

    void push(radio::Engine& engine, int64_t bytes) {
        deliver(bytes,
            [&](radio::Bytes data, int64_t ms, bool end) { engine.feed(data, ms, end); },
            [&](const radio::Metadata& entry) { engine.metadata(entry); });
    }

private:
    std::ifstream input;
    int64_t originMs = 0, length = 0, position = 0;
    std::map<int64_t,std::string> titles;
    std::multimap<int64_t,radio::Metadata> playlist;
    decltype(titles)::const_iterator nextTitle;
    decltype(playlist)::const_iterator nextTrack;
    std::vector<uint8_t> wire;
};

} // namespace fixtures
