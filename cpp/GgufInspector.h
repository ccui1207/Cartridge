#pragma once

#include <cstdint>
#include <string>

struct GgufModelSummary {
    bool valid = false;
    uint32_t shard_count = 0;
    uint64_t total_file_bytes = 0;
    std::string architecture;
    uint32_t expert_count = 0;
    uint32_t expert_used_count = 0;
    uint32_t expert_3d_tensors = 0;
    uint64_t expert_3d_bytes = 0;
    uint64_t non_expert_bytes = 0;
    bool has_k_quant_experts = false;
    bool all_experts_repack_supported = false;
    std::string expert_types_summary;
    std::string error;

    bool isMoe() const { return expert_count > 1 && expert_3d_tensors > 0; }

    bool eligibleForExpertCache(bool has_arm_i8mm) const {
        if (!valid || !isMoe() || !all_experts_repack_supported) {
            return false;
        }
        // K-quant repack kernels require ARM dotprod+i8mm (compiled in the dispatched i8mm TU).
        if (has_k_quant_experts && !has_arm_i8mm) {
            return false;
        }
        return true;
    }
};

// Reads GGUF headers and tensor directories only (never loads tensor payload bytes).
// Handles split shards matching "*-00001-of-0000N.gguf".
GgufModelSummary inspectGgufModel(const std::string& path);
