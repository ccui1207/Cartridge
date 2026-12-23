#pragma once

#include "GgufInspector.h"

#include <cstddef>
#include <cstdint>

enum class LoadRiskLevel : int32_t {
    Low = 0,
    Moderate = 1,
    High = 2,
    Critical = 3,
};

struct MemorySnapshot {
    uint64_t mem_total_bytes = 0;
    uint64_t mem_available_bytes = 0;
    uint64_t swap_total_bytes = 0;
    uint64_t swap_free_bytes = 0;

    uint64_t vm_rss_bytes = 0;
    uint64_t rss_anon_bytes = 0;
    uint64_t rss_file_bytes = 0;
    uint64_t vm_swap_bytes = 0;

    // Cumulative kernel counters from /proc/vmstat and /proc/self/io (0 if unreadable).
    uint64_t pswpin_pages = 0;
    uint64_t pswpout_pages = 0;
    uint64_t pgmajfault = 0;
    uint64_t io_read_bytes = 0;
    bool io_readable = false;

    // PSI from /proc/pressure/memory; -1 when denied/unavailable on Android.
    float psi_some_avg10 = -1.0f;
    float psi_full_avg10 = -1.0f;

    // OS signals pushed from Kotlin (zero root required).
    int32_t trim_level = 0;       // Android ComponentCallbacks2.TRIM_MEMORY_*
    int32_t thermal_status = 0;   // PowerManager.THERMAL_STATUS_* (0=none .. 6=shutdown)
    float battery_temp_c = -1.0f; // -1 if unknown
};

struct LoadAssessment {
    LoadRiskLevel risk = LoadRiskLevel::Low;
    bool use_expert_cache = false;
    bool use_paged_mmap = false;
    uint64_t initial_budget_bytes = 0;
    uint64_t min_headroom_bytes = 0;
    uint64_t max_budget_bytes = 0;
    const char* reason = "default";
};

struct BudgetDecision {
    bool changed = false;
    uint64_t new_budget_bytes = 0;
    const char* action = "hold";
};

struct MemoryBudgetConfig {
    uint64_t grow_step_bytes = 256ULL * 1024ULL * 1024ULL;
    uint64_t shrink_step_bytes = 512ULL * 1024ULL * 1024ULL;
    uint64_t min_headroom_floor_bytes = 1536ULL * 1024ULL * 1024ULL;
    uint64_t max_headroom_cap_bytes = 3072ULL * 1024ULL * 1024ULL;
    double headroom_fraction = 0.22;
    uint64_t grow_deadband_bytes = 768ULL * 1024ULL * 1024ULL;
    uint64_t hard_zero_avail_bytes = 1024ULL * 1024ULL * 1024ULL;
    double initial_avail_fraction = 0.55;
    double swap_pressure_pages_per_sec = 4096.0;  // ~16 MiB/s sustained swap activity
    float psi_some_shrink_threshold = 20.0f;
    float psi_full_critical_threshold = 15.0f;
    int64_t grow_cooldown_ms = 4000;
    int64_t shrink_cooldown_ms = 1000;
    int32_t healthy_samples_to_grow = 2;
};

// Zero-root Linux/Android memory snapshot reader. Best-effort on denied sysfs/proc files.
MemorySnapshot readSystemMemorySnapshot(
    int32_t trim_level,
    int32_t thermal_status,
    float battery_temp_c);

class MemoryBudgetController {
public:
    explicit MemoryBudgetController(MemoryBudgetConfig cfg = {});

    void reset();

    LoadAssessment assessLoad(
        const GgufModelSummary& summary,
        const MemorySnapshot& snap,
        bool expert_cache_enabled,
        bool has_arm_i8mm,
        bool is_vulkan,
        uint64_t context_tokens);

    // Evaluates current system pressure with hysteresis and returns a new target
    // expert-cache budget. Thread-safe via caller's synchronization or single controller thread.
    BudgetDecision update(const MemorySnapshot& snap, uint64_t current_active_bytes, int64_t now_ms);

    uint64_t currentBudgetBytes() const { return current_budget_bytes_; }
    uint64_t headroomBytes() const { return min_headroom_bytes_; }
    uint64_t maxBudgetBytes() const { return max_budget_bytes_; }
    uint64_t lastSwapDeltaPages() const { return last_swap_delta_pages_; }
    uint64_t lastMajFaultDelta() const { return last_majfault_delta_; }
    uint64_t lastIoReadDeltaBytes() const { return last_io_delta_bytes_; }
    bool lastIoReadable() const { return last_io_readable_; }
    LoadRiskLevel lastRisk() const { return last_risk_; }

private:
    uint64_t computeHeadroom(uint64_t mem_total) const;
    static uint64_t alignTo64MiB(uint64_t bytes);

    MemoryBudgetConfig cfg_;
    bool initialized_ = false;
    uint64_t current_budget_bytes_ = 0;
    uint64_t min_headroom_bytes_ = 0;
    uint64_t max_budget_bytes_ = 0;
    LoadRiskLevel last_risk_ = LoadRiskLevel::Low;

    int64_t last_sample_ms_ = 0;
    int64_t last_change_ms_ = 0;
    int32_t healthy_streak_ = 0;

    bool has_prev_counters_ = false;
    uint64_t prev_pswpin_ = 0;
    uint64_t prev_pswpout_ = 0;
    uint64_t prev_vm_swap_bytes_ = 0;
    uint64_t prev_pgmajfault_ = 0;
    uint64_t prev_io_read_ = 0;

    uint64_t last_swap_delta_pages_ = 0;
    uint64_t last_vm_swap_delta_bytes_ = 0;
    uint64_t last_majfault_delta_ = 0;
    uint64_t last_io_delta_bytes_ = 0;
    bool last_io_readable_ = false;
};
