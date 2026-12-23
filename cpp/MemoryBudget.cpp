#include "MemoryBudget.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>

namespace {

constexpr uint64_t kMiB = 1024ULL * 1024ULL;
constexpr uint64_t kGiB = 1024ULL * kMiB;

// Android ComponentCallbacks2 constants (duplicated to keep module host-testable).
constexpr int32_t kTrimRunningModerate = 5;
constexpr int32_t kTrimRunningLow = 10;
constexpr int32_t kTrimRunningCritical = 15;
constexpr int32_t kTrimUiHidden = 20;

// Android PowerManager.THERMAL_STATUS_* constants.
constexpr int32_t kThermalSevere = 3;
constexpr int32_t kThermalCritical = 4;

bool parseKbLine(const std::string& line, const char* prefix, uint64_t* out_bytes) {
    if (line.rfind(prefix, 0) != 0) {
        return false;
    }
    unsigned long long kb = 0;
    if (std::sscanf(line.c_str() + std::strlen(prefix), "%llu", &kb) == 1) {
        *out_bytes = static_cast<uint64_t>(kb) * 1024ULL;
        return true;
    }
    return false;
}

void readMeminfo(MemorySnapshot* snap) {
    std::ifstream in("/proc/meminfo");
    if (!in) {
        return;
    }
    std::string line;
    while (std::getline(in, line)) {
        if (parseKbLine(line, "MemTotal:", &snap->mem_total_bytes)) continue;
        if (parseKbLine(line, "MemAvailable:", &snap->mem_available_bytes)) continue;
        if (parseKbLine(line, "SwapTotal:", &snap->swap_total_bytes)) continue;
        if (parseKbLine(line, "SwapFree:", &snap->swap_free_bytes)) continue;
    }
}

void readSelfStatus(MemorySnapshot* snap) {
    std::ifstream in("/proc/self/status");
    if (!in) {
        return;
    }
    std::string line;
    while (std::getline(in, line)) {
        if (parseKbLine(line, "VmRSS:", &snap->vm_rss_bytes)) continue;
        if (parseKbLine(line, "RssAnon:", &snap->rss_anon_bytes)) continue;
        if (parseKbLine(line, "RssFile:", &snap->rss_file_bytes)) continue;
        if (parseKbLine(line, "VmSwap:", &snap->vm_swap_bytes)) continue;
    }
}

void readVmstat(MemorySnapshot* snap) {
    std::ifstream in("/proc/vmstat");
    if (!in) {
        return;
    }
    std::string key;
    unsigned long long val = 0;
    while (in >> key >> val) {
        if (key == "pswpin") snap->pswpin_pages = static_cast<uint64_t>(val);
        else if (key == "pswpout") snap->pswpout_pages = static_cast<uint64_t>(val);
        else if (key == "pgmajfault") snap->pgmajfault = static_cast<uint64_t>(val);
    }
}

void readSelfIo(MemorySnapshot* snap) {
    std::ifstream in("/proc/self/io");
    if (!in) {
        snap->io_readable = false;
        return;
    }
    std::string key;
    unsigned long long val = 0;
    while (in >> key >> val) {
        if (key == "read_bytes:") {
            snap->io_read_bytes = static_cast<uint64_t>(val);
            snap->io_readable = true;
            return;
        }
    }
}

void readPsi(MemorySnapshot* snap) {
    std::ifstream in("/proc/pressure/memory");
    if (!in) {
        return;
    }
    std::string line;
    while (std::getline(in, line)) {
        float avg10 = -1.0f;
        if (line.rfind("some ", 0) == 0) {
            if (std::sscanf(line.c_str(), "some avg10=%f", &avg10) == 1) {
                snap->psi_some_avg10 = avg10;
            }
        } else if (line.rfind("full ", 0) == 0) {
            if (std::sscanf(line.c_str(), "full avg10=%f", &avg10) == 1) {
                snap->psi_full_avg10 = avg10;
            }
        }
    }
}

uint64_t estimateKvAndComputeBytes(uint64_t context_tokens) {
    // Conservative working-set reserve for activations, KV cache, and thread buffers.
    const uint64_t ctx_extra = (context_tokens / 1024ULL) * 64ULL * kMiB;
    return 512ULL * kMiB + ctx_extra;
}

}  // namespace

MemorySnapshot readSystemMemorySnapshot(
    int32_t trim_level,
    int32_t thermal_status,
    float battery_temp_c) {
    MemorySnapshot snap;
    snap.trim_level = trim_level;
    snap.thermal_status = thermal_status;
    snap.battery_temp_c = battery_temp_c;
    readMeminfo(&snap);
    readSelfStatus(&snap);
    readVmstat(&snap);
    readSelfIo(&snap);
    readPsi(&snap);
    return snap;
}

