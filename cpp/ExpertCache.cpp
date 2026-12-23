#include "ExpertCacheInternal.h"
#include "ArmCpuFeatures.h"

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <limits>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <android/log.h>
#define EC_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "CartridgeEC", __VA_ARGS__)
#define EC_LOGW(...) __android_log_print(ANDROID_LOG_WARN, "CartridgeEC", __VA_ARGS__)
#else
#define EC_LOGI(...) do { std::fprintf(stderr, "CartridgeEC: " __VA_ARGS__); std::fprintf(stderr, "\n"); } while (0)
#define EC_LOGW(...) do { std::fprintf(stderr, "CartridgeEC WARN: " __VA_ARGS__); std::fprintf(stderr, "\n"); } while (0)
#endif

namespace cartridge_ec {

void Slab::lru_detach(int32_t s) {
    const int32_t p = lru_prev[s];
    const int32_t n = lru_next[s];
    if (p != -1) lru_next[p] = n; else lru_head = n;
    if (n != -1) lru_prev[n] = p; else lru_tail = p;
    lru_prev[s] = lru_next[s] = -1;
}

void Slab::lru_push_front(int32_t s) {
    lru_prev[s] = -1;
    lru_next[s] = lru_head;
    if (lru_head != -1) lru_prev[lru_head] = s; else lru_tail = s;
    lru_head = s;
}

void Slab::lru_touch(int32_t s) {
    if (s == lru_head) return;
    lru_detach(s);
    lru_push_front(s);
}

void Slab::reserve(int32_t max_cap, int32_t init_cap) {
    free_mem();
    max_capacity = std::max(0, max_cap);
    effective_capacity = std::max(0, std::min(init_cap, max_capacity));
    if (max_capacity > 0) {
        pool_bytes_reserved = static_cast<size_t>(max_capacity) * slot_stride;
        void* m = mmap(
            nullptr,
            pool_bytes_reserved,
            PROT_READ | PROT_WRITE,
            MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE,
            -1,
            0);
        if (m != MAP_FAILED) {
            pool_mem = static_cast<char*>(m);
            slot_tid.assign(static_cast<size_t>(max_capacity), -1);
            slot_exp.assign(static_cast<size_t>(max_capacity), -1);
            lru_prev.assign(static_cast<size_t>(max_capacity), -1);
            lru_next.assign(static_cast<size_t>(max_capacity), -1);
            slot_pinned.assign(static_cast<size_t>(max_capacity), 0);
        } else {
            EC_LOGW("slab mmap(%zu bytes) failed; degrading slab to zero slots", pool_bytes_reserved);
            pool_bytes_reserved = 0;
            max_capacity = 0;
            effective_capacity = 0;
        }
    }
}

void Slab::free_mem() {
    if (pool_mem && pool_mem != MAP_FAILED && pool_bytes_reserved > 0) {
        munmap(pool_mem, pool_bytes_reserved);
    }
    pool_mem = nullptr;
    pool_bytes_reserved = 0;
    max_capacity = 0;
    effective_capacity = 0;
    used = 0;
    next_fresh = 0;
    free_slots.clear();
    lru_head = lru_tail = -1;
    slot_tid.clear();
    slot_exp.clear();
    lru_prev.clear();
    lru_next.clear();
    slot_pinned.clear();
}

void RuntimeState::apply_env_overrides_locked() {
    if (env_override_applied) return;
    env_override_applied = true;
    if (const char* m = std::getenv("CARTRIDGE_EC_MODE")) {
        if (std::strcmp(m, "disabled") == 0) cfg.mode = CARTRIDGE_EC_MODE_DISABLED;
        else if (std::strcmp(m, "kleidiai_only") == 0) cfg.mode = CARTRIDGE_EC_MODE_KLEIDIAI_ONLY;
        else if (std::strcmp(m, "selective") == 0) cfg.mode = CARTRIDGE_EC_MODE_SELECTIVE;
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_MISS")) {
        cfg.use_raw_miss_diag = std::strcmp(v, "raw") == 0 ? 1 : 0;
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_GEMM")) {
        cfg.use_gemm = std::strcmp(v, "0") == 0 ? 0 : 1;
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_LFU")) {
        cfg.lfu_guard = std::strcmp(v, "0") == 0 ? 0 : 1;
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_PROMOTE_HITS")) {
        cfg.promote_hits = std::max(1, std::atoi(v));
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_FAST_KREPACK")) {
        cfg.fast_krepack = std::strcmp(v, "0") == 0 ? 0 : 1;
    }
    if (const char* v = std::getenv("CARTRIDGE_EC_POOL_MIB")) {
        env_has_fixed_pool = true;
        env_fixed_pool_bytes = static_cast<uint64_t>(std::strtoull(v, nullptr, 10)) * 1024ULL * 1024ULL;
    }
}

void RuntimeState::reset_stats() {
    prefill_calls.store(0, std::memory_order_relaxed);
    prefill_hits.store(0, std::memory_order_relaxed);
    prefill_bytes_total.store(0, std::memory_order_relaxed);
    prefill_bytes_hit.store(0, std::memory_order_relaxed);
    decode_calls.store(0, std::memory_order_relaxed);
    decode_hits.store(0, std::memory_order_relaxed);
    decode_bytes_total.store(0, std::memory_order_relaxed);
    decode_bytes_hit.store(0, std::memory_order_relaxed);
    promotions.store(0, std::memory_order_relaxed);
    evictions.store(0, std::memory_order_relaxed);
    shrink_evictions.store(0, std::memory_order_relaxed);
    scratch_repacks.store(0, std::memory_order_relaxed);
    l1_stream_calls.store(0, std::memory_order_relaxed);
    raw_fallbacks.store(0, std::memory_order_relaxed);
}

size_t RuntimeState::page_size() {
    static const size_t ps = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    return ps ? ps : 4096u;
}

const char* RuntimeState::resolve_raw_ptr(const void* data) {
    const uintptr_t addr = reinterpret_cast<uintptr_t>(data);
    for (const auto& v : loader_vmas) {
        if (addr >= v.start && addr < v.end) {
            return owned_files[v.owned_idx].base + v.foff + (addr - v.start);
        }
    }
    FILE* f = std::fopen("/proc/self/maps", "r");
    if (f) {
        char line[1024];
        while (std::fgets(line, sizeof(line), f)) {
            unsigned long long s = 0, e = 0, off = 0;
            char perms[8] = {};
            int path_pos = 0;
            if (std::sscanf(line, "%llx-%llx %7s %llx %*x:%*x %*d %n", &s, &e, perms, &off, &path_pos) >= 4) {
                if (addr >= static_cast<uintptr_t>(s) && addr < static_cast<uintptr_t>(e) && path_pos > 0) {
                    char* pstr = line + path_pos;
                    size_t len = std::strlen(pstr);
                    while (len > 0 && (pstr[len - 1] == '\n' || pstr[len - 1] == '\r')) pstr[--len] = '\0';
                    if (len > 0 && pstr[0] == '/') {
                        std::string spath(pstr, len);
                        int oidx = -1;
                        for (size_t i = 0; i < owned_files.size(); ++i) {
                            if (owned_files[i].path == spath) {
                                oidx = static_cast<int>(i);
                                break;
                            }
                        }
                        if (oidx < 0) {
                            int fd = open(spath.c_str(), O_RDONLY | O_CLOEXEC);
                            struct stat st{};
                            if (fd >= 0 && fstat(fd, &st) == 0 && st.st_size > 0) {
                                const size_t sz = static_cast<size_t>(st.st_size);
                                void* m = mmap(nullptr, sz, PROT_READ, MAP_PRIVATE, fd, 0);
                                if (m != MAP_FAILED) {
                                    oidx = static_cast<int>(owned_files.size());
                                    owned_files.push_back(OwnedFile{spath, fd, static_cast<const char*>(m), sz});
                                } else {
                                    close(fd);
                                }
                            } else if (fd >= 0) {
                                close(fd);
                            }
                        }
                        if (oidx >= 0) {
                            loader_vmas.push_back(LoaderVma{
                                static_cast<uintptr_t>(s),
                                static_cast<uintptr_t>(e),
                                static_cast<size_t>(off),
                                oidx,
                            });
                            std::fclose(f);
                            return owned_files[oidx].base + static_cast<size_t>(off) +
                                (addr - static_cast<uintptr_t>(s));
                        }
                    }
                    break;
                }
            }
        }
        std::fclose(f);
    }
    return static_cast<const char*>(data);
}

int RuntimeState::find_or_create_slab(size_t slice_bytes) {
    const size_t ps = page_size();
    const size_t stride = (slice_bytes + ps - 1u) & ~(ps - 1u);
    for (size_t i = 0; i < slabs.size(); ++i) {
        if (slabs[i].slot_stride == stride) return static_cast<int>(i);
    }
    Slab s;
    s.slot_stride = stride;
    slabs.push_back(std::move(s));
    return static_cast<int>(slabs.size() - 1);
}

void RuntimeState::register_tensor(
    const void* tensor_data,
    size_t nbytes,
    int64_t n_experts,
    size_t slice_bytes,
    const void* raw_data) {
    TensorEntry e;
    e.tid = static_cast<int>(tensors.size());
    e.raw_base = resolve_raw_ptr(raw_data);
    if (e.raw_base != static_cast<const char*>(raw_data)) {
        const size_t ps = page_size();
        const uintptr_t s = (reinterpret_cast<uintptr_t>(raw_data) + ps - 1u) & ~(ps - 1u);
        const uintptr_t end = (reinterpret_cast<uintptr_t>(raw_data) + nbytes) & ~(ps - 1u);
        if (end > s) {
            madvise(reinterpret_cast<void*>(s), end - s, MADV_DONTNEED);
        }
    }
    e.n_experts = n_experts;
    e.slice_bytes = slice_bytes;
    e.slab_id = find_or_create_slab(slice_bytes);
    slabs[e.slab_id].total_model_bytes += nbytes;
    registered_3d_bytes += nbytes;
    const size_t aligned64 = (slice_bytes + 63u) & ~size_t(63u);
    if (aligned64 > max_slice_bytes) max_slice_bytes = aligned64;
    e.slot_of_exp.assign(static_cast<size_t>(n_experts), -1);
    e.hits_of_exp.assign(static_cast<size_t>(n_experts), 0);
    addr_to_tid[tensor_data] = e.tid;
    tensors.push_back(std::move(e));
    pool_initialized = false;
}

std::vector<int32_t> RuntimeState::distribute_budget(uint64_t budget_bytes) const {
    std::vector<int32_t> caps(slabs.size(), 0);
    if (budget_bytes == 0 || registered_3d_bytes == 0 || slabs.empty()) {
        return caps;
    }
    uint64_t used_budget = 0;
    for (size_t i = 0; i < slabs.size(); ++i) {
        const double share = static_cast<double>(slabs[i].total_model_bytes) / static_cast<double>(registered_3d_bytes);
        const uint64_t sb = static_cast<uint64_t>(static_cast<double>(budget_bytes) * share);
        const int32_t max_useful = slabs[i].max_capacity > 0
            ? slabs[i].max_capacity
            : static_cast<int32_t>((slabs[i].total_model_bytes + slabs[i].slot_stride - 1) / slabs[i].slot_stride);
        const int32_t cap = std::min(max_useful, static_cast<int32_t>(sb / slabs[i].slot_stride));
        caps[i] = cap;
        used_budget += static_cast<uint64_t>(cap) * slabs[i].slot_stride;
    }
    bool progress = true;
    while (progress) {
        progress = false;
        for (size_t i = 0; i < slabs.size(); ++i) {
            const int32_t max_useful = slabs[i].max_capacity > 0
                ? slabs[i].max_capacity
                : static_cast<int32_t>((slabs[i].total_model_bytes + slabs[i].slot_stride - 1) / slabs[i].slot_stride);
            if (caps[i] < max_useful && used_budget + slabs[i].slot_stride <= budget_bytes) {
                ++caps[i];
                used_budget += slabs[i].slot_stride;
                progress = true;
            }
        }
    }
    return caps;
}

void RuntimeState::finalize_pool_once() {
    if (pool_initialized) return;
    pool_initialized = true;

    if (max_slice_bytes > scratch_bytes) {
        if (scratch_mem && scratch_mem != MAP_FAILED) munmap(scratch_mem, scratch_bytes);
        const size_t ps = page_size();
        scratch_bytes = (max_slice_bytes + ps - 1u) & ~(ps - 1u);
        void* m = mmap(nullptr, scratch_bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (m != MAP_FAILED) {
            scratch_mem = static_cast<char*>(m);
        } else {
            scratch_mem = nullptr;
            scratch_bytes = 0;
        }
    }

    uint64_t max_budget = active_max_budget_bytes;
    uint64_t init_budget = target_budget_bytes.load(std::memory_order_relaxed);
    if (max_budget == 0) max_budget = init_budget;
    if (max_budget > registered_3d_bytes) max_budget = registered_3d_bytes;
    if (init_budget > max_budget) init_budget = max_budget;

    const std::vector<int32_t> max_caps = distribute_budget(max_budget);
    const std::vector<int32_t> init_caps = distribute_budget(init_budget);

    int total_cap = 0;
    int total_max = 0;
    uint64_t total_reserved = 0;
    for (size_t i = 0; i < slabs.size(); ++i) {
        slabs[i].reserve(max_caps[i], init_caps[i]);
        total_cap += slabs[i].effective_capacity;
        total_max += slabs[i].max_capacity;
        total_reserved += slabs[i].pool_bytes_reserved;
    }
    applied_budget_bytes = init_budget;
    budget_dirty.store(false, std::memory_order_relaxed);

    EC_LOGI("pool init shards=%zu tensors_3d=%zu reg_3d=%.1fMiB repack_2d=%.1fMiB slabs=%zu cap=%d/%d virt=%.1fMiB i8mm=%d miss=%s",
            owned_files.size(), tensors.size(),
            registered_3d_bytes / (1024.0 * 1024.0),
            repacked_2d_bytes / (1024.0 * 1024.0),
            slabs.size(), total_cap, total_max,
            total_reserved / (1024.0 * 1024.0),
            cartridge_has_arm_i8mm(),
            cfg.use_raw_miss_diag ? "raw" : "stream");
}

void RuntimeState::shrink_slab_to(Slab& sb, int32_t new_cap) {
    new_cap = std::max(0, std::min(new_cap, sb.max_capacity));
    if (new_cap >= sb.effective_capacity) {
        sb.effective_capacity = new_cap;
        return;
    }
    sb.effective_capacity = new_cap;
    while (sb.used > new_cap) {
        int32_t victim = -1;
        uint32_t best_hits = std::numeric_limits<uint32_t>::max();
        for (int32_t s = sb.lru_tail; s != -1; s = sb.lru_prev[s]) {
            if (sb.slot_pinned[s]) continue;
            const int32_t vt = sb.slot_tid[s];
            const int32_t ve = sb.slot_exp[s];
            const uint32_t h = (vt >= 0 && ve >= 0) ? tensors[vt].hits_of_exp[ve] : 0;
            if (h < best_hits) {
                best_hits = h;
                victim = s;
                if (h == 0) break;
            }
        }
        if (victim == -1) break;
        sb.lru_detach(victim);
        const int32_t old_tid = sb.slot_tid[victim];
        const int32_t old_exp = sb.slot_exp[victim];
        if (old_tid >= 0 && old_exp >= 0) {
            tensors[old_tid].slot_of_exp[old_exp] = -1;
        }
        sb.slot_tid[victim] = -1;
        sb.slot_exp[victim] = -1;
        if (sb.pool_mem) {
            madvise(sb.pool_mem + static_cast<size_t>(victim) * sb.slot_stride, sb.slot_stride, MADV_DONTNEED);
        }
        sb.free_slots.push_back(victim);
        --sb.used;
        shrink_evictions.fetch_add(1, std::memory_order_relaxed);
    }
    if (new_cap == 0 && sb.used == 0 && sb.pool_mem && sb.pool_bytes_reserved > 0) {
        madvise(sb.pool_mem, sb.pool_bytes_reserved, MADV_DONTNEED);
    }
}

void RuntimeState::apply_pending_budget_locked() {
    if (!pool_initialized || !budget_dirty.exchange(false, std::memory_order_acq_rel)) {
        return;
    }
    uint64_t target = target_budget_bytes.load(std::memory_order_relaxed);
    if (target > active_max_budget_bytes && active_max_budget_bytes > 0) {
        target = active_max_budget_bytes;
    }
    const std::vector<int32_t> caps = distribute_budget(target);
    const uint64_t evicted_before = shrink_evictions.load(std::memory_order_relaxed);
    for (size_t i = 0; i < slabs.size(); ++i) {
        shrink_slab_to(slabs[i], caps[i]);
    }
    const uint64_t evicted_delta = shrink_evictions.load(std::memory_order_relaxed) - evicted_before;
    applied_budget_bytes = target;
    EC_LOGI("pool resize -> %.1f MiB (evicted=%llu)", target / (1024.0 * 1024.0),
            static_cast<unsigned long long>(evicted_delta));
}

int32_t RuntimeState::acquire_slot(int slab_id, int tid, int32_t exp, uint32_t cand_hits) {
    Slab& sb = slabs[slab_id];
    if (sb.effective_capacity <= 0 || !sb.pool_mem) return -1;
    int32_t s = -1;
    if (sb.used < sb.effective_capacity) {
        if (!sb.free_slots.empty()) {
            s = sb.free_slots.back();
            sb.free_slots.pop_back();
        } else if (sb.next_fresh < sb.max_capacity) {
            s = sb.next_fresh++;
        } else {
            return -1;
        }
        ++sb.used;
        sb.lru_push_front(s);
    } else {
        int32_t cand = sb.lru_tail;
        while (cand != -1 && sb.slot_pinned[cand]) {
            cand = sb.lru_prev[cand];
        }
        if (cand == -1) return -1;
        if (cfg.lfu_guard) {
            const int32_t vt = sb.slot_tid[cand];
            const int32_t ve = sb.slot_exp[cand];
            const uint32_t vhits = (vt >= 0 && ve >= 0) ? tensors[vt].hits_of_exp[ve] : 0;
            if (cand_hits <= vhits) {
                return -1;
            }
        }
        s = cand;
        const int32_t old_tid = sb.slot_tid[s];
        const int32_t old_exp = sb.slot_exp[s];
        if (old_tid >= 0 && old_exp >= 0) {
            tensors[old_tid].slot_of_exp[old_exp] = -1;
        }
        evictions.fetch_add(1, std::memory_order_relaxed);
        sb.lru_touch(s);
    }
    sb.slot_tid[s] = tid;
    sb.slot_exp[s] = exp;
    sb.slot_pinned[s] = 1;
    tensors[tid].slot_of_exp[exp] = s;
    return s;
}

void RuntimeState::build_plan(const void* tensor_data, const int64_t* counts, int n_as) {
    finalize_pool_once();
    apply_pending_budget_locked();
    auto it = addr_to_tid.find(tensor_data);
    if (it == addr_to_tid.end()) {
        return;
    }
    const int tid = it->second;
    TensorEntry& te = tensors[tid];
    Slab& sb = slabs[te.slab_id];
    if (static_cast<int>(plan.size()) < n_as) {
        plan.resize(static_cast<size_t>(n_as));
    }
    std::vector<int32_t> pinned_this_call;
    pinned_this_call.reserve(static_cast<size_t>(n_as));

    const bool is_decode_phase = (phase.load(std::memory_order_relaxed) == CARTRIDGE_EC_PHASE_DECODE);

    uint64_t p_calls = 0, p_hits = 0, p_bt = 0, p_bh = 0;
    uint64_t d_calls = 0, d_hits = 0, d_bt = 0, d_bh = 0;

    for (int cur_a = 0; cur_a < n_as; ++cur_a) {
        if (counts[cur_a] == 0) {
            plan[cur_a] = {PLAN_NONE, nullptr, nullptr};
            continue;
        }
        if (is_decode_phase) {
            ++d_calls;
            d_bt += te.slice_bytes;
        } else {
            ++p_calls;
            p_bt += te.slice_bytes;
        }
        const int32_t s = te.slot_of_exp[cur_a];
        if (s >= 0 && sb.pool_mem) {
            if (is_decode_phase) {
                ++te.hits_of_exp[cur_a];
                ++d_hits;
                d_bh += te.slice_bytes;
            } else {
                ++p_hits;
                p_bh += te.slice_bytes;
            }
            sb.lru_touch(s);
            sb.slot_pinned[s] = 1;
            pinned_this_call.push_back(s);
            plan[cur_a] = {PLAN_POOL_HIT, sb.pool_mem + static_cast<size_t>(s) * sb.slot_stride, nullptr};
        } else {
            plan[cur_a] = {PLAN_NONE, nullptr, te.raw_base + static_cast<size_t>(cur_a) * te.slice_bytes};
        }
    }

    uint64_t add_scratch = 0, add_stream = 0, add_raw = 0, add_promote = 0;
    for (int cur_a = 0; cur_a < n_as; ++cur_a) {
        const int64_t cne1 = counts[cur_a];
        if (cne1 == 0 || plan[cur_a].kind == PLAN_POOL_HIT) continue;

        const bool use_scratch = (!is_decode_phase) && scratch_mem &&
            ((cne1 >= cfg.scratch_min_rows) || (cfg.use_gemm && cne1 >= 4));
        if (use_scratch && !cfg.prefill_promote) {
            plan[cur_a].kind = PLAN_SCRATCH;
            plan[cur_a].dst_ptr = scratch_mem;
            ++add_scratch;
            continue;
        }
        if (is_decode_phase || cfg.prefill_promote) {
            const uint32_t h = ++te.hits_of_exp[cur_a];
            if (sb.effective_capacity > 0 && static_cast<int32_t>(h) >= cfg.promote_hits) {
                const int32_t s = acquire_slot(te.slab_id, tid, cur_a, h);
                if (s >= 0) {
                    pinned_this_call.push_back(s);
                    plan[cur_a].kind = PLAN_PROMOTE;
                    plan[cur_a].dst_ptr = sb.pool_mem + static_cast<size_t>(s) * sb.slot_stride;
                    ++add_promote;
                    continue;
                }
            }
        }
        if (use_scratch) {
            plan[cur_a].kind = PLAN_SCRATCH;
            plan[cur_a].dst_ptr = scratch_mem;
            ++add_scratch;
        } else if (!cfg.use_raw_miss_diag) {
            plan[cur_a].kind = PLAN_STREAM;
            ++add_stream;
        } else {
            plan[cur_a].kind = PLAN_RAW;
            ++add_raw;
        }
    }

    for (int32_t s : pinned_this_call) {
        sb.slot_pinned[s] = 0;
    }

    if (p_calls) {
        prefill_calls.fetch_add(p_calls, std::memory_order_relaxed);
        prefill_hits.fetch_add(p_hits, std::memory_order_relaxed);
        prefill_bytes_total.fetch_add(p_bt, std::memory_order_relaxed);
        prefill_bytes_hit.fetch_add(p_bh, std::memory_order_relaxed);
    }
    if (d_calls) {
        decode_calls.fetch_add(d_calls, std::memory_order_relaxed);
        decode_hits.fetch_add(d_hits, std::memory_order_relaxed);
        decode_bytes_total.fetch_add(d_bt, std::memory_order_relaxed);
        decode_bytes_hit.fetch_add(d_bh, std::memory_order_relaxed);
    }
    if (add_scratch) scratch_repacks.fetch_add(add_scratch, std::memory_order_relaxed);
    if (add_stream) l1_stream_calls.fetch_add(add_stream, std::memory_order_relaxed);
    if (add_raw) raw_fallbacks.fetch_add(add_raw, std::memory_order_relaxed);
    if (add_promote) promotions.fetch_add(add_promote, std::memory_order_relaxed);
}

void RuntimeState::reset_pool() {
    for (auto& sb : slabs) sb.free_mem();
    slabs.clear();
    pool_initialized = false;
    max_slice_bytes = 0;
    repacked_2d_bytes = 0;
    registered_3d_bytes = 0;
    applied_budget_bytes = 0;
    budget_dirty.store(false, std::memory_order_relaxed);
    if (scratch_mem && scratch_mem != MAP_FAILED && scratch_bytes > 0) {
        munmap(scratch_mem, scratch_bytes);
    }
    scratch_mem = nullptr;
    scratch_bytes = 0;
    for (auto& of : owned_files) {
        if (of.base && of.base != MAP_FAILED) munmap(const_cast<char*>(of.base), of.size);
        if (of.fd >= 0) close(of.fd);
    }
    owned_files.clear();
    loader_vmas.clear();
    addr_to_tid.clear();
    tensors.clear();
    plan.clear();
    gemm_q8_packed.clear();
    for (int i = 0; i < MAX_THREADS; ++i) {
        l1_tile_buf[i].clear();
        gemm_tmp_out[i].clear();
        gemm_gather_f32[i].clear();
    }
    reset_stats();
}

RuntimeState& state() {
    // Immortal heap singleton avoids static-destruction-order crashes between
    // libggml-cpu.so and libcartridge.so / host drivers during process teardown.
    static RuntimeState* s = new RuntimeState();
    return *s;
}

}  // namespace cartridge_ec

extern "C" {

CartridgeEcConfig cartridge_ec_default_config(void) {
    CartridgeEcConfig c{};
    c.mode = CARTRIDGE_EC_MODE_DISABLED;
    c.use_raw_miss_diag = 0;
    c.use_gemm = 1;
    c.lfu_guard = 1;
    c.promote_hits = 4;
    c.scratch_min_rows = 4;
    c.prefill_promote = 0;
    c.fast_krepack = 1;
    c.initial_budget_bytes = 0;
    c.max_budget_bytes = 0;
    return c;
}

void cartridge_ec_configure(const CartridgeEcConfig* cfg) {
    auto& st = cartridge_ec::state();
    std::lock_guard<std::mutex> lock(st.config_mu);
    st.cfg = cfg ? *cfg : cartridge_ec_default_config();
    st.env_override_applied = false;
    st.env_has_fixed_pool = false;
    st.env_fixed_pool_bytes = 0;
    st.apply_env_overrides_locked();

    uint64_t init_b = st.cfg.initial_budget_bytes;
    uint64_t max_b = st.cfg.max_budget_bytes;
    if (st.env_has_fixed_pool) {
        init_b = st.env_fixed_pool_bytes;
        max_b = st.env_fixed_pool_bytes;
    }
    st.mode.store(st.cfg.mode, std::memory_order_release);
    st.active_max_budget_bytes = max_b;
    st.target_budget_bytes.store(init_b, std::memory_order_release);
    st.budget_dirty.store(true, std::memory_order_release);
}

void cartridge_ec_reset(void) {
    auto& st = cartridge_ec::state();
    std::lock_guard<std::mutex> lock(st.config_mu);
    st.reset_pool();
}

void cartridge_ec_set_phase(int32_t phase) {
    cartridge_ec::state().phase.store(
        phase ? CARTRIDGE_EC_PHASE_DECODE : CARTRIDGE_EC_PHASE_PREFILL,
        std::memory_order_relaxed);
}

void cartridge_ec_set_budget_bytes(uint64_t budget_bytes) {
    auto& st = cartridge_ec::state();
    if (st.env_has_fixed_pool) {
        return;
    }
    const uint64_t clamped = st.active_max_budget_bytes > 0
        ? std::min(budget_bytes, st.active_max_budget_bytes)
        : budget_bytes;
    if (clamped == st.target_budget_bytes.load(std::memory_order_relaxed)) {
        return;
    }
    st.target_budget_bytes.store(clamped, std::memory_order_release);
    st.budget_dirty.store(true, std::memory_order_release);
}

void cartridge_ec_trim_now(uint64_t budget_bytes) {
    auto& st = cartridge_ec::state();
    cartridge_ec_set_budget_bytes(budget_bytes);
    st.apply_pending_budget_locked();
}

void cartridge_ec_reset_stats(void) {
    cartridge_ec::state().reset_stats();
}

void cartridge_ec_get_stats(CartridgeEcStats* out) {
    if (!out) return;
    auto& st = cartridge_ec::state();
    std::memset(out, 0, sizeof(*out));
    out->active = (st.mode.load(std::memory_order_relaxed) == CARTRIDGE_EC_MODE_SELECTIVE && !st.tensors.empty()) ? 1 : 0;
    out->has_arm_i8mm = cartridge_has_arm_i8mm();
    out->shards = static_cast<int32_t>(st.owned_files.size());
    out->slabs = static_cast<int32_t>(st.slabs.size());
    out->tensors_3d = static_cast<int32_t>(st.tensors.size());
    for (const auto& sb : st.slabs) {
        out->slots_capacity += sb.effective_capacity;
        out->slots_used += sb.used;
        out->slots_max_capacity += sb.max_capacity;
        out->pool_reserved_bytes += sb.pool_bytes_reserved;
        out->pool_active_bytes += static_cast<uint64_t>(sb.used) * sb.slot_stride;
    }
    out->reg_3d_bytes = st.registered_3d_bytes;
    out->repacked_2d_bytes = st.repacked_2d_bytes;
    out->pool_budget_bytes = st.applied_budget_bytes;
    out->prefill_calls = st.prefill_calls.load(std::memory_order_relaxed);
    out->prefill_hits = st.prefill_hits.load(std::memory_order_relaxed);
    out->prefill_bytes_total = st.prefill_bytes_total.load(std::memory_order_relaxed);
    out->prefill_bytes_hit = st.prefill_bytes_hit.load(std::memory_order_relaxed);
    out->decode_calls = st.decode_calls.load(std::memory_order_relaxed);
    out->decode_hits = st.decode_hits.load(std::memory_order_relaxed);
    out->decode_bytes_total = st.decode_bytes_total.load(std::memory_order_relaxed);
    out->decode_bytes_hit = st.decode_bytes_hit.load(std::memory_order_relaxed);
    out->promotions = st.promotions.load(std::memory_order_relaxed);
    out->evictions = st.evictions.load(std::memory_order_relaxed);
    out->shrink_evictions = st.shrink_evictions.load(std::memory_order_relaxed);
    out->scratch_repacks = st.scratch_repacks.load(std::memory_order_relaxed);
    out->l1_stream_calls = st.l1_stream_calls.load(std::memory_order_relaxed);
    out->raw_fallbacks = st.raw_fallbacks.load(std::memory_order_relaxed);
}

}  // extern "C"
