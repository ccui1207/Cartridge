#include "PagedModel.h"

#include <fcntl.h>
#include <sys/mman.h>

namespace {
// llama_model_loader::init_mappings maps every shard on the calling thread.
// Concurrent loads, other shared libraries and later inference are unaffected.
thread_local bool paging = false;

struct PagedLoad {
    const bool previous = paging;
    PagedLoad() { paging = true; }
    ~PagedLoad() { paging = previous; }
};
}

extern "C" llama_model * cartridge_load_paged_model(const char * path, llama_model_params params) {
    PagedLoad scope;
    return llama_model_load_from_file(path, params);
}

extern "C" {
int __real_posix_fadvise(int, off_t, off_t, int);
void * __real_mmap(void *, size_t, int, int, int, off_t);
int __real_posix_madvise(void *, size_t, int);

__attribute__((visibility("hidden"))) int __wrap_posix_fadvise(int, off_t, off_t, int);
__attribute__((visibility("hidden"))) void * __wrap_mmap(void *, size_t, int, int, int, off_t);
__attribute__((visibility("hidden"))) int __wrap_posix_madvise(void *, size_t, int);

// Sparse expert reads do not follow the order of tensors in the GGUF.
int __wrap_posix_fadvise(int fd, off_t offset, off_t size, int advice) {
    if (paging && advice == POSIX_FADV_SEQUENTIAL) advice = POSIX_FADV_NORMAL;
    return __real_posix_fadvise(fd, offset, size, advice);
}

void * __wrap_mmap(void * addr, size_t size, int prot, int flags, int fd, off_t offset) {
    if (paging && fd >= 0 && prot == PROT_READ) flags &= ~MAP_POPULATE;
    return __real_mmap(addr, size, prot, flags, fd, offset);
}

int __wrap_posix_madvise(void * addr, size_t size, int advice) {
    if (paging && advice == POSIX_MADV_WILLNEED) return 0;
    return __real_posix_madvise(addr, size, advice);
}
}
