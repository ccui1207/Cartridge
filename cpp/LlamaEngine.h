#pragma once

#include "llama.h"
#include "MemoryBudget.h"

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <functional>
#include <list>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

// Cartridge native engine, bound to one resident base model.
//
// API provided by the pinned llama.cpp submodule:
//   load LoRA:     llama_adapter_lora_init / llama_adapter_lora_free
//   mount LoRA:    llama_set_adapters_lora          (batch API)
//   clear KV:      llama_memory_clear(llama_get_memory(ctx), true)
//   decode:        llama_process(..., LLAMA_PROCESS_TYPE_DECODE, batch_ext)
//   grammar:       llama_sampler_init_grammar
//   vision:        mtmd_init_from_file / mtmd_free / mtmd_tokenize
//                  mtmd_helper_bitmap_init_from_file / mtmd_helper_eval_chunks
//
// Threading: every public method except cancel() and nativeMemoryMb() takes
// the engine mutex. generateStream() drops the mutex while invoking the
// callback. The callback may call cancel(). It must not call generateStream()
// again. load/switch/release from the callback are safe and abort this run.

struct mtmd_context;

struct SamplingParams {
    float temperature = 0.8f;  // <= 0 -> greedy
    float top_p = 0.9f;        // (0, 1]
    int32_t top_k = 40;        // 0 -> disabled
    int32_t max_tokens = 512;  // >= 1, clamped to the free context

    bool operator==(const SamplingParams& other) const {
        return temperature == other.temperature && top_p == other.top_p &&
               top_k == other.top_k && max_tokens == other.max_tokens;
    }
    bool operator!=(const SamplingParams& other) const { return !(*this == other); }
};

struct ChatTurn {
    std::string role;
    std::string content;
};

enum class InferenceBackend {
    Cpu = 0,
    Vulkan = 1,
};

struct GpuDeviceInfo {
    bool available = false;
    std::string name;
    std::string memory;
};

struct RuntimeTelemetryInfo {
    uint64_t model_bytes = 0;
    float rss_mb = -1.0f;
    float anon_mb = -1.0f;
    float file_mb = -1.0f;
    float cache_budget_mb = 0.0f;
    float cache_used_mb = 0.0f;
    float cache_hit_rate = -1.0f;  // [0, 100], -1 if inactive
    float flash_mb_per_tok = -1.0f;
    int64_t ttft_ms = -1;
    float tokens_per_sec = 0.0f;
    int32_t thermal_status = 0;
    int64_t swap_delta_pages = 0;
    bool expert_cache_active = false;
    bool has_arm_i8mm = false;
    std::string backend_label;
    std::string load_mode;
};

class LlamaEngine {
public:
    using TokenCallback = std::function<bool(const std::string& piece)>;

    static constexpr size_t kLruCapacity = 3;
    static constexpr uint32_t kDefaultContextTokens = 2048;
    static constexpr uint32_t kBatchTokens = 512;
    // Whole-model offload. Kept as a named constant so small-memory phones can lower it later.
    static constexpr int32_t kVulkanGpuLayers = 99;

    static LlamaEngine& instance();

    // mmap the base GGUF and keep it resident. A second call with the same
    // path is a no-op. A different path frees the previous model first.
    void loadBaseModel(const std::string& path, bool paged = false);

    // Mount one LoRA without reloading the base model.
    // lora_path empty -> eject every adapter and run the base model.
    // grammar_path empty -> no GBNF constraint. The grammar root symbol is "root".
    // Returns the wall time of this call in milliseconds.
    // A grammar-only switch can retain a clean idle text prefix when the
    // effective LoRA path and scale are unchanged. Failure clears the cache.
    int64_t switchCartridge(const std::string& lora_path, float scale, const std::string& grammar_path);

    // Drop one cached adapter. If it is mounted, the context falls back to the
    // base model and the KV cache is cleared.
    void unloadLora(const std::string& lora_path);

