#include "GgufInspector.h"
#include "MemoryBudget.h"

#include <cassert>
#include <cstdio>
#include <iostream>
#include <string>

namespace {

constexpr uint64_t kMiB = 1024ULL * 1024ULL;
constexpr uint64_t kGiB = 1024ULL * kMiB;

void check(bool cond, const char* msg) {
    if (!cond) {
        std::cerr << "FAIL: " << msg << "\n";
        std::exit(1);
    }
}

void testMemoryBudgetPolicy() {
    GgufModelSummary moe30b;
    moe30b.valid = true;
    moe30b.shard_count = 1;
    moe30b.total_file_bytes = 18556685824ULL;
    moe30b.architecture = "qwen3moe";
    moe30b.expert_count = 128;
    moe30b.expert_used_count = 8;
    moe30b.expert_3d_tensors = 144;
    moe30b.expert_3d_bytes = 16740ULL * kMiB;
    moe30b.non_expert_bytes = 800ULL * kMiB;
    moe30b.has_k_quant_experts = true;
    moe30b.all_experts_repack_supported = true;

    MemorySnapshot snap;
    snap.mem_total_bytes = 11556ULL * kMiB;
    snap.mem_available_bytes = 8200ULL * kMiB;

    MemoryBudgetController ctrl;
    // 1. Without i8mm, K-quant MoE falls back cleanly to v0.5.2 PAGED_CPU.
    LoadAssessment no_i8mm = ctrl.assessLoad(moe30b, snap, true, false, false, 2048);
    check(!no_i8mm.use_expert_cache, "K-quant MoE must disable EC without i8mm");
    check(no_i8mm.use_paged_mmap, "Large MoE fallback must stay paged");

    // 2. With i8mm on Pixel 9 (11.28 GiB total, 8.2 GiB avail): never uses MemTotal, never exceeds avail - headroom.
    LoadAssessment a = ctrl.assessLoad(moe30b, snap, true, true, false, 2048);
    check(a.use_expert_cache && a.use_paged_mmap, "30B MoE should enable EC + paged mmap");
    check(a.risk == LoadRiskLevel::High, "30B > 11.28 GiB should report HIGH risk");
    check(a.initial_budget_bytes > 0 && a.initial_budget_bytes < 4ULL * kGiB,
          "Cold-start budget must leave OS page-cache room (< 4 GiB on 8.2 GiB avail)");
    check(a.min_headroom_bytes >= 1536ULL * kMiB, "Headroom floor must be >= 1.5 GiB");
    check(a.max_budget_bytes < snap.mem_total_bytes, "Dynamic ceiling must never use MemTotal directly");

    // 3. Hysteresis: first sample anchors counters; growth requires consecutive healthy samples + cooldown.
    BudgetDecision d0 = ctrl.update(snap, a.initial_budget_bytes, 1000);
    check(!d0.changed, "Anchor sample must hold");
    BudgetDecision d1 = ctrl.update(snap, a.initial_budget_bytes, 2500);
    check(!d1.changed, "Single healthy sample before cooldown must hold");
    BudgetDecision d2 = ctrl.update(snap, a.initial_budget_bytes, 5500);
    check(d2.changed && d2.new_budget_bytes > a.initial_budget_bytes, "Healthy streak + cooldown should grow");

    // 4. Deadband holds steady when avail sits between headroom and headroom + deadband.
    snap.mem_available_bytes = a.min_headroom_bytes + 256ULL * kMiB;
    BudgetDecision db1 = ctrl.update(snap, d2.new_budget_bytes, 11000);
    BudgetDecision db2 = ctrl.update(snap, d2.new_budget_bytes, 16000);
    check(!db1.changed && !db2.changed, "Deadband must prevent oscillation");

    // 5. Severe thermal blocks growth even with plenty of free RAM.
    snap.mem_available_bytes = 9000ULL * kMiB;
    snap.thermal_status = 3;
    BudgetDecision dt1 = ctrl.update(snap, d2.new_budget_bytes, 21000);
    BudgetDecision dt2 = ctrl.update(snap, d2.new_budget_bytes, 26000);
    check(!dt1.changed && !dt2.changed, "THERMAL_STATUS_SEVERE must inhibit growth");

    // 6. Swap churn shrinks budget when MemAvailable is near headroom (or process VmSwap grows).
    snap.thermal_status = 0;
    snap.mem_available_bytes = a.min_headroom_bytes + 128ULL * kMiB;
    snap.pswpin_pages = 8000;
    snap.pswpout_pages = 8000;
    BudgetDecision ds = ctrl.update(snap, d2.new_budget_bytes, 27500);
    check(ds.changed && ds.new_budget_bytes < d2.new_budget_bytes, "Swap pressure must shrink budget");

    // 7. TRIM_MEMORY_RUNNING_LOW halves to <= 512 MiB.
    snap.pswpin_pages = 8000;
    snap.pswpout_pages = 8000;
    snap.trim_level = 10;
    BudgetDecision dlow = ctrl.update(snap, ds.new_budget_bytes, 28000);
    check(dlow.changed && dlow.new_budget_bytes <= 512ULL * kMiB, "TRIM_LOW must cap at <= 512 MiB");

    // 8. TRIM_MEMORY_RUNNING_CRITICAL drops immediately to zero bypassing cooldown.
    snap.trim_level = 15;
    BudgetDecision dcrit = ctrl.update(snap, dlow.new_budget_bytes, 28100);
    check(dcrit.changed && dcrit.new_budget_bytes == 0, "TRIM_CRITICAL must drop immediately to 0");

    // 9. Dense model keeps v0.5.2 behavior.
    GgufModelSummary dense;
    dense.valid = true;
    dense.total_file_bytes = 1930ULL * kMiB;
    dense.architecture = "qwen2";
    LoadAssessment ad = ctrl.assessLoad(dense, snap, true, true, false, 2048);
    check(!ad.use_expert_cache && !ad.use_paged_mmap, "Small dense model must keep standard CPU mode");

    // 10. 8 GB phone emergency load starts at 0 pool when MemAvailable is critically low.
    MemorySnapshot tight8g;
    tight8g.mem_total_bytes = 7600ULL * kMiB;
    tight8g.mem_available_bytes = 800ULL * kMiB;
    LoadAssessment a8 = ctrl.assessLoad(moe30b, tight8g, true, true, false, 2048);
    check(a8.use_expert_cache && a8.initial_budget_bytes == 0 && a8.risk == LoadRiskLevel::Critical,
          "Critical low RAM must start in zero-pool mode");

    std::cout << "PASS: MemoryBudgetPolicy (10 checks)\n";
}

void testRealGgufModels(const std::string& root) {
    const std::string dense_path = root + "/.gradle/cartridge-tools/models/qwen2.5-3b-instruct-q4_k_m.gguf";
    const std::string olmoe_q4_0 = root + "/.gradle/moe-pilot/round7/olmoe-q4_0.gguf";
    const std::string olmoe_q4km = root + "/.gradle/moe-pilot/round8_5/olmoe-q4_k_m.gguf";
    const std::string olmoe_split1 = root + "/.gradle/moe-pilot/round8_5/split_q4km/olmoe-q4_k_m-00001-of-00002.gguf";
    const std::string qwen30b = root + "/.gradle/moe-pilot/round9/Qwen3-30B-A3B-Q4_K_M.gguf";

    auto d = inspectGgufModel(dense_path);
    std::cout << "dense: valid=" << d.valid << " arch=" << d.architecture << " moe=" << d.isMoe()
              << " bytes=" << d.total_file_bytes << "\n";
    check(d.valid && !d.isMoe() && !d.eligibleForExpertCache(true), "Qwen2.5-3B must be dense");

    auto o0 = inspectGgufModel(olmoe_q4_0);
    std::cout << "olmoe_q4_0: valid=" << o0.valid << " arch=" << o0.architecture << " exp=" << o0.expert_count
              << " types=" << o0.expert_types_summary << " 3d=" << o0.expert_3d_bytes << " non=" << o0.non_expert_bytes << "\n";
    check(o0.valid && o0.isMoe() && o0.expert_count == 64 && !o0.has_k_quant_experts && o0.eligibleForExpertCache(false),
          "OLMoE Q4_0 must be eligible even without i8mm");

    auto okm = inspectGgufModel(olmoe_q4km);
    std::cout << "olmoe_q4km: valid=" << okm.valid << " arch=" << okm.architecture << " exp=" << okm.expert_count
              << " types=" << okm.expert_types_summary << " 3d=" << okm.expert_3d_bytes << " non=" << okm.non_expert_bytes << "\n";
    check(okm.valid && okm.isMoe() && okm.has_k_quant_experts && !okm.eligibleForExpertCache(false) && okm.eligibleForExpertCache(true),
          "OLMoE Q4_K_M must require i8mm");

    auto osp = inspectGgufModel(olmoe_split1);
    std::cout << "olmoe_split: valid=" << osp.valid << " shards=" << osp.shard_count
              << " 3d=" << osp.expert_3d_bytes << " types=" << osp.expert_types_summary << "\n";
    check(osp.valid && osp.shard_count == 2 && osp.expert_3d_bytes == okm.expert_3d_bytes,
          "Split OLMoE Q4_K_M must aggregate both shards accurately");

    auto q30 = inspectGgufModel(qwen30b);
    std::cout << "qwen30b: valid=" << q30.valid << " arch=" << q30.architecture << " exp=" << q30.expert_count
              << " used=" << q30.expert_used_count << " t3d=" << q30.expert_3d_tensors
              << " types=" << q30.expert_types_summary << " 3d_mib=" << (q30.expert_3d_bytes / (1024.0 * 1024.0))
              << " non_mib=" << (q30.non_expert_bytes / (1024.0 * 1024.0)) << "\n";
    check(q30.valid && q30.isMoe() && q30.expert_count == 128 && q30.expert_3d_tensors == 144 &&
          q30.eligibleForExpertCache(true),
          "Qwen3-30B-A3B Q4_K_M must inspect cleanly and be eligible with i8mm");
    std::cout << "PASS: RealGgufModels (5 models)\n";
}

}  // namespace

int main(int argc, char** argv) {
    testMemoryBudgetPolicy();
    if (argc > 1) {
        testRealGgufModels(argv[1]);
    }
    return 0;
}
