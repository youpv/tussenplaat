#include "spectrum.hpp"

#include <algorithm>
#include <cmath>
#include <complex>
#include <numbers>

namespace radio {
namespace {

using Bin = std::complex<float>;
constexpr int n = 256;
constexpr int decimated = window / 4;

struct Basis {
    std::array<float, decimated> hann{};
    std::array<Bin, n / 2> roots{};
    std::array<int, n> reverse{};
    Basis() {
        for (int i = 0; i < decimated; ++i)
            hann[i] = .5f - .5f * std::cos(2.f * std::numbers::pi_v<float> * i / (decimated - 1));
        for (int i = 0; i < n/2; ++i)
            roots[i] = std::polar(1.f, -2.f * std::numbers::pi_v<float> * i / n);
        for (int i = 1; i < n; ++i) reverse[i] = (reverse[i/2] >> 1) + (i % 2) * (n/2);
    }
};

// One complex FFT contains the mono mix and stereo difference as two real transforms.
void transform(std::array<Bin, n>& data, const Basis& basis) {
    for (int half = 1; half < n; half *= 2) {
        const int stride = n / (2 * half);
        for (int base = 0; base < n; base += 2 * half) {
            for (int i = 0; i < half; ++i) {
                const auto a = data[base + i];
                const auto b = data[base + i + half] * basis.roots[i * stride];
                data[base + i] = a + b;
                data[base + i + half] = a - b;
            }
        }
    }
}

float dB(float power) { return 10.f * std::log10(1.e-10f + power); }

} // namespace

Spectrum spectrum(std::span<const Stereo, window> audio) {
    static const Basis basis;
    std::array<Bin, n> data{};
    float midPower = 0, sidePower = 0;
    for (int i = 0; i < decimated; ++i) {
        int left = 0, right = 0;
        for (int j = 0; j < 4; ++j) {
            auto frame = audio[4*i+j];
            left += frame.left;
            right += frame.right;
        }
        const float mid = (left + right) / 262144.f;
        const float side = (left - right) / 262144.f;
        midPower += mid * mid;
        sidePower += side * side;
        data[basis.reverse[i]] = Bin(mid, side) * basis.hann[i];
    }
    transform(data, basis);
    Spectrum result{};
    result.level = dB(midPower / decimated);
    result.width = std::clamp(dB(sidePower / decimated) - result.level, -48.f, 8.f);
    // 46.875 Hz per bin. Keep separate low notes and combine wider bands at high frequencies.
    constexpr int edges[bands+1] = {1,2,3,4,5,6,7,9,11,13,16,19,22,25,28,31,35,40,45,52,61,72,84,101,128};
    for (int band = 0; band < bands; ++band) {
        float mid = 0, side = 0;
        for (int i = edges[band]; i < edges[band+1]; ++i) {
            const Bin mirror = std::conj(data[n-i]);
            mid += std::norm(data[i] + mirror);
            side += std::norm(data[i] - mirror);
        }
        result.shape[band] = dB(mid);
        result.shape[band+bands] = dB(side);
    }
    for (int channel = 0; channel < 2; ++channel) {
        float* values = result.shape.data() + channel * bands;
        float average = 0;
        for (int j = 0; j < bands; ++j) average += values[j];
        average /= bands;
        float sum = 0;
        for (int j = 0; j < bands; ++j) {
            values[j] -= average;
            sum += values[j] * values[j];
        }
        const float gain = (channel ? .7f : 1.f) / std::sqrt(sum + 1.e-6f);
        for (int j = 0; j < bands; ++j) values[j] *= gain;
    }
    return result;
}

} // namespace radio