    // Render turns with the base model's built-in chat template (GGUF
    // tokenizer.chat_template), ending with the assistant prefix.
    std::string applyChatTemplate(const std::vector<ChatTurn>& turns) const;

    // Optional vision projector. The base model must already be loaded.
    // A new base model or release() frees this context. Text mode is unchanged
    // while no projector is loaded. LoRA stays on the language context.
    void loadMmproj(const std::string& path);
    void unloadMmproj();
    bool hasMmproj() const;
    // Marker that mtmd_tokenize replaces with the image chunk.
    std::string mediaMarker() const;

    // Same-session text turns reuse the KV cache. The prompt is tokenized and only
    // the suffix after the common prefix is prefilled. The cache is cleared when
    // the session or weights change, the turn has an image, or
    // cancel() interrupted the previous run.
    // `on_token` receives UTF-8 pieces and returns false to stop.
    // `sampling` applies to this call; the sampler chain is rebuilt only when it changes.
    // A non-empty image_path requires a loaded mmproj. The prompt should contain
    // mediaMarker(); otherwise the marker is inserted at the start.
    // on_encoding_image runs once, before the image is decoded, with the mutex released.
    // session_id < 0 always prefills from scratch. system_prompt is the cartridge
    // prefix that a context-window trim must keep.
    void generateStream(
        const std::string& prompt,
        const SamplingParams& sampling,
        const TokenCallback& on_token,
        int64_t session_id,
        const std::string& system_prompt,
        const std::string& image_path = {},
        const std::function<void()>& on_encoding_image = {});

    // Rebuild llama_context with a new thread count. The mmap'd base model stays.
    // Choices are 2, 4, 6 and 8. A change during generation is applied when the
    // current run releases the engine lock.
    void setThreads(int32_t count);

    // Rebuild llama_context with a new context window. Keeps the base model mapped
    // and forces a fresh KV cache. Throws while a generation is running.
    void setContextTokens(int32_t tokens);
    int32_t threadCount() const;

    // CPU keeps n_gpu_layers at 0. Vulkan offloads kVulkanGpuLayers and is a no-op
    // until the next loadBaseModel. The preference itself is stored by Kotlin.
    void setInferenceBackend(InferenceBackend backend);
    InferenceBackend inferenceBackend() const;
    // Empty when this build has no Vulkan backend or the device has no GPU.
    // Integrated phone GPUs are reported as IGPU by ggml, so both types are checked.
    GpuDeviceInfo vulkanDevice();

    // Cooperative cancel. Safe to call from any thread, including the token callback.
    void cancel();

    // Free every LoRA and the grammar. The base model stays mapped.
    void releaseAll();

    // Free LoRAs, context, model and the llama backend.
    void release();

    // Dynamic memory pressure & thermal signals pushed from Android (zero root).
    void onTrimMemory(int32_t level);
    void updateThermalState(int32_t thermal_status, float battery_temp_c);
    void setExpertCacheEnabled(bool enabled);
    bool expertCacheEnabled() const;
    RuntimeTelemetryInfo runtimeTelemetry() const;

    // Lock-free; safe to poll from the UI thread during generation.
    int64_t lastSwitchMillis() const;
    int64_t lastTtftMillis() const;
    float tokensPerSecond() const;
    float nativeMemoryMb() const;

private:
    struct LoraSlot {
        std::string path;
        llama_adapter_lora* adapter = nullptr;
        float scale = 1.0f;
    };

    LlamaEngine() = default;
    ~LlamaEngine();
    LlamaEngine(const LlamaEngine&) = delete;
    LlamaEngine& operator=(const LlamaEngine&) = delete;

    static bool abortCallback(void* data);