MemoryBudgetController::MemoryBudgetController(MemoryBudgetConfig cfg) : cfg_(cfg) {}

void MemoryBudgetController::reset() {
    initialized_ = false;
    current_budget_bytes_ = 0;
    min_headroom_bytes_ = 0;
    max_budget_bytes_ = 0;
    last_risk_ = LoadRiskLevel::Low;
    last_sample_ms_ = 0;
    last_change_ms_ = 0;
    healthy_streak_ = 0;
    has_prev_counters_ = false;
    prev_pswpin_ = 0;
    prev_pswpout_ = 0;
    prev_vm_swap_bytes_ = 0;
    prev_pgmajfault_ = 0;
    prev_io_read_ = 0;
    last_swap_delta_pages_ = 0;
    last_vm_swap_delta_bytes_ = 0;
    last_majfault_delta_ = 0;
    last_io_delta_bytes_ = 0;
    last_io_readable_ = false;
}

uint64_t MemoryBudgetController::computeHeadroom(uint64_t mem_total) const {
    if (mem_total == 0) {
        return cfg_.min_headroom_floor_bytes;
    }
    const uint64_t frac = static_cast<uint64_t>(static_cast<double>(mem_total) * cfg_.headroom_fraction);
    return std::max(cfg_.min_headroom_floor_bytes, std::min(cfg_.max_headroom_cap_bytes, frac));
}

uint64_t MemoryBudgetController::alignTo64MiB(uint64_t bytes) {
    constexpr uint64_t kAlign = 64ULL * kMiB;
    return (bytes / kAlign) * kAlign;
}

LoadAssessment MemoryBudgetController::assessLoad(
    const GgufModelSummary& summary,
    const MemorySnapshot& snap,
    bool expert_cache_enabled,
    bool has_arm_i8mm,
    bool is_vulkan,
    uint64_t context_tokens) {
    reset();
    LoadAssessment res;
    res.min_headroom_bytes = computeHeadroom(snap.mem_total_bytes);

    const uint64_t model_bytes = summary.valid ? summary.total_file_bytes : 0;
    const uint64_t avail = snap.mem_available_bytes > 0
        ? snap.mem_available_bytes
        : (snap.mem_total_bytes / 2);

    if (is_vulkan) {
        res.risk = (snap.mem_total_bytes > 0 && model_bytes > avail)
            ? LoadRiskLevel::High
            : LoadRiskLevel::Low;
        res.reason = "vulkan_backend";
        last_risk_ = res.risk;
        return res;
    }

    const uint64_t paged_cutoff = snap.mem_total_bytes > 0
        ? std::min(snap.mem_total_bytes / 3ULL, 3ULL * kGiB)
        : 3ULL * kGiB;

    const bool ec_eligible = expert_cache_enabled && summary.eligibleForExpertCache(has_arm_i8mm);
    if (!ec_eligible) {
        // Dense models or unsupported MoE architectures/quants keep exact v0.5.2 behavior.
        res.use_expert_cache = false;
        res.use_paged_mmap = model_bytes >= paged_cutoff;
        if (model_bytes > snap.mem_total_bytes && snap.mem_total_bytes > 0) {
            res.risk = LoadRiskLevel::High;
        } else if (res.use_paged_mmap) {
            res.risk = LoadRiskLevel::Moderate;
        } else {
            res.risk = LoadRiskLevel::Low;
        }
        if (!expert_cache_enabled) res.reason = "expert_cache_disabled";
        else if (!summary.valid) res.reason = "gguf_inspect_failed";
        else if (!summary.isMoe()) res.reason = "dense_model";
        else if (!summary.all_experts_repack_supported) res.reason = "unsupported_expert_quant";
        else res.reason = "k_quant_requires_arm_i8mm";
        last_risk_ = res.risk;
        return res;
    }

    // Eligible MoE model: ALWAYS use paged mmap (FADV_NORMAL, no MAP_POPULATE/WILLNEED)
    // and selective PROT_NONE virtual reservation so eager full CPU_REPACK can never happen.
    res.use_expert_cache = true;
    res.use_paged_mmap = true;

    const uint64_t non_expert_reserve = summary.non_expert_bytes + estimateKvAndComputeBytes(context_tokens);
    const uint64_t total_required_base = res.min_headroom_bytes + non_expert_reserve;
    const uint64_t usable_for_pool = avail > total_required_base ? (avail - total_required_base) : 0;

    // Never reserve more than total 3D expert bytes, and keep OS file-cache room on cold start.
    const uint64_t hard_cap = std::min(summary.expert_3d_bytes, usable_for_pool);
    uint64_t initial = alignTo64MiB(static_cast<uint64_t>(
        static_cast<double>(hard_cap) * cfg_.initial_avail_fraction));

    if (snap.trim_level >= kTrimRunningCritical || snap.trim_level >= kTrimUiHidden ||
        avail < cfg_.hard_zero_avail_bytes || snap.thermal_status >= kThermalCritical) {
        initial = 0;
        res.risk = LoadRiskLevel::Critical;
        res.reason = "critical_pressure_zero_pool";
    } else if (snap.mem_total_bytes > 0 && model_bytes > snap.mem_total_bytes) {
        res.risk = LoadRiskLevel::High;
        res.reason = "over_ram_moe_dynamic_cache";
    } else if (model_bytes >= paged_cutoff) {
        res.risk = LoadRiskLevel::Moderate;
        res.reason = "large_moe_dynamic_cache";
    } else {
        res.risk = LoadRiskLevel::Low;
        res.reason = "moe_dynamic_cache";
    }

    // Allow dynamic ceiling to grow later if OS frees more RAM, up to expert size
    // and never beyond (MemTotal - min_headroom - non_expert_reserve).
    uint64_t dynamic_ceiling = summary.expert_3d_bytes;
    if (snap.mem_total_bytes > 0) {
        const uint64_t total_usable = snap.mem_total_bytes > total_required_base
            ? (snap.mem_total_bytes - total_required_base)
            : 0;
        dynamic_ceiling = std::min(dynamic_ceiling, alignTo64MiB(total_usable));
    }

    res.initial_budget_bytes = std::min(initial, dynamic_ceiling);
    res.max_budget_bytes = dynamic_ceiling;

    initialized_ = true;
    current_budget_bytes_ = res.initial_budget_bytes;
    min_headroom_bytes_ = res.min_headroom_bytes;
    max_budget_bytes_ = res.max_budget_bytes;
    last_risk_ = res.risk;
    return res;
}

