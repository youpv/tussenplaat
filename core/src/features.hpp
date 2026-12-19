#pragma once

#include "speech.hpp"

namespace radio {

struct Signal {
    Frame time;
    Cue cue;
    int score; // Thousandths of the normalised correlation or speech score.
};

// The same causal, non-audible measurements can be saved and replayed without
// redistributing a broadcast. Quiet correlation bins below 0.20 are omitted.
class Features {
public:
    using Listener = std::function<void(Signal)>;
    explicit Features(Signatures signatures) : sound(signatures) {}
    void feed(Audio samples, const Listener& observe);
private:
    Acoustics sound;
    Speech speech;
};

} // namespace radio
