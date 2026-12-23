#include "ArmCpuFeatures.h"
#include "ExpertCache.h"
#include "LlamaEngine.h"
#include "MemoryBudget.h"

#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace {

uint64_t fnv1a64(const std::string& s) {
    uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : s) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    return h;
}

std::string readFile(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        std::cerr << "cannot open prompt file: " << path << "\n";
        std::exit(2);
    }
    std::ostringstream ss;
    ss << in.rdbuf();
    return ss.str();
}

void dropPageCache(const std::string& path) {
    auto dropOne = [](const std::string& p) {
        int fd = open(p.c_str(), O_RDONLY);
        if (fd >= 0) {
            struct stat st{};
            if (fstat(fd, &st) == 0 && st.st_size > 0) {
                posix_fadvise(fd, 0, st.st_size, POSIX_FADV_DONTNEED);
            }
            close(fd);
        }
    };
    dropOne(path);
    const std::string marker = "-00001-of-";
    const auto pos = path.find(marker);
    if (pos != std::string::npos && pos + marker.size() + 5 <= path.size()) {
        const int total = std::atoi(path.substr(pos + marker.size(), 5).c_str());
        for (int i = 2; i <= total; ++i) {
            char buf[32];
            std::snprintf(buf, sizeof(buf), "%05d-of-%05d.gguf", i, total);
            dropOne(path.substr(0, pos + 1) + buf);
        }
    }
}

void printProcMemTag(const char* tag, const MemorySnapshot& s, const CartridgeEcStats& ec) {
    std::printf(
        "MEM[%s] rss_mib=%.1f anon_mib=%.1f file_mib=%.1f avail_mib=%.1f "
        "ec_active=%d ec_budget_mib=%.1f ec_used_mib=%.1f ec_cap=%d/%d ec_shrink=%llu\n",
        tag,
        s.vm_rss_bytes / (1024.0 * 1024.0),
        s.rss_anon_bytes / (1024.0 * 1024.0),
        s.rss_file_bytes / (1024.0 * 1024.0),
        s.mem_available_bytes / (1024.0 * 1024.0),
        ec.active,
        ec.pool_budget_bytes / (1024.0 * 1024.0),
        ec.pool_active_bytes / (1024.0 * 1024.0),
        ec.slots_used,
        ec.slots_capacity,
        static_cast<unsigned long long>(ec.shrink_evictions));
    std::fflush(stdout);
}

std::string sanitize(const std::string& s, size_t max_len = 80) {
    std::string out;
    out.reserve(std::min(s.size(), max_len));
    for (char c : s) {
        if (out.size() >= max_len) break;
        out.push_back((c == '\n' || c == '\r' || c == '\t') ? ' ' : c);
    }
    return out;
}

}  // namespace