BudgetDecision MemoryBudgetController::update(
    const MemorySnapshot& snap,
    uint64_t current_active_bytes,
    int64_t now_ms) {
    BudgetDecision decision;
    decision.new_budget_bytes = current_budget_bytes_;
    if (!initialized_) {
        return decision;
    }

    double elapsed_sec = 0.0;
    if (has_prev_counters_ && now_ms > last_sample_ms_) {
        elapsed_sec = static_cast<double>(now_ms - last_sample_ms_) / 1000.0;
        const uint64_t d_in = snap.pswpin_pages >= prev_pswpin_ ? (snap.pswpin_pages - prev_pswpin_) : 0;
        const uint64_t d_out = snap.pswpout_pages >= prev_pswpout_ ? (snap.pswpout_pages - prev_pswpout_) : 0;
        last_swap_delta_pages_ = d_in + d_out;
        last_vm_swap_delta_bytes_ = snap.vm_swap_bytes >= prev_vm_swap_bytes_
            ? (snap.vm_swap_bytes - prev_vm_swap_bytes_)
            : 0;
        last_majfault_delta_ = snap.pgmajfault >= prev_pgmajfault_ ? (snap.pgmajfault - prev_pgmajfault_) : 0;
        last_io_delta_bytes_ = (snap.io_readable && snap.io_read_bytes >= prev_io_read_)
            ? (snap.io_read_bytes - prev_io_read_)
            : 0;
        last_io_readable_ = snap.io_readable;
    } else {
        last_swap_delta_pages_ = 0;
        last_vm_swap_delta_bytes_ = 0;
        last_majfault_delta_ = 0;
        last_io_delta_bytes_ = 0;
        last_io_readable_ = snap.io_readable;
    }

    has_prev_counters_ = true;
    last_sample_ms_ = now_ms;
    prev_pswpin_ = snap.pswpin_pages;
    prev_pswpout_ = snap.pswpout_pages;
    prev_vm_swap_bytes_ = snap.vm_swap_bytes;
    prev_pgmajfault_ = snap.pgmajfault;
    prev_io_read_ = snap.io_read_bytes;

    const double swap_rate = elapsed_sec > 0.05 ? (static_cast<double>(last_swap_delta_pages_) / elapsed_sec) : 0.0;
    const double self_swap_rate_mb_s = elapsed_sec > 0.05
        ? (static_cast<double>(last_vm_swap_delta_bytes_) / (1024.0 * 1024.0 * elapsed_sec))
        : 0.0;
    const uint64_t avail = snap.mem_available_bytes;
    const bool psi_critical = snap.psi_full_avg10 >= 0.0f && snap.psi_full_avg10 >= cfg_.psi_full_critical_threshold;
    const bool psi_high = snap.psi_some_avg10 >= 0.0f && snap.psi_some_avg10 >= cfg_.psi_some_shrink_threshold;
    const bool thermal_critical = snap.thermal_status >= kThermalCritical ||
        (snap.battery_temp_c >= 0.0f && snap.battery_temp_c >= 45.0f);
    const bool thermal_severe = snap.thermal_status >= kThermalSevere ||
        (snap.battery_temp_c >= 0.0f && snap.battery_temp_c >= 42.0f);

    // 1. Immediate emergency fallback to zero-pool (bypasses cooldown).
    if (snap.trim_level >= kTrimRunningCritical || snap.trim_level >= kTrimUiHidden ||
        (avail > 0 && avail < cfg_.hard_zero_avail_bytes) || psi_critical) {
        healthy_streak_ = 0;
        if (current_budget_bytes_ != 0) {
            current_budget_bytes_ = 0;
            last_change_ms_ = now_ms;
            decision.changed = true;
            decision.new_budget_bytes = 0;
            decision.action = "emergency_zero";
        }
        return decision;
    }

    // 2. Low-memory or critical thermal: halve budget immediately (max 512 MiB).
    const uint64_t low_avail_line = (min_headroom_bytes_ * 7ULL) / 10ULL;
    if (snap.trim_level >= kTrimRunningLow || (avail > 0 && avail < low_avail_line) || thermal_critical) {
        healthy_streak_ = 0;
        const uint64_t target = alignTo64MiB(std::min<uint64_t>(current_budget_bytes_ / 2, 512 * kMiB));
        if (target < current_budget_bytes_) {
            current_budget_bytes_ = target;
            last_change_ms_ = now_ms;
            decision.changed = true;
            decision.new_budget_bytes = target;
            decision.action = "pressure_halve";
        }
        return decision;
    }

    // 3. Moderate pressure: only treat system-wide swap churn as pressure when our own
    // VmSwap is growing OR MemAvailable is near headroom (avoids panicking on unrelated
    // Android background zram activity while gigabytes of RAM remain free).
    const bool swap_pressure =
        self_swap_rate_mb_s >= 16.0 ||
        (swap_rate >= cfg_.swap_pressure_pages_per_sec &&
         (avail == 0 || avail < min_headroom_bytes_ + 512 * kMiB));
    const bool moderate_pressure =
        snap.trim_level >= kTrimRunningModerate ||
        (avail > 0 && avail < min_headroom_bytes_) ||
        swap_pressure ||
        psi_high;
    if (moderate_pressure) {
        healthy_streak_ = 0;
        if (now_ms - last_change_ms_ >= cfg_.shrink_cooldown_ms && current_budget_bytes_ > 0) {
            const uint64_t base = current_active_bytes > 0
                ? std::min(current_budget_bytes_, current_active_bytes)
                : current_budget_bytes_;
            const uint64_t step = std::max<uint64_t>(cfg_.shrink_step_bytes, current_budget_bytes_ / 4);
            const uint64_t target = base > step ? alignTo64MiB(base - step) : 0;
            if (target < current_budget_bytes_) {
                current_budget_bytes_ = target;
                last_change_ms_ = now_ms;
                decision.changed = true;
                decision.new_budget_bytes = target;
                decision.action = swap_pressure ? "shrink_swap" : "shrink_pressure";
            }
        }
        return decision;
    }

    // 4. Healthy hysteresis deadband: only grow when well above headroom and cool.
    const bool healthy_to_grow =
        snap.trim_level == 0 &&
        avail >= (min_headroom_bytes_ + cfg_.grow_deadband_bytes) &&
        self_swap_rate_mb_s < 4.0 &&
        (snap.psi_some_avg10 < 0.0f || snap.psi_some_avg10 < cfg_.psi_some_shrink_threshold * 0.5f) &&
        !thermal_severe;

    if (healthy_to_grow) {
        ++healthy_streak_;
        if (healthy_streak_ >= cfg_.healthy_samples_to_grow &&
            now_ms - last_change_ms_ >= cfg_.grow_cooldown_ms &&
            current_budget_bytes_ < max_budget_bytes_) {
            const uint64_t target = std::min(
                max_budget_bytes_,
                alignTo64MiB(current_budget_bytes_ + cfg_.grow_step_bytes));
            if (target > current_budget_bytes_) {
                current_budget_bytes_ = target;
                last_change_ms_ = now_ms;
                healthy_streak_ = 0;
                decision.changed = true;
                decision.new_budget_bytes = target;
                decision.action = "grow";
            }
        }
    } else {
        // Inside deadband: hold steady without oscillating.
        healthy_streak_ = 0;
    }

    return decision;
}
