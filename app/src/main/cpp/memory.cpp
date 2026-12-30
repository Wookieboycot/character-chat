// The phone's memory manager can hold on to big blocks after they are freed, so that an unloaded model still takes up gigabytes.
// These two stand in for the engine's own functions (see --wrap in CMakeLists.txt) and get big blocks straight from the system.
#include "memory.h"
#include <map>
#include <mutex>
#include <sys/mman.h>
#ifdef __ANDROID__
#include <malloc.h>
#endif

extern "C" void * __real_ggml_aligned_malloc(size_t size);
extern "C" void __real_ggml_aligned_free(void * p, size_t size);

static constexpr size_t BIG = 1 << 20;
static std::mutex lock;
static std::map<void *, size_t> & blocks() { static auto * m = new std::map<void *, size_t>(); return *m; }

extern "C" void * __wrap_ggml_aligned_malloc(size_t size) {
    if (size < BIG) return __real_ggml_aligned_malloc(size);
    void * p = mmap(nullptr, size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (p == MAP_FAILED) return nullptr;
    std::lock_guard<std::mutex> l(lock);
    blocks()[p] = size;
    return p;
}

extern "C" void __wrap_ggml_aligned_free(void * p, size_t size) {
    {
        std::lock_guard<std::mutex> l(lock);
        auto b = blocks().find(p);
        if (b != blocks().end()) { munmap(p, b->second); blocks().erase(b); return; }
    }
    __real_ggml_aligned_free(p, size);
}

size_t big_memory() {
    std::lock_guard<std::mutex> l(lock);
    size_t n = 0;
    for (auto & b : blocks()) n += b.second;
    return n;
}

void give_back_memory() {
#ifdef __ANDROID__
    // Smaller blocks too. The first one needs Android 14.
    if (mallopt(-104 /* M_PURGE_ALL */, 0) == 0) mallopt(-101 /* M_PURGE */, 0);
#endif
}
