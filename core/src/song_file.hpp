#pragma once

#include "audio.hpp"

#ifndef __wasm32__
#include <fstream>
#endif

namespace radio {

#ifdef __wasm32__
// The web worker owns the files. The decoder only asks for the next chunk.
extern "C" int readSong(const char* path, int offset, uint8_t* to, int capacity);
#endif

class SongFile {
public:
    enum class From { start, here, end };
    SongFile(const SongFile&) = delete;
    SongFile& operator=(const SongFile&) = delete;
#ifdef __wasm32__
    explicit SongFile(const std::string& path) : name(path) {}
    explicit operator bool() const { return !ended && position >= 0; }
    bool eof() const { return ended; }
    Bytes read(std::span<uint8_t> buffer) {
        int n = readSong(name.c_str(), position, buffer.data(), int(buffer.size()));
        if (n < 0 || size_t(n) > buffer.size()) {
            position = -1;
            return {};
        }
        position += n;
        ended = size_t(n) < buffer.size();
        return buffer.first(n);
    }
    int64_t tell() const { return position; }
    // Reading past the end is caught by the next read.
    bool seek(int offset, From origin) {
        if (origin == From::end) return false;
        const int64_t next = int64_t(origin == From::here ? position : 0) + offset;
        if (position < 0 || next < 0 || next > INT32_MAX) return false;
        position = int(next);
        ended = false;
        return true;
    }
private:
    std::string name;
    int position = 0;
    bool ended = false;
#else
    explicit SongFile(const std::string& path) : input(path, std::ios::binary) {}
    explicit operator bool() const { return bool(input); }
    bool eof() const { return input.eof(); }
    Bytes read(std::span<uint8_t> buffer) {
        input.read(reinterpret_cast<char*>(buffer.data()), buffer.size());
        return buffer.first(size_t(input.gcount()));
    }
    int64_t tell() { return input.tellg(); }
    bool seek(int offset, From origin) {
        input.clear();
        input.seekg(offset, origin == From::end ? std::ios::end : origin == From::here ? std::ios::cur : std::ios::beg);
        return bool(input);
    }
private:
    std::ifstream input;
#endif
};

} // namespace radio
