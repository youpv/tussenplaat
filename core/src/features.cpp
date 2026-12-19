#include "features.hpp"
#include <cmath>

namespace radio {

void Features::feed(Audio samples, const Listener& observe) {
    sound.feed(samples, [&](const Observation& slice) {
        for (size_t i = 0; i < slice.correlation.size(); ++i) {
            const int score = int(std::lround(1000 * slice.correlation[i]));
            if (score >= 200) observe({slice.time, Cue(i), score});
        }
        if (speech.observe(slice)) observe({slice.time, Cue::speech, int(std::lround(1000 * speech.score()))});
    });
}

} // namespace radio
