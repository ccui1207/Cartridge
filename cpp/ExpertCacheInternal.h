#pragma once

#include "ExpertCache.h"

#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

namespace cartridge_ec {

enum PlanKind : uint8_t {
    PLAN_NONE = 0,
    PLAN_POOL_HIT = 1,
    PLAN_PROMOTE = 2,
    PLAN_SCRATCH = 3,
    PLAN_STREAM = 4,
    PLAN_RAW = 5,
};

struct ExpertPlan {
    PlanKind kind = PLAN_NONE;
    char* dst_ptr = nullptr;
    const char* raw_ptr = nullptr;
};

struct TensorEntry {
    int tid = -1;
    int slab_id = -1;
    const char* raw_base = nullptr;
    int64_t n_experts = 0;
    size_t slice_bytes = 0;
    std::vector<int32_t> slot_of_exp;
    std::vector<uint32_t> hits_of_exp;
};

struct Slab {
    size_t slot_stride = 0;
    size_t total_model_bytes = 0;
    char* pool_mem = nullptr;
    size_t pool_bytes_reserved = 0;
    int32_t max_capacity = 0;
    int32_t effective_capacity = 0;
    int32_t used = 0;
    int32_t next_fresh = 0;
    std::vector<int32_t> free_slots;
    std::vector<int32_t> slot_tid;
    std::vector<int32_t> slot_exp;
    std::vector<int32_t> lru_prev;
    std::vector<int32_t> lru_next;
    int32_t lru_head = -1;
    int32_t lru_tail = -1;
    std::vector<uint8_t> slot_pinned;

    void lru_detach(int32_t s);
    void lru_push_front(int32_t s);
    void lru_touch(int32_t s);
    void reserve(int32_t max_cap, int32_t init_cap);
    void free_mem();
};

struct OwnedFile {
    std::string path;
    int fd = -1;
    const char* base = nullptr;
    size_t size = 0;
};

struct LoaderVma {
    uintptr_t start = 0;
    uintptr_t end = 0;
    size_t foff = 0;
    int owned_idx = -1;
};

struct RuntimeState {
    static constexpr int MAX_THREADS = 32;

    std::mutex config_mu;
    CartridgeEcConfig cfg = cartridge_ec_default_config();
    bool env_override_applied = false;
    bool env_has_fixed_pool = false;
    uint64_t env_fixed_pool_bytes = 0;

    std::atomic<int32_t> mode{CARTRIDGE_EC_MODE_DISABLED};
    std::atomic<int32_t> phase{CARTRIDGE_EC_PHASE_PREFILL};
    std::atomic<uint64_t> target_budget_bytes{0};
    std::atomic<bool> budget_dirty{false};
    uint64_t applied_budget_bytes = 0;
    uint64_t active_max_budget_bytes = 0;

    std::unordered_map<const void*, int> addr_to_tid;
    std::vector<TensorEntry> tensors;
    std::vector<Slab> slabs;
    bool pool_initialized = false;
    size_t max_slice_bytes = 0;
    size_t repacked_2d_bytes = 0;
    size_t registered_3d_bytes = 0;

    char* scratch_mem = nullptr;
    size_t scratch_bytes = 0;
    std::vector<char> l1_tile_buf[MAX_THREADS];
    std::vector<ExpertPlan> plan;
    std::vector<char> gemm_q8_packed;
    std::vector<float> gemm_tmp_out[MAX_THREADS];
    std::vector<float> gemm_gather_f32[MAX_THREADS];

    std::vector<OwnedFile> owned_files;
    std::vector<LoaderVma> loader_vmas;

    std::atomic<uint64_t> prefill_calls{0};
    std::atomic<uint64_t> prefill_hits{0};
    std::atomic<uint64_t> prefill_bytes_total{0};
    std::atomic<uint64_t> prefill_bytes_hit{0};
    std::atomic<uint64_t> decode_calls{0};
    std::atomic<uint64_t> decode_hits{0};
    std::atomic<uint64_t> decode_bytes_total{0};
    std::atomic<uint64_t> decode_bytes_hit{0};
    std::atomic<uint64_t> promotions{0};
    std::atomic<uint64_t> evictions{0};
    std::atomic<uint64_t> shrink_evictions{0};
    std::atomic<uint64_t> scratch_repacks{0};
    std::atomic<uint64_t> l1_stream_calls{0};
    std::atomic<uint64_t> raw_fallbacks{0};

    void apply_env_overrides_locked();
    void reset_stats();
    static size_t page_size();
    const char* resolve_raw_ptr(const void* data);
    int find_or_create_slab(size_t slice_bytes);
    void register_tensor(const void* tensor_data, size_t nbytes, int64_t n_experts, size_t slice_bytes, const void* raw_data);
    std::vector<int32_t> distribute_budget(uint64_t budget_bytes) const;
    void finalize_pool_once();
    void shrink_slab_to(Slab& sb, int32_t new_cap);
    void apply_pending_budget_locked();
    int32_t acquire_slot(int slab_id, int tid, int32_t exp, uint32_t cand_hits);
    void build_plan(const void* tensor_data, const int64_t* counts, int n_as);
    void reset_pool();
};

RuntimeState& state();

}  // namespace cartridge_ec
