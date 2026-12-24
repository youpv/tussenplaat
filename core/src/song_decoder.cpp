#include "song_decoder.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <numeric>

#if defined(__GNUC__)
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-function"
#endif
#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#define DR_FLAC_NO_OGG
#define DR_WAV_IMPLEMENTATION
#define DR_WAV_NO_STDIO
#ifdef __wasm32__
// compile.sh borrows the i386 headers. The instructions are not x86.
#define DR_FLAC_NO_SIMD
#undef __i386__
#endif
#include "../vendor/dr_libs/dr_flac.h"
#include "../vendor/dr_libs/dr_wav.h"
#if defined(__GNUC__)
#pragma GCC diagnostic pop
#endif

namespace radio {
namespace {

constexpr float pi = 3.14159265f;

int16_t sample(float v) {
    return static_cast<int16_t>(std::clamp(std::lround(v * 32768.f), -32768L, 32767L));
}

template<class Seek>
bool seek(SongFile& file, int offset, Seek origin, Seek current, Seek end) {
    return file.seek(offset, origin == end ? SongFile::From::end :
                             origin == current ? SongFile::From::here : SongFile::From::start);
}

} // namespace

Resampler::Resampler(int hz) : hz(hz) {
    const int common = std::gcd(hz, rate);
    phases = rate / common;
    step = hz / common;
    // Lower the cutoff along with the output rate for 88.2, 96 and 192 kHz.
    const float ratio = std::min(1.f, float(rate) / float(hz));
    const float cutoff = ratio * .96f;
    half = hz == rate ? 0 : int(std::ceil(24 / ratio));
    first = 1 - half;
    if (!half) return;
    pending.resize(size_t(2 * (half - 1)));
    table.resize(size_t(phases) * 2 * half);
    for (int p = 0; p < phases; ++p) {
        float* row = table.data() + size_t(p) * 2 * half;
        float sum = 0;
        for (int i = 0; i < 2 * half; ++i) {
            const float x = float(i + 1 - half) - float(p) / float(phases);
            const float w = x / float(half);
            const float window = std::abs(w) >= 1 ? 0 : .42f + .5f * std::cos(pi * w) + .08f * std::cos(2 * pi * w);
            const float angle = pi * cutoff * x;
            row[i] = window * (std::abs(angle) < 1e-5f ? 1.f : std::sin(angle) / angle);
            sum += row[i];
        }
        for (int i = 0; i < 2 * half; ++i) row[i] /= sum;
    }
}

void Resampler::feed(std::span<const float> stereo, Samples& out) {
    received += int64_t(stereo.size() / 2);
    if (!half) {
        for (size_t i = 0; i + 1 < stereo.size(); i += 2) out.push_back({sample(stereo[i]), sample(stereo[i + 1])});
        return;
    }
    pending.insert(pending.end(), stereo.begin(), stereo.end());
    produce(out, received - half);
}

void Resampler::finish(Samples& out) {
    if (!half) return;
    pending.resize(pending.size() + size_t(2 * half));
    produce(out, received);
}

// Every output sample whose source position lies before until.
void Resampler::produce(Samples& out, int64_t until) {
    int64_t at = produced * step / phases;
    while (at < until) {
        const auto phase = size_t(produced * step % phases);
        const float* row = table.data() + phase * 2 * half;
        const float* from = pending.data() + 2 * (at + 1 - half - first);
        float left = 0, right = 0;
        for (int i = 0; i < 2 * half; ++i) {
            left += row[i] * from[2 * i];
            right += row[i] * from[2 * i + 1];
        }
        out.push_back({sample(left), sample(right)});
        at = ++produced * step / phases;
    }
    const auto keep = at + 1 - half;
    if (keep > first) {
        const auto drop = std::min<int64_t>(2 * (keep - first), int64_t(pending.size()));
        pending.erase(pending.begin(), pending.begin() + drop);
        first += drop / 2;
    }
}

struct SongDecoder::Lossless {
    explicit Lossless(int hz, int channels) : resampler(hz), channels(channels) {}
    ~Lossless() {
        if (flac) drflac_close(flac);
        if (wavOpen) drwav_uninit(&wav);
    }
    drflac* flac = nullptr;
    drwav wav{};
    bool wavOpen = false;
    Resampler resampler;
    int channels;
    std::vector<float> raw, stereo;

