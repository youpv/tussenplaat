#pragma once

#include "breaks.hpp"

namespace radio {

// Sky Radio and Radio 10 share Triton's spot timings and the Dutch
// government campaign tones. Each still recognises its own break idents.
class TritonDetector : public Detector {
public:
    using Detector::Detector;
    void commercial(Frame at, Frame duration) override;

protected:
    void observeSpot(Signal signal);
    void closingIdent(Frame end, Frame recognised);
    void finish(Frame at);
    bool canExpire(Frame at) const { return !standalone && at >= through; }

    bool standalone = false;
    Frame lastSong = -1, latest = -1, lastExit = -10 * rate;

private:
    Frame through = -1, campaign = -1;
};

} // namespace radio
