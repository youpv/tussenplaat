#pragma once

#include "audio.hpp"

#ifndef __wasm32__
#include <cstdio>
#include <unistd.h>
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
    // Paths that are not files, such as an Android document, are opened by the
    // app. The function returns a descriptor that belongs to the reader, or -1.
    using Opener = int (*)(const std::string& path);
    static inline Opener opener = nullptr;

    explicit SongFile(const std::string& path)
        : input(opener && path.starts_with("content:") ? fromDescriptor(opener(path)) : std::fopen(path.c_str(), "rb")) {}
    ~SongFile() { if (input) std::fclose(input); }
    explicit operator bool() const { return input && !std::ferror(input); }
    bool eof() const { return input && std::feof(input); }
    Bytes read(std::span<uint8_t> buffer) {
        return buffer.first(input ? std::fread(buffer.data(), 1, buffer.size(), input) : 0);
    }
    int64_t tell() const { return input ? std::ftell(input) : -1; }
    bool seek(int offset, From origin) {
        return input && !std::fseek(input, offset, origin == From::end ? SEEK_END : origin == From::here ? SEEK_CUR : SEEK_SET);
    }
private:
    static std::FILE* fromDescriptor(int descriptor) {
        if (descriptor < 0) return nullptr;
        auto* file = ::fdopen(descriptor, "rb");
        if (!file) ::close(descriptor);
        return file;
    }
    std::FILE* input;
#endif
};

} // namespace radio