    uint64_t read(uint64_t frames) {
        raw.resize(size_t(frames) * channels);
        return flac ? drflac_read_pcm_frames_f32(flac, frames, raw.data())
                    : drwav_read_pcm_frames_f32(&wav, frames, raw.data());
    }
};

SongDecoder::SongDecoder(const std::string& path) : input(path) {
    std::array<uint8_t, 12> magic{};
    const auto head = input.read(magic);
    const auto starts = [&](const char* text) { return head.size() == magic.size() && !std::memcmp(head.data(), text, 4); };
    const bool flac = starts("fLaC");
    const bool wav = (starts("RIFF") || starts("RF64")) && !std::memcmp(magic.data() + 8, "WAVE", 4);
    if (!input.seek(0, SongFile::From::start)) {
        ended = broken = true;
        return;
    }
    if (!flac && !wav) return;
    const auto usable = [](unsigned hz, unsigned channels) {
        return hz >= 8000 && hz <= 192000 && hz % 25 == 0 && channels >= 1 && channels <= 8;
    };
    if (flac) {
        auto* file = drflac_open(
            [](void* self, void* to, size_t n) {
                return static_cast<SongFile*>(self)->read({static_cast<uint8_t*>(to), n}).size();
            },
            [](void* self, int offset, drflac_seek_origin origin) -> drflac_bool32 {
                return seek(*static_cast<SongFile*>(self), offset, origin, DRFLAC_SEEK_CUR, DRFLAC_SEEK_END);
            },
            [](void* self, drflac_int64* cursor) -> drflac_bool32 {
                *cursor = static_cast<SongFile*>(self)->tell();
                return *cursor >= 0;
            }, &input, nullptr);
        if (file && usable(file->sampleRate, file->channels)) {
            lossless = std::make_unique<Lossless>(int(file->sampleRate), int(file->channels));
            lossless->flac = file;
        } else if (file) drflac_close(file);
    } else {
        drwav file{};
        const bool open = drwav_init(&file,
            [](void* self, void* to, size_t n) {
                return static_cast<SongFile*>(self)->read({static_cast<uint8_t*>(to), n}).size();
            },
            [](void* self, int offset, drwav_seek_origin origin) -> drwav_bool32 {
                return seek(*static_cast<SongFile*>(self), offset, origin, DRWAV_SEEK_CUR, DRWAV_SEEK_END);
            },
            [](void* self, drwav_int64* cursor) -> drwav_bool32 {
                *cursor = static_cast<SongFile*>(self)->tell();
                return *cursor >= 0;
            }, &input, nullptr);
        if (open && usable(file.sampleRate, file.channels)) {
            // Only the ADPCM reader keeps a pointer into the struct itself.
            // This one stays on the caller's SongFile, so it can be moved.
            lossless = std::make_unique<Lossless>(int(file.sampleRate), int(file.channels));
            lossless->wav = file;
            lossless->wavOpen = true;
        } else if (open) drwav_uninit(&file);
    }
    if (!lossless) ended = broken = true;
}

SongDecoder::~SongDecoder() = default;

Samples SongDecoder::next() {
    if (ended) return {};
    Samples out;
    if (!lossless) {
        std::array<uint8_t, 16384> bytes;
        if (!input) {
            ended = broken = true;
            return {};
        }
        const auto packet = input.read(bytes);
        out = mp3.decode(packet, input.eof());
        ended = input.eof();
        broken = !ended && !input;
        ended = ended || broken;
        return out;
    }
    constexpr uint64_t chunk = 4096;
    auto& song = *lossless;
    const auto count = song.read(chunk);
    song.stereo.resize(size_t(count) * 2);
    for (size_t i = 0; i < count; ++i) {
        const float* frame = song.raw.data() + i * song.channels;
        song.stereo[2 * i] = frame[0];
        song.stereo[2 * i + 1] = frame[song.channels > 1];
    }
    song.resampler.feed(song.stereo, out);
    if (count < chunk) {
        song.resampler.finish(out);
        ended = true;
    }
    return out;
}

} // namespace radio