    void releaseAllLocked();
    void releaseLocked();
    void freeContextLocked();
    void createContextLocked(int32_t threads);
    void rebuildContextLocked(int32_t threads);
    void mountCartridgeLocked(const std::string& lora_path, float scale, const std::string& grammar_path);
    void clearAdaptersLocked();
    void invalidateCacheLocked();
    void clearKvLocked();
    void prepareBackendLocked();
    void ensureVulkanRegisteredLocked();
    const char* backendLabelLocked() const;
    int32_t gpuLayersLocked() const;
    // Rewrite the KV tail so it matches tokenize(prompt + assistant + template closer).
    // Returns false only when the cache was cleared because the rewrite failed.
    bool sealAssistantTurnLocked(const std::string& prompt, const std::string& assistant);
    int32_t systemKeepLocked(const std::string& system, const std::vector<llama_token>& prompt) const;
    void evictOverflowLocked();
    void rebuildSamplerLocked();
    void decodeLocked(const llama_token* tokens, int32_t n_tokens, llama_pos pos0, bool is_decode_step = false);
    void tickBudgetLocked(bool force_trim_now, int64_t decode_tokens_delta);
    void updateCachedTelemetryLocked(const MemorySnapshot& snap);
    llama_pos prefillImageLocked(const std::string& prompt, const std::string& image_path);
    void freeVisionLocked();
    std::vector<llama_token> tokenizeLocked(const std::string& text) const;
    std::string pieceOfLocked(llama_token token) const;

    mutable std::mutex mu_;
    std::atomic<bool> cancel_{false};
    uint64_t epoch_ = 0;
    bool generating_ = false;
    bool backend_ready_ = false;
    bool vulkan_registered_ = false;
    InferenceBackend requested_backend_ = InferenceBackend::Cpu;
    InferenceBackend loaded_backend_ = InferenceBackend::Cpu;

    llama_model* model_ = nullptr;
    mtmd_context* vision_ = nullptr;
    llama_context* ctx_ = nullptr;
    llama_batch_ext* batch_ = nullptr;
    const llama_vocab* vocab_ = nullptr;
    llama_sampler* sampler_ = nullptr;

    std::string model_path_;
    std::string mmproj_path_;
    std::string mounted_path_;
    std::string grammar_;
    float mounted_scale_ = 0.0f;
    SamplingParams sampling_;

    std::list<LoraSlot> lru_;
    std::unordered_map<std::string, std::list<LoraSlot>::iterator> lru_index_;

    int32_t n_threads_ = 0;
    int32_t context_tokens_ = static_cast<int32_t>(kDefaultContextTokens);
    bool threads_explicit_ = false;
    bool threads_pending_ = false;
    bool cache_valid_ = false;
    int64_t active_session_id_ = -1;
    int32_t n_keep_ = 0;
    std::vector<llama_token> cached_tokens_;

    std::atomic<int64_t> last_switch_ms_{0};
    std::atomic<int64_t> last_ttft_ms_{-1};
    std::atomic<float> tokens_per_sec_{0.0f};
    std::atomic<bool> cache_dirty_{false};

    MemoryBudgetController budget_;
    std::atomic<bool> expert_cache_enabled_{true};
    std::atomic<int32_t> trim_level_{0};
    std::atomic<int32_t> thermal_status_{0};
    std::atomic<float> battery_temp_c_{-1.0f};
    std::atomic<uint64_t> model_file_bytes_{0};
    std::atomic<float> rss_mb_{-1.0f};
    std::atomic<float> anon_mb_{-1.0f};
    std::atomic<float> file_mb_{-1.0f};
    std::atomic<float> cache_budget_mb_{0.0f};
    std::atomic<float> cache_used_mb_{0.0f};
    std::atomic<float> cache_hit_rate_{-1.0f};
    std::atomic<float> flash_mb_per_tok_{-1.0f};
    std::atomic<int64_t> last_swap_delta_{0};
    std::atomic<bool> expert_cache_active_{false};
    std::string load_mode_label_ = "CPU";
    uint64_t decode_tokens_total_ = 0;
    uint64_t pending_decode_tokens_ = 0;
    uint64_t decode_io_bytes_total_ = 0;
    int64_t last_budget_tick_ms_ = 0;
};
