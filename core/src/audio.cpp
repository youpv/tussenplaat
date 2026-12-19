#define MINIMP3_ONLY_MP3
#define MINIMP3_IMPLEMENTATION
#include "audio.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>

namespace radio {

Audio earlierAudio(Audio history, Audio primary) {
    // Both NPO MP3 encoders use the same 48 kHz clock and 1,152-sample frames.
    // Bypass the reservoir warm-up at the beginning of each connection.
    constexpr size_t length = 2*rate, step = 1152, skip = rate/2;
    if (primary.size() < length || history.size() < length) return {};
    float best = 0, second = 0;
    size_t position = 0;
    for (size_t lag = 0; lag + length <= history.size(); lag += step) {
        double xx = 0, yy = 0, xy = 0;
        for (size_t i = skip; i < length; i += 24) {
            double x = primary[i].left + primary[i].right;
            double y = history[lag+i].left + history[lag+i].right;
            xx += x*x;
            yy += y*y;
            xy += x*y;
        }
        if (xx < 1e6 || yy < 1e6) continue;
        const float score = float(xy/std::sqrt(xx*yy));
        if (score > best) {
            second = best;
            best = score;
            position = lag;
        } else second = std::max(second, score);
    }
    // Paired live bursts scored 0.990 and 0.991. A repeated instrumental
    // loop in unrelated parts of a song still reached 0.893.
    if (best < .94f || best - second < .02f) return {};
    // Keep the 0.5 s speech ticks and 10 ms fingerprint grid on the original clock.
    return history.first(position).subspan(position % (rate/2));
}

Samples Mp3::decode(Bytes data, bool eof, const Packet& onPacket) {
    if (!data.empty()) pending.insert(pending.end(), data.begin(), data.end());
    // Keep an ID3v1 footer from hiding the last complete frame from the sync check.
    if (eof && pending.size() >= 128 && !std::memcmp(pending.data() + pending.size() - 128, "TAG", 3))
        pending.resize(pending.size() - 128);
    Samples result;
    size_t pos = 0;
    std::array<int16_t, MINIMP3_MAX_SAMPLES_PER_FRAME> pcm;
    while (pending.size() - pos >= (eof ? 4u : 4096u)) {
        const int available = static_cast<int>(std::min<size_t>(16384, pending.size() - pos));
        mp3dec_frame_info_t info{};
        int count = mp3dec_decode_frame(&decoder, pending.data() + pos, available, pcm.data(), &info);
        if (!info.frame_bytes) break;
        // An unsynchronised read can end halfway through the first valid frame.
        if (!count && !info.hz && !eof && info.frame_bytes == available) {
            pos += available - 2048;
            continue;
        }
        pos += info.frame_bytes;
        if (info.layer != 3 || (info.channels != 1 && info.channels != 2)
            || info.hz < 8000 || info.hz > rate) continue;
        // A live join often starts with a frame referencing a previous bit reservoir.
        // Keep its duration so ICY byte offsets and the sample clock stay aligned.
        if (!count) {
            count = info.hz >= 32000 ? 1152 : 576;
            pcm.fill(0);
        }
        const auto initialPhase = phase;
        const auto before = result.size();
        for (int i = 0; i < count; ++i) {
            const Stereo sample{pcm[i * info.channels], pcm[(i + 1) * info.channels - 1]};
            if (info.hz == rate) {
                result.push_back(sample);
                continue;
            }
            // Carry the fractional source position across MP3 and network boundaries.
            while (phase < rate) {
                const float f = float(phase) / rate;
                result.push_back({
                    static_cast<int16_t>(previous.left + (sample.left - previous.left) * f),
                    static_cast<int16_t>(previous.right + (sample.right - previous.right) * f)
                });
                phase += info.hz;
            }
            phase -= rate;
            previous = sample;
        }
        if (onPacket) {
            const auto length = info.frame_bytes - info.frame_offset;
            onPacket({pending.data() + pos - length, static_cast<size_t>(length)},
                     initialPhase, static_cast<int>(result.size() - before));
        }
    }
    pending.erase(pending.begin(), pending.begin() + pos);
    return result;
}

// Icecast sent "Muziekcafé" with a single Latin-1 E9. Keep complete UTF-8
// sequences intact and promote single legacy bytes before matching the guide.
static std::string icyTitle(std::string_view text) {
    std::string out;
    for (size_t i = 0; i < text.size();) {
        const auto c = static_cast<unsigned char>(text[i]);
        const size_t count = c < 0x80 ? 1 : c < 0xc2 || c > 0xf4 ? 0 : c < 0xe0 ? 2 : c < 0xf0 ? 3 : 4;
        bool valid = count && i + count <= text.size();
        for (size_t j = 1; valid && j < count; ++j) {
            const auto part = static_cast<unsigned char>(text[i + j]);
            valid = part >= 0x80 && part < 0xc0;
            if (j == 1 && ((c == 0xe0 && part < 0xa0) || (c == 0xed && part >= 0xa0) ||
                           (c == 0xf0 && part < 0x90) || (c == 0xf4 && part >= 0x90))) valid = false;
        }
        if (valid) {
            out.append(text.substr(i, count));
            i += count;
        } else {
            out.push_back(char(0xc0 | (c >> 6)));
            out.push_back(char(0x80 | (c & 63)));
            ++i;
        }
    }
    return out;
}

void Icy::feed(Bytes data, const std::function<void(Bytes)>& onAudio,
               const std::function<void(std::string)>& onTitle) {
    if (interval == 0) {
        onAudio(data);
        return;
    }
    while (!data.empty()) {
        if (remaining) {
            const size_t n = std::min(remaining, data.size());
            onAudio(data.first(n));
            data = data.subspan(n);
            remaining -= n;
        } else if (metadataBytes == 0) {
            metadataBytes = 16u * data.front();
            data = data.subspan(1);
            if (!metadataBytes) remaining = interval;
        } else {
            const size_t n = std::min(metadataBytes, data.size());
            metadata.append(reinterpret_cast<const char*>(data.data()), n);
            data = data.subspan(n);
            metadataBytes -= n;
            if (metadataBytes == 0) {
                constexpr std::string_view key = "StreamTitle='";
                const size_t begin = metadata.find(key);
                if (begin != std::string::npos) {
                    const size_t start = begin + key.size();
                    const size_t end = metadata.find("';", start);
                    if (end != std::string::npos) onTitle(icyTitle(std::string_view(metadata).substr(start, end - start)));
                }
                metadata.clear();
                remaining = interval;
            }
        }
    }
}

} // namespace radio
