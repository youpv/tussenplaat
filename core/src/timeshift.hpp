#pragma once

#include "audio.hpp"
#include <deque>
#include <utility>

namespace radio {

// The write head follows the network. The listener reads independently by absolute frame.
// Retain MP3 packets, not expanded stereo PCM (1.44 MB/min for the 192 kbit/s NPO feed).
class TimeShift {
public:
    using Listener = std::function<void(Frame, Audio)>;
    using Metadata = std::function<void(Frame, std::string)>;
    void connect(size_t interval);
    void feed(Bytes network, const Listener& listen, const Metadata& title, bool eof = false);
    Frame head() const { return received; }
    // True once after a reconnect that no longer overlapped what was received.
    bool takeGap() { return std::exchange(gap, false); }
    size_t pendingBytes() const { return decoder.pendingBytes(); }
    size_t read(Frame at, std::span<Stereo> out);
    void discardBefore(Frame at);
private:
    struct Block {
        Frame start;
        int phase;
        bool fresh;
        std::vector<uint8_t> bytes;
        int size = 0;
    };
    void ingest(Bytes data, const Listener& listen, bool eof);
    std::deque<Block> blocks;
    Icy icy;
    Mp3 decoder;
    Frame received = 0, cached = -1;
    Samples pcm;
    bool fresh = true, joining = false, gap = false;
    size_t overlap = 0;
    std::vector<uint8_t> tail, prefix;
};

} // namespace radio