int main(int argc, char** argv) {
    std::string model_path;
    std::string switch_model_path;
    std::string prompt_file;
    std::string prompt_text = "Explain how virtual memory paging allows a device to run a program larger than RAM in two concise sentences.";
    bool paged = true;
    bool ec_enabled = true;
    bool cold = false;
    bool kv_reuse = false;
    int max_tokens = 64;
    int repeats = 2;
    int threads = 4;
    int trim_req = -1;
    int trim_level = 0;

    for (int i = 1; i < argc; ++i) {
        const std::string arg = argv[i];
        auto next = [&]() -> const char* {
            if (i + 1 >= argc) {
                std::cerr << "missing value for " << arg << "\n";
                std::exit(2);
            }
            return argv[++i];
        };
        if (arg == "--model") model_path = next();
        else if (arg == "--switch-model") switch_model_path = next();
        else if (arg == "--prompt-file") prompt_file = next();
        else if (arg == "--prompt") prompt_text = next();
        else if (arg == "--paged") paged = std::atoi(next()) != 0;
        else if (arg == "--ec") ec_enabled = std::atoi(next()) != 0;
        else if (arg == "--cold") cold = true;
        else if (arg == "--kv-reuse") kv_reuse = true;
        else if (arg == "--max-tokens") max_tokens = std::atoi(next());
        else if (arg == "--repeat") repeats = std::atoi(next());
        else if (arg == "--threads") threads = std::atoi(next());
        else if (arg == "--trim-after") {
            const std::string spec = next();
            const auto colon = spec.find(':');
            if (colon != std::string::npos) {
                trim_req = std::atoi(spec.substr(0, colon).c_str());
                trim_level = std::atoi(spec.substr(colon + 1).c_str());
            }
        }
    }

    if (model_path.empty()) {
        std::cerr << "usage: verify_v060_device --model <gguf> [options]\n";
        return 2;
    }
    if (!prompt_file.empty()) {
        prompt_text = readFile(prompt_file);
    }
    if (cold) {
        dropPageCache(model_path);
    }

    auto& eng = LlamaEngine::instance();
    eng.setExpertCacheEnabled(ec_enabled);
    eng.setThreads(threads);
    eng.setContextTokens(2048);

    const auto load_t0 = std::chrono::steady_clock::now();
    eng.loadBaseModel(model_path, paged);
    const double load_ms = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - load_t0).count();

    const RuntimeTelemetryInfo tinfo = eng.runtimeTelemetry();
    CartridgeEcStats ec_init{};
    cartridge_ec_get_stats(&ec_init);
    std::printf(
        "LOAD model=%s load_ms=%.1f mode=%s backend=%s ec_active=%d has_i8mm=%d model_mib=%.2f "
        "reg_3d_mib=%.1f repack_2d_mib=%.1f slabs=%d cap=%d/%d budget_mib=%.1f threads=%d\n",
        model_path.c_str(),
        load_ms,
        tinfo.load_mode.c_str(),
        tinfo.backend_label.c_str(),
        ec_init.active,
        cartridge_has_arm_i8mm(),
        tinfo.model_bytes / (1024.0 * 1024.0),
        ec_init.reg_3d_bytes / (1024.0 * 1024.0),
        ec_init.repacked_2d_bytes / (1024.0 * 1024.0),
        ec_init.slabs,
        ec_init.slots_capacity,
        ec_init.slots_max_capacity,
        ec_init.pool_budget_bytes / (1024.0 * 1024.0),
        eng.threadCount());
    std::fflush(stdout);

    SamplingParams sampling;
    sampling.temperature = 0.0f;
    sampling.top_p = 1.0f;
    sampling.top_k = 1;
    sampling.max_tokens = max_tokens;

    for (int r = 1; r <= repeats; ++r) {
        cartridge_ec_reset_stats();
        const MemorySnapshot s_before = readSystemMemorySnapshot(0, 0, -1.0f);
        std::string output;
        int n_pieces = 0;
        const auto req_t0 = std::chrono::steady_clock::now();
        std::chrono::steady_clock::time_point first_tok_t;
        MemorySnapshot s_first{};
        bool got_first = false;

        eng.generateStream(
            prompt_text,
            sampling,
            [&](const std::string& piece) {
                if (!got_first) {
                    first_tok_t = std::chrono::steady_clock::now();
                    s_first = readSystemMemorySnapshot(0, 0, -1.0f);
                    got_first = true;
                }
                output += piece;
                ++n_pieces;
                return true;
            },
            kv_reuse ? 42 : -1,
            "");

        const auto req_t1 = std::chrono::steady_clock::now();
        const MemorySnapshot s_after = readSystemMemorySnapshot(0, 0, -1.0f);
        CartridgeEcStats ec{};
        cartridge_ec_get_stats(&ec);

        const double ttft_ms = got_first
            ? std::chrono::duration<double, std::milli>(first_tok_t - req_t0).count()
            : -1.0;
        const double dec_ms = (got_first && n_pieces > 1)
            ? std::chrono::duration<double, std::milli>(req_t1 - first_tok_t).count()
            : 0.0;
        const double dec_tps = (dec_ms > 0.0) ? ((n_pieces - 1) / (dec_ms / 1000.0)) : 0.0;
        const uint64_t dec_io = (s_after.io_readable && s_first.io_readable && s_after.io_read_bytes >= s_first.io_read_bytes)
            ? (s_after.io_read_bytes - s_first.io_read_bytes)
            : 0;
        const uint64_t dec_maj = s_after.pgmajfault >= s_first.pgmajfault ? (s_after.pgmajfault - s_first.pgmajfault) : 0;
        const uint64_t dec_swap = (s_after.pswpin_pages >= s_first.pswpin_pages ? s_after.pswpin_pages - s_first.pswpin_pages : 0) +
            (s_after.pswpout_pages >= s_first.pswpout_pages ? s_after.pswpout_pages - s_first.pswpout_pages : 0);
        const uint64_t pre_io = (s_first.io_readable && s_before.io_readable && s_first.io_read_bytes >= s_before.io_read_bytes)
            ? (s_first.io_read_bytes - s_before.io_read_bytes)
            : 0;
        const double dec_mb_tok = n_pieces > 1 ? (dec_io / (1024.0 * 1024.0)) / (n_pieces - 1) : 0.0;
        const double hit_pct = ec.decode_calls ? (100.0 * ec.decode_hits / ec.decode_calls) : 0.0;
        const double bhit_pct = ec.decode_bytes_total ? (100.0 * ec.decode_bytes_hit / ec.decode_bytes_total) : 0.0;

        std::printf(
            "REQ[%d] n_pieces=%d ttft_ms=%.1f dec_ms=%.1f dec_tps=%.2f "
            "pre_io_mib=%.1f dec_io_mib=%.1f dec_mb_tok=%.2f dec_maj=%llu dec_swap=%llu "
            "rss_mib=%.1f anon_mib=%.1f file_mib=%.1f avail_mib=%.1f "
            "pre_calls=%llu dec_calls=%llu dec_hit=%.1f%% dec_bhit=%.1f%% "
            "promote=%llu evict=%llu shrink=%llu ec_used=%d/%d ec_budget_mib=%.1f "
            "hash=%016llx sample=\"%s\"\n",
            r,
            n_pieces,
            ttft_ms,
            dec_ms,
            dec_tps,
            pre_io / (1024.0 * 1024.0),
            dec_io / (1024.0 * 1024.0),
            dec_mb_tok,
            static_cast<unsigned long long>(dec_maj),
            static_cast<unsigned long long>(dec_swap),
            s_after.vm_rss_bytes / (1024.0 * 1024.0),
            s_after.rss_anon_bytes / (1024.0 * 1024.0),
            s_after.rss_file_bytes / (1024.0 * 1024.0),
            s_after.mem_available_bytes / (1024.0 * 1024.0),
            static_cast<unsigned long long>(ec.prefill_calls),
            static_cast<unsigned long long>(ec.decode_calls),
            hit_pct,
            bhit_pct,
            static_cast<unsigned long long>(ec.promotions),
            static_cast<unsigned long long>(ec.evictions),
            static_cast<unsigned long long>(ec.shrink_evictions),
            ec.slots_used,
            ec.slots_capacity,
            ec.pool_budget_bytes / (1024.0 * 1024.0),
            static_cast<unsigned long long>(fnv1a64(output)),
            sanitize(output).c_str());
        std::fflush(stdout);

        if (trim_req == r) {
            CartridgeEcStats ec_b{}, ec_a{};
            cartridge_ec_get_stats(&ec_b);
            printProcMemTag("before_trim", readSystemMemorySnapshot(0, 0, -1.0f), ec_b);
            eng.onTrimMemory(trim_level);
            cartridge_ec_get_stats(&ec_a);
            printProcMemTag("after_trim", readSystemMemorySnapshot(trim_level, 0, -1.0f), ec_a);
            // Reset trim level to 0 only for optional recovery check if user runs more repeats.
            eng.onTrimMemory(0);
        }
    }

    if (!switch_model_path.empty()) {
        const auto sw0 = std::chrono::steady_clock::now();
        eng.loadBaseModel(switch_model_path, true);
        const double sw_ms = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - sw0).count();
        CartridgeEcStats ec_sw{};
        cartridge_ec_get_stats(&ec_sw);
        const MemorySnapshot s_sw = readSystemMemorySnapshot(0, 0, -1.0f);
        std::printf(
            "SWITCH target=%s ms=%.1f ec_active=%d ec_budget_mib=%.1f rss_mib=%.1f anon_mib=%.1f\n",
            switch_model_path.c_str(),
            sw_ms,
            ec_sw.active,
            ec_sw.pool_budget_bytes / (1024.0 * 1024.0),
            s_sw.vm_rss_bytes / (1024.0 * 1024.0),
            s_sw.rss_anon_bytes / (1024.0 * 1024.0));
        std::fflush(stdout);
    }

    eng.release();
    const MemorySnapshot s_end = readSystemMemorySnapshot(0, 0, -1.0f);
    CartridgeEcStats ec_end{};
    cartridge_ec_get_stats(&ec_end);
    printProcMemTag("after_release", s_end, ec_end);
    return 0;
}
