// Browser-only ABI for Clang and the libc++ headers already used by the app.
// One worker owns one memory. Recycle power-of-two blocks so memory usage
// depends on the largest buffered interval, not the hours spent listening.
#include <cstddef>
#include <cstdint>
#include <new>
#include <string>

extern "C" unsigned char __heap_base;

namespace {
struct alignas(16) Block {
    Block* next;
    unsigned order;
};
static Block* freeLists[29];
static uintptr_t nextPage;

void* allocate(size_t requested) {
    if (requested > (1u << 27)) return nullptr;
    const unsigned order = 32 - __builtin_clz(unsigned(requested + sizeof(Block) - 1));
    Block* block = freeLists[order];
    if (block) {
        freeLists[order] = block->next;
    } else {
        if (!nextPage) nextPage = (uintptr_t(&__heap_base) + 15) & ~uintptr_t(15);
        const size_t count = 1u << order;
        const size_t bytes = __builtin_wasm_memory_size(0) * 65536u;
        if (nextPage + count > bytes &&
            __builtin_wasm_memory_grow(0, (nextPage + count - bytes + 65535) / 65536) == size_t(-1))
            return nullptr;
        block = reinterpret_cast<Block*>(nextPage);
        nextPage += count;
        block->order = order;
    }
    return block + 1;
}
}

void* operator new(size_t n) {
    if (void* p = allocate(n)) return p;
    __builtin_trap();
}
void* operator new(size_t n, const std::nothrow_t&) noexcept { return allocate(n); }
void operator delete(void* p) noexcept {
    if (!p) return;
    Block* block = static_cast<Block*>(p) - 1;
    block->next = freeLists[block->order];
    freeLists[block->order] = block;
}
void operator delete(void* p, size_t) noexcept { ::operator delete(p); }

// The FLAC and WAV readers are written in C.
extern "C" void* malloc(size_t n) { return allocate(n); }
extern "C" void free(void* p) { ::operator delete(p); }
extern "C" void* realloc(void* p, size_t n) {
    if (!p) return allocate(n);
    const size_t held = (size_t(1) << (static_cast<Block*>(p) - 1)->order) - sizeof(Block);
    if (n <= held) return p;
    void* next = allocate(n);
    if (!next) return nullptr;
    __builtin_memcpy(next, p, held);
    ::operator delete(p);
    return next;
}

// There is no process shutdown phase. Closing the worker drops the entire module.
extern "C" int __cxa_atexit(void (*)(void*), void*, void*) { return 0; }
extern "C" size_t strlen(const char* p) {
    const char* end = p;
    while (*end) ++end;
    return size_t(end - p);
}
extern "C" int memcmp(const void* a, const void* b, size_t n) {
    const auto* x = static_cast<const uint8_t*>(a);
    const auto* y = static_cast<const uint8_t*>(b);
    for (size_t i = 0; i < n; ++i) if (x[i] != y[i]) return x[i] - y[i];
    return 0;
}
extern "C" void* memchr(const void* a, int c, size_t n) {
    const auto* p = static_cast<const uint8_t*>(a);
    for (size_t i = 0; i < n; ++i) if (p[i] == uint8_t(c)) return const_cast<uint8_t*>(p + i);
    return nullptr;
}

const std::nothrow_t std::nothrow{};
_LIBCPP_BEGIN_NAMESPACE_STD
template class basic_string<char>;
void __libcpp_verbose_abort(const char*, ...) { __builtin_trap(); }

// libc++ uses this for bucket counts in the handful of artist lookup tables.
size_t __next_prime(size_t n) {
    if (n <= 2) return n ? 2 : 0;
    for (n |= 1; ; n += 2) {
        size_t i = 3;
        while (i <= n / i && n % i) i += 2;
        if (i > n / i) return n;
    }
}
_LIBCPP_END_NAMESPACE_STD
