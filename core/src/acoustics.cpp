#include "acoustics.hpp"

#include <algorithm>
#include <cassert>
#include <cmath>

namespace radio {
namespace {

#include "npo2.inc"
#include "sky.inc"
#include "radio10.inc"

using Shape = decltype(Spectrum::shape);

float correlation(const Signature& ref, const Spectrum* input) {
    // Remove the time-average of each frequency band. The template is already
    // centred and scaled, so subtracting the input mean only changes its norm.
    Shape sum{}, product{}, power{};
    const auto n = ref.pattern.size();
    for (size_t t = 0; t < n; ++t) {
        const auto& pattern = ref.pattern[t];
        const auto& data = input[t].shape;
        for (size_t i = 0; i < sum.size(); ++i) {
            sum[i] += data[i];
            power[i] += data[i] * data[i];
            product[i] += data[i] * pattern[i];
        }
    }
    float norm = 0, dot = 0;
    for (size_t i = 0; i < sum.size(); ++i) {
        norm += power[i] - sum[i]*sum[i]/n;
        dot += product[i];
    }
    return norm > .001f ? dot/std::sqrt(norm) : 0;
}

} // namespace

Signature::Signature(Cue cue, std::span<const int8_t> rows) : cue(cue) {
    Shape mean{};
    assert(rows.size() && rows.size() % mean.size() == 0);
    pattern.resize(rows.size() / mean.size());
    for (size_t i = 0; i < rows.size(); ++i) mean[i % mean.size()] += rows[i];
    float sum = 0;
    for (auto& slice : pattern) {
        for (size_t i = 0; i < mean.size(); ++i) {
            slice[i] = rows[i] - mean[i] / pattern.size();
            sum += slice[i] * slice[i];
        }
        rows = rows.subspan(mean.size());
    }
    const float scale = 1/std::sqrt(sum);
    for (auto& slice : pattern)
        for (auto& v : slice) v *= scale;
}

Signatures radio10Signatures() {
    static const Signature signatures[] = {
        {Cue::radio10, tenShape}, {Cue::campaign, campaignShape}, {Cue::campaignEnd, campaignEndShape}
    };
    return signatures;
}

Signatures skySignatures() {
    static const Signature signatures[] = {
        {Cue::sky, skyShape}, {Cue::campaign, campaignShape}, {Cue::campaignEnd, campaignEndShape}
    };
    return signatures;
}

Signatures npo2Signatures() {
    static const Signature signatures[] = {
        {Cue::ster, sterShape}, {Cue::guitar, exitShape}, {Cue::ping, separatorShape},
        {Cue::hour, hourShape}, {Cue::half, halfShape}, {Cue::weather, weatherShape},
        {Cue::traffic, trafficShape}, {Cue::campaign, campaignShape},
        {Cue::campaignEnd, campaignEndShape}
    };
    return signatures;
}

Acoustics::Acoustics(Signatures references) : references(references) {
    size_t longest = 1;
    for (const auto& reference : references) longest = std::max(longest, reference.pattern.size());
    // Duplicate the ring so a comparison always sees a contiguous interval.
    for (auto& phase : phases) phase.history.resize(2 * longest);
}

Observation Acoustics::analyse(const Spectrum& slice) {
    auto& phase = phases[head / (window/2) % 2];
    const auto capacity = phase.history.size() / 2;
    phase.history[phase.next] = phase.history[capacity + phase.next] = slice;
    phase.next = (phase.next + 1) % capacity;
    phase.count = std::min(capacity, phase.count + 1);
    const auto end = phase.history.data() + capacity + phase.next;
    Observation result{head, slice.level, slice.width, {}};
    for (const auto& reference : references) {
        const auto length = reference.pattern.size();
        if (phase.count < length) continue;
        auto& score = result.correlation[static_cast<int>(reference.cue)];
        score = std::max(score, correlation(reference, end - length));
    }
    return result;
}

void Acoustics::feed(Audio samples, const Listener& observe) {
    while (!samples.empty()) {
        auto n = std::min(samples.size(), size_t(window - filled));
        std::copy_n(samples.data(), n, buffer.data()+filled);
        samples = samples.subspan(n);
        filled += int(n);
        head += Frame(n);
        if (filled != window) continue;
        observe(analyse(spectrum(buffer)));
        std::copy_n(buffer.data()+window/2, window/2, buffer.data());
        filled = window/2;
    }
}

} // namespace radio
