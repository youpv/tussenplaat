#pragma once

#include "audio.hpp"
#include <array>

namespace radio {

constexpr int window = rate / 50;
constexpr int bands = 24;
struct Spectrum {
    std::array<float, 2 * bands> shape;
    float level;
    float width;
};

Spectrum spectrum(std::span<const Stereo, window> audio);

} // namespace radio
