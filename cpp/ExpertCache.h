#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

enum CartridgeEcMode {
    CARTRIDGE_EC_MODE_DISABLED = 0,
    CARTRIDGE_EC_MODE_SELECTIVE = 1,
    CARTRIDGE_EC_MODE_KLEIDIAI_ONLY = 2,
};

enum CartridgeEcPhase {
    CARTRIDGE_EC_PHASE_PREFILL = 0,
    CARTRIDGE_EC_PHASE_DECODE = 1,
};

typedef struct CartridgeEcConfig {
    int32_t mode;
    int32_t use_raw_miss_diag;    // 0 = L1-tile streaming (0-ULP cache-invariant), 1 = legacy raw diag
    int32_t use_gemm;             // 1 = enable batched GEMM for nr1 >= 4
    int32_t lfu_guard;            // 1 = scan-resistant LFU admission guard
    int32_t promote_hits;         // decode hits before promoting to hot pool (default 4)
    int32_t scratch_min_rows;     // prefill rows threshold for shared scratchpad (default 4)
    int32_t prefill_promote;      // 0 = prefill never pollutes decode hot pool
    int32_t fast_krepack;         // 1 = zero-staging uint64_t Q4_Kx8/Q6_Kx8 repacking
    uint64_t initial_budget_bytes;
    uint64_t max_budget_bytes;
} CartridgeEcConfig;

typedef struct CartridgeEcStats {
    int32_t active;
    int32_t has_arm_i8mm;
    int32_t shards;
    int32_t slabs;
    int32_t tensors_3d;
    int32_t slots_capacity;
    int32_t slots_used;
    int32_t slots_max_capacity;

    uint64_t reg_3d_bytes;
    uint64_t repacked_2d_bytes;
    uint64_t pool_budget_bytes;
    uint64_t pool_reserved_bytes;
    uint64_t pool_active_bytes;

    uint64_t prefill_calls;
    uint64_t prefill_hits;
    uint64_t prefill_bytes_total;
    uint64_t prefill_bytes_hit;

    uint64_t decode_calls;
    uint64_t decode_hits;
    uint64_t decode_bytes_total;
    uint64_t decode_bytes_hit;

    uint64_t promotions;
    uint64_t evictions;
    uint64_t shrink_evictions;
    uint64_t scratch_repacks;
    uint64_t l1_stream_calls;
    uint64_t raw_fallbacks;
} CartridgeEcStats;

__attribute__((visibility("default"))) CartridgeEcConfig cartridge_ec_default_config(void);
__attribute__((visibility("default"))) void cartridge_ec_configure(const CartridgeEcConfig * cfg);
__attribute__((visibility("default"))) void cartridge_ec_reset(void);
__attribute__((visibility("default"))) void cartridge_ec_set_phase(int32_t phase);
__attribute__((visibility("default"))) void cartridge_ec_set_budget_bytes(uint64_t budget_bytes);
// Caller must guarantee no forward_mul_mat_id call is executing concurrently.
__attribute__((visibility("default"))) void cartridge_ec_trim_now(uint64_t budget_bytes);
__attribute__((visibility("default"))) void cartridge_ec_reset_stats(void);
__attribute__((visibility("default"))) void cartridge_ec_get_stats(CartridgeEcStats * out);

#ifdef __cplusplus
}
#endif
