#include "LlamaEngine.h"
#include "ArmCpuFeatures.h"
#include "ExpertCache.h"
#include "GgufInspector.h"
#ifdef __ANDROID__
#include "PagedModel.h"
#endif

#include "ggml-backend.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#if CARTRIDGE_HAS_VULKAN
#include "ggml-vulkan.h"
#endif

#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <stdexcept>
#include <thread>
#include <utility>
#include <vector>

namespace {

constexpr const char* kGrammarRoot = "root";
constexpr size_t kMaxGrammarBytes = 1u << 20;

struct GenerationCancelled : std::exception {
    const char* what() const noexcept override { return "cancelled"; }
};

constexpr int32_t kContextReserve = 256;
constexpr int32_t kThreadChoices[] = {2, 4, 6, 8};

int32_t snapThreadCount(int32_t requested) {
    int32_t best = kThreadChoices[0];
    int32_t best_distance = requested > best ? requested - best : best - requested;
    for (int32_t choice : kThreadChoices) {
        const int32_t distance = requested > choice ? requested - choice : choice - requested;
        if (distance < best_distance) {
            best = choice;
            best_distance = distance;
        }
    }
    return best;
}

int32_t autoThreadCount() {
    const unsigned cores = std::thread::hardware_concurrency();
    const int32_t guess = cores == 0 ? 4 : std::min(6, std::max(2, static_cast<int32_t>(cores / 2)));
    return snapThreadCount(guess);
}

int32_t commonPrefixLength(const std::vector<llama_token>& cached, const std::vector<llama_token>& prompt) {
    const size_t limit = std::min(cached.size(), prompt.size());
    size_t index = 0;
    while (index < limit && cached[index] == prompt[index]) {
        ++index;
    }
    return static_cast<int32_t>(index);
}

// Text between the previous turn's end tag and the assistant header, so the
// next chat-template render starts with the same bytes this turn already decoded.
// ChatML yields "<|im_end|>\n". Llama 3 yields "<|eot_id|>".
std::string chatTurnCloser(const std::string& prompt) {
    const char* headers[] = {"<|im_start|>assistant", "<|start_header_id|>assistant"};
    size_t header = std::string::npos;
    for (const char* marker : headers) {
        const size_t found = prompt.rfind(marker);
        if (found != std::string::npos && (header == std::string::npos || found > header)) {
            header = found;
        }
    }
    const char* tags[] = {"<|im_end|>", "<|eot_id|>", "<end_of_turn>", "</s>", "<|end|>"};
    if (header != std::string::npos) {
        size_t best = std::string::npos;
        for (const char* tag : tags) {
            const size_t found = prompt.rfind(tag, header);
            if (found != std::string::npos && found < header && (best == std::string::npos || found > best)) {
                best = found;
            }
        }
        if (best != std::string::npos) {
            return prompt.substr(best, header - best);
        }
    }
    for (const char* tag : tags) {
        if (prompt.find(tag) != std::string::npos) {
            return tag;
        }
    }
    return {};
}

int32_t windowDiscard(int32_t prompt_length, int32_t n_keep, int32_t n_ctx, int32_t reserve) {
    if (n_keep < 0) {
        n_keep = 0;
    }
    if (n_keep > prompt_length) {
        n_keep = prompt_length;
    }
    int32_t limit = n_ctx - reserve;
    if (limit < 1) {
        limit = 1;
    }
    if (prompt_length <= limit) {
        return 0;
    }
    const int32_t overflow = prompt_length - limit;
    const int32_t max_discard = prompt_length - n_keep - 1;
    if (max_discard <= 0) {
        return -1;
    }
    return overflow < max_discard ? overflow : max_discard;
}

int32_t reuseAfterWindow(int32_t prefix_length, int32_t n_keep, int32_t n_discard) {
    if (n_discard <= 0 || prefix_length <= n_keep) {
        return prefix_length;
    }
    const int32_t overlap = std::min(n_discard, prefix_length - n_keep);
    return prefix_length - overlap;
}

void setVulkanEnvDisabled(bool disabled) {
    if (disabled) {
        setenv("GGML_DISABLE_VULKAN", "1", 1);
    } else {
        unsetenv("GGML_DISABLE_VULKAN");
    }
}

ggml_backend_dev_t gpuDevice() {
    ggml_backend_dev_t device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
    if (!device) {
        device = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
    }
    return device;
}

#if CARTRIDGE_HAS_VULKAN
std::string formatDeviceMegabytes(size_t bytes) {
    const double megabytes = static_cast<double>(bytes) / (1024.0 * 1024.0);
    char buffer[64];
    std::snprintf(buffer, sizeof(buffer), "%.0f MB", megabytes);
    return buffer;
}
#endif

std::string readFileLimited(const std::string& path, size_t limit) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        throw std::runtime_error("cannot open " + path);
    }
    std::ostringstream buffer;
    buffer << in.rdbuf();
    std::string data = buffer.str();
    if (data.size() > limit) {
        throw std::runtime_error("grammar file is larger than 1 MiB");
    }
    return data;
}

// Longest prefix of `bytes` that ends on a UTF-8 codepoint boundary.
size_t completeUtf8Prefix(const std::string& bytes) {
    size_t index = 0;
    size_t good = 0;
    while (index < bytes.size()) {
        const auto lead = static_cast<unsigned char>(bytes[index]);
        size_t need = 1;
        if ((lead & 0x80u) == 0) {
            need = 1;
        } else if ((lead & 0xE0u) == 0xC0u && lead >= 0xC2u) {
            need = 2;
        } else if ((lead & 0xF0u) == 0xE0u) {
            need = 3;
        } else if ((lead & 0xF8u) == 0xF0u && lead <= 0xF4u) {
            need = 4;
        } else {
            ++index;
            good = index;
            continue;
        }
        if (index + need > bytes.size()) {
            return good;
        }
        bool valid = true;
        for (size_t extra = 1; extra < need; ++extra) {
            if ((static_cast<unsigned char>(bytes[index + extra]) & 0xC0u) != 0x80u) {
                valid = false;
                break;
            }
        }
        if (!valid) {
            ++index;
            good = index;
            continue;
        }
        index += need;
        good = index;
    }
    return good;
}

void validateSampling(const SamplingParams& p) {
    if (!(p.temperature >= 0.0f) || p.temperature > 5.0f) {
        throw std::runtime_error("temperature must be in [0, 5]");
    }
    if (!(p.top_p > 0.0f) || p.top_p > 1.0f) {
        throw std::runtime_error("top_p must be in (0, 1]");
    }
    if (p.top_k < 0) {
        throw std::runtime_error("top_k must be >= 0");
    }
    if (p.max_tokens < 1) {
        throw std::runtime_error("max_tokens must be >= 1");
    }
}

std::string renderChat(const llama_model* model, const std::vector<ChatTurn>& turns) {
    if (!model) {
        throw std::runtime_error("base model is not loaded");
    }
    if (turns.empty()) {
        throw std::runtime_error("chat is empty");
    }
    const char* tmpl = llama_model_chat_template(model, nullptr);
    if (!tmpl) {
        throw std::runtime_error("base model has no built-in chat template");
    }

    std::vector<llama_chat_message> messages;
    messages.reserve(turns.size());
    size_t total = 0;
    for (const ChatTurn& turn : turns) {
        messages.push_back({turn.role.c_str(), turn.content.c_str()});
        total += turn.role.size() + turn.content.size();
    }

    std::string buffer(total * 2 + 256, '\0');
    int32_t written = llama_chat_apply_template(
        tmpl, messages.data(), messages.size(), true, buffer.data(), static_cast<int32_t>(buffer.size()));
    if (written > static_cast<int32_t>(buffer.size())) {
        buffer.resize(static_cast<size_t>(written));
        written = llama_chat_apply_template(
            tmpl, messages.data(), messages.size(), true, buffer.data(), static_cast<int32_t>(buffer.size()));
    }
    if (written < 0) {
        throw std::runtime_error("chat template is not supported by llama_chat_apply_template");
    }
    buffer.resize(static_cast<size_t>(written));
    return buffer;
}

}  // namespace

LlamaEngine& LlamaEngine::instance() {
    static LlamaEngine engine;
    return engine;
}

LlamaEngine::~LlamaEngine() {
    try {
        release();
    } catch (...) {
    }
}

bool LlamaEngine::abortCallback(void* data) {
    return static_cast<const std::atomic<bool>*>(data)->load(std::memory_order_relaxed);
}

void LlamaEngine::loadBaseModel(const std::string& path, bool paged) {
    cancel_.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(mu_);
    if (path.empty()) {
        throw std::runtime_error("model path is empty");
    }
    if (model_ && path == model_path_ && loaded_backend_ == requested_backend_) {
        return;
    }

    releaseLocked();
    prepareBackendLocked();

    try {
        if (requested_backend_ == InferenceBackend::Vulkan) {
            ensureVulkanRegisteredLocked();
            if (!gpuDevice()) {
                throw std::runtime_error("Vulkan GPU is not available");
            }
        }
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = requested_backend_ == InferenceBackend::Vulkan ? kVulkanGpuLayers : 0;
        model_params.load_mode = LLAMA_LOAD_MODE_MMAP;

        const bool paged_cpu = paged && requested_backend_ == InferenceBackend::Cpu;
        bool use_expert_cache = false;
        bool use_paged_mmap = paged_cpu;
        model_file_bytes_.store(0, std::memory_order_relaxed);
        decode_tokens_total_ = 0;
        pending_decode_tokens_ = 0;
        decode_io_bytes_total_ = 0;
        last_budget_tick_ms_ = 0;
        flash_mb_per_tok_.store(-1.0f, std::memory_order_relaxed);
        expert_cache_active_.store(false, std::memory_order_relaxed);

        CartridgeEcConfig ec_cfg = cartridge_ec_default_config();
        if (requested_backend_ == InferenceBackend::Cpu) {
            const GgufModelSummary summary = inspectGgufModel(path);
            if (summary.valid) {
                model_file_bytes_.store(summary.total_file_bytes, std::memory_order_relaxed);
            }
            const MemorySnapshot snap = readSystemMemorySnapshot(
                trim_level_.load(std::memory_order_relaxed),
                thermal_status_.load(std::memory_order_relaxed),
                battery_temp_c_.load(std::memory_order_relaxed));
            const LoadAssessment assessment = budget_.assessLoad(
                summary,
                snap,
                expert_cache_enabled_.load(std::memory_order_relaxed),
                cartridge_has_arm_i8mm() != 0,
                false,
                static_cast<uint64_t>(context_tokens_));
            use_expert_cache = assessment.use_expert_cache;
            use_paged_mmap = assessment.use_paged_mmap || paged_cpu;
            if (use_expert_cache) {
                ec_cfg.mode = CARTRIDGE_EC_MODE_SELECTIVE;
                ec_cfg.initial_budget_bytes = assessment.initial_budget_bytes;
                ec_cfg.max_budget_bytes = assessment.max_budget_bytes;
                model_params.use_extra_bufts = true;
                load_mode_label_ = "MOE_EC";
            } else {
                ec_cfg.mode = CARTRIDGE_EC_MODE_DISABLED;
                if (paged_cpu) {
                    model_params.use_extra_bufts = false;
                }
                load_mode_label_ = paged_cpu ? "PAGED_CPU" : "CPU";
            }
            __android_log_print(
                ANDROID_LOG_INFO,
                "Cartridge",
                "load assess arch=%s moe=%d experts=%u types=%s risk=%d ec=%d init_mb=%.0f max_mb=%.0f reason=%s",
                summary.architecture.c_str(),
                summary.isMoe() ? 1 : 0,
                summary.expert_count,
                summary.expert_types_summary.c_str(),
                static_cast<int>(assessment.risk),
                use_expert_cache ? 1 : 0,
                assessment.initial_budget_bytes / (1024.0 * 1024.0),
                assessment.max_budget_bytes / (1024.0 * 1024.0),
                assessment.reason);
        } else {
            ec_cfg.mode = CARTRIDGE_EC_MODE_DISABLED;
            load_mode_label_ = "VULKAN";
        }
        cartridge_ec_configure(&ec_cfg);
#ifdef __ANDROID__
        model_ = (use_paged_mmap && requested_backend_ == InferenceBackend::Cpu)
            ? cartridge_load_paged_model(path.c_str(), model_params)
            : llama_model_load_from_file(path.c_str(), model_params);
#else
        model_ = llama_model_load_from_file(path.c_str(), model_params);
#endif
        if (!model_) {
            throw std::runtime_error("failed to mmap base model: " + path);
        }

        vocab_ = llama_model_get_vocab(model_);
        if (!vocab_) {
            throw std::runtime_error("base model has no vocabulary");
        }

        const int32_t threads = threads_explicit_ ? n_threads_ : autoThreadCount();
        createContextLocked(threads);
        model_path_ = path;
        loaded_backend_ = requested_backend_;
        ++epoch_;
        tickBudgetLocked(false, 0);
        __android_log_print(
            ANDROID_LOG_INFO,
            "Cartridge",
            "backend=%s n_gpu_layers=%d paged_cpu=%d ec=%d mode=%s",
            backendLabelLocked(),
            gpuLayersLocked(),
            use_paged_mmap ? 1 : 0,
            use_expert_cache ? 1 : 0,
            load_mode_label_.c_str());
    } catch (...) {
        releaseLocked();
        throw;
    }
}

void LlamaEngine::prepareBackendLocked() {
    if (backend_ready_) {
        if (requested_backend_ == InferenceBackend::Vulkan) {
            ensureVulkanRegisteredLocked();
        }
        return;
    }
    setVulkanEnvDisabled(requested_backend_ != InferenceBackend::Vulkan);
    llama_backend_init();
    backend_ready_ = true;
#if CARTRIDGE_HAS_VULKAN
    vulkan_registered_ = requested_backend_ == InferenceBackend::Vulkan && gpuDevice() != nullptr;
#else
    vulkan_registered_ = false;
#endif
}

void LlamaEngine::ensureVulkanRegisteredLocked() {
#if CARTRIDGE_HAS_VULKAN
    if (vulkan_registered_ && gpuDevice() != nullptr) {
        return;
    }
    setVulkanEnvDisabled(false);
    if (!backend_ready_) {
        llama_backend_init();
        backend_ready_ = true;
    }
    if (gpuDevice() == nullptr) {
        if (ggml_backend_reg_t registration = ggml_backend_vk_reg()) {
            ggml_backend_register(registration);
        }
    }
    vulkan_registered_ = gpuDevice() != nullptr;
#else
    vulkan_registered_ = false;
#endif
}

const char* LlamaEngine::backendLabelLocked() const {
    const InferenceBackend backend = model_ ? loaded_backend_ : requested_backend_;
    return backend == InferenceBackend::Vulkan ? "VULKAN" : "CPU";
}

int32_t LlamaEngine::gpuLayersLocked() const {
    const InferenceBackend backend = model_ ? loaded_backend_ : requested_backend_;
    return backend == InferenceBackend::Vulkan ? kVulkanGpuLayers : 0;
}

void LlamaEngine::setInferenceBackend(InferenceBackend backend) {
    std::lock_guard<std::mutex> lock(mu_);
    if (generating_) {
        throw std::runtime_error("cannot change backend during generation");
    }
#if CARTRIDGE_HAS_VULKAN
    requested_backend_ = backend;
#else
    (void)backend;
    requested_backend_ = InferenceBackend::Cpu;
#endif
}

InferenceBackend LlamaEngine::inferenceBackend() const {
    std::lock_guard<std::mutex> lock(mu_);
    return requested_backend_;
}

GpuDeviceInfo LlamaEngine::vulkanDevice() {
    std::lock_guard<std::mutex> lock(mu_);
#if !CARTRIDGE_HAS_VULKAN
    return {};
#else
    try {
        ensureVulkanRegisteredLocked();
    } catch (const std::exception&) {
        return {};
    }
    ggml_backend_dev_t device = gpuDevice();
    if (!device) {
        return {};
    }
    ggml_backend_dev_props props = {};
    ggml_backend_dev_get_props(device, &props);
    GpuDeviceInfo info;
    info.available = true;
    const char* label = props.description && props.description[0] ? props.description : props.name;
    info.name = label ? label : "";
    info.memory = formatDeviceMegabytes(props.memory_free) + " free / " + formatDeviceMegabytes(props.memory_total);
    return info;
#endif
}

int64_t LlamaEngine::switchCartridge(
    const std::string& lora_path,
    float scale,
    const std::string& grammar_path) {
    cancel_.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(mu_);
    if (!model_ || !ctx_) {
        throw std::runtime_error("base model is not loaded");
    }

    const auto started = std::chrono::steady_clock::now();
    // A grammar constrains sampling only. generateStream still requires the
    // same session and compares actual prompt tokens before using this prefix.
    const bool same_weights = mounted_path_ == lora_path &&
        (lora_path.empty() || (mounted_scale_ == scale && lru_index_.count(lora_path) != 0));
    const bool keep_kv = same_weights && !generating_ && cache_valid_ &&
        active_session_id_ >= 0 && !cached_tokens_.empty() && !cache_dirty_.load(std::memory_order_relaxed);

    // A switch from an unlocked callback must abort that run. Leave it in
    // charge of its epoch so finish() also releases the generation guard.
    cancel_.store(generating_, std::memory_order_relaxed);
    try {
        mountCartridgeLocked(lora_path, scale, grammar_path);
    } catch (...) {
        clearKvLocked();
        throw;
    }
    if (!keep_kv) {
        clearKvLocked();
    }

    const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - started);
    last_switch_ms_.store(elapsed.count(), std::memory_order_relaxed);
    __android_log_print(
        ANDROID_LOG_INFO,
        "Cartridge",
        "backend=%s n_gpu_layers=%d switch=%lld ms kv=%s",
        backendLabelLocked(),
        gpuLayersLocked(),
        static_cast<long long>(elapsed.count()),
        keep_kv ? "retained" : "cleared");
    return elapsed.count();
}

void LlamaEngine::mountCartridgeLocked(
    const std::string& lora_path,
    float scale,
    const std::string& grammar_path) {
    std::string grammar;
    if (!grammar_path.empty()) {
        grammar = readFileLimited(grammar_path, kMaxGrammarBytes);
        if (grammar.empty()) {
            throw std::runtime_error("grammar file is empty");
        }
        llama_sampler* probe = llama_sampler_init_grammar(vocab_, grammar.c_str(), kGrammarRoot);
        if (!probe) {
            throw std::runtime_error("failed to parse GBNF grammar (root symbol must be \"" +
                                     std::string(kGrammarRoot) + "\")");
        }
        llama_sampler_free(probe);
    }

    if (lora_path.empty()) {
        clearAdaptersLocked();
    } else {
        if (!(scale > 0.0f)) {
            throw std::runtime_error("LoRA scale must be > 0");
        }

        llama_adapter_lora* adapter = nullptr;
        const auto found = lru_index_.find(lora_path);
        if (found != lru_index_.end()) {
            lru_.splice(lru_.begin(), lru_, found->second);
            found->second->scale = scale;
            adapter = found->second->adapter;
        } else {
            adapter = llama_adapter_lora_init(model_, lora_path.c_str());
            if (!adapter) {
                throw std::runtime_error("failed to load LoRA: " + lora_path);
            }
            lru_.push_front(LoraSlot{lora_path, adapter, scale});
            lru_index_[lora_path] = lru_.begin();
        }

        llama_adapter_lora* adapters[] = {adapter};
        float scales[] = {scale};
        if (llama_set_adapters_lora(ctx_, adapters, 1, scales) != 0) {
            throw std::runtime_error("llama_set_adapters_lora failed");
        }
        mounted_path_ = lora_path;
        mounted_scale_ = scale;
        evictOverflowLocked();
    }

    grammar_ = std::move(grammar);
    rebuildSamplerLocked();
}

void LlamaEngine::unloadLora(const std::string& lora_path) {
    std::lock_guard<std::mutex> lock(mu_);
    const auto found = lru_index_.find(lora_path);
    if (found == lru_index_.end()) {
        return;
    }

    const bool was_mounted = mounted_path_ == lora_path;
    if (was_mounted) {
        clearAdaptersLocked();
        clearKvLocked();
        ++epoch_;
    }

    llama_adapter_lora_free(found->second->adapter);
    lru_.erase(found->second);
    lru_index_.erase(found);
}

std::string LlamaEngine::applyChatTemplate(const std::vector<ChatTurn>& turns) const {
    std::lock_guard<std::mutex> lock(mu_);
    return renderChat(model_, turns);
}

void LlamaEngine::loadMmproj(const std::string& path) {
    std::lock_guard<std::mutex> lock(mu_);
    if (generating_) {
        throw std::runtime_error("cannot load mmproj during generation");
    }
    if (!model_) {
        throw std::runtime_error("base model is not loaded");
    }
    if (path.empty()) {
        throw std::runtime_error("mmproj path is empty");
    }
    if (vision_ && path == mmproj_path_) {
        return;
    }

    freeVisionLocked();
    mtmd_context_params params = mtmd_context_params_default();
    // The projector stays on CPU. Offloading it next to a Vulkan-resident base
    // model stacks both working sets on the same phone memory.
    params.use_gpu = false;
    __android_log_print(
        ANDROID_LOG_INFO,
        "Cartridge",
        "mtmd use_gpu=0 backend=%s",
        backendLabelLocked());
    params.n_threads = n_threads_ > 0 ? n_threads_ : autoThreadCount();
    params.warmup = false;
    params.print_timings = false;
    vision_ = mtmd_init_from_file(path.c_str(), model_, params);
    if (!vision_) {
        throw std::runtime_error("failed to load mmproj");
    }
    if (!mtmd_support_vision(vision_)) {
        freeVisionLocked();
        throw std::runtime_error("mmproj has no vision projector");
    }
    mmproj_path_ = path;
}

void LlamaEngine::unloadMmproj() {
    std::lock_guard<std::mutex> lock(mu_);
    if (generating_) {
        throw std::runtime_error("cannot unload mmproj during generation");
    }
    freeVisionLocked();
}

bool LlamaEngine::hasMmproj() const {
    std::lock_guard<std::mutex> lock(mu_);
    return vision_ != nullptr;
}

std::string LlamaEngine::mediaMarker() const {
    std::lock_guard<std::mutex> lock(mu_);
    if (vision_) {
        const char* marker = mtmd_get_marker(vision_);
        if (marker && marker[0] != '\0') {
            return marker;
        }
    }
    const char* fallback = mtmd_default_marker();
    return fallback ? fallback : "<__media__>";
}

void LlamaEngine::generateStream(
    const std::string& prompt,
    const SamplingParams& sampling,
    const TokenCallback& on_token,
    int64_t session_id,
    const std::string& system_prompt,
    const std::string& image_path,
    const std::function<void()>& on_encoding_image) {
    validateSampling(sampling);
    std::unique_lock<std::mutex> lock(mu_);
    if (!ctx_ || !vocab_ || !sampler_ || !batch_) {
        throw std::runtime_error("base model is not loaded");
    }
    if (!on_token) {
        throw std::runtime_error("token callback is null");
    }
    if (prompt.empty()) {
        throw std::runtime_error("prompt is empty");
    }
    if (generating_) {
        throw std::runtime_error("generateStream is already running");
    }

    if (sampling != sampling_) {
        sampling_ = sampling;
        rebuildSamplerLocked();
    }

    generating_ = true;
    const uint64_t epoch = ++epoch_;
    cancel_.store(false, std::memory_order_relaxed);
    tokens_per_sec_.store(0.0f, std::memory_order_relaxed);

    auto finish = [&]() {
        if (!lock.owns_lock()) {
            lock.lock();
        }
        if (epoch_ == epoch) {
            if (threads_pending_ && model_) {
                threads_pending_ = false;
                rebuildContextLocked(n_threads_);
            }
            generating_ = false;
        }
    };

    try {
        llama_sampler_reset(sampler_);

        const bool image = !image_path.empty();
        const bool reset = image || session_id < 0 || !cache_valid_ ||
                           cache_dirty_.load(std::memory_order_relaxed) ||
                           session_id != active_session_id_;
        if (reset) {
            clearKvLocked();
        }

        const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(ctx_));
        const auto ttft_started = std::chrono::steady_clock::now();
        last_ttft_ms_.store(-1, std::memory_order_relaxed);
        llama_pos n_past = 0;
        int32_t n_match = 0;
        int32_t n_discard = 0;
        int32_t n_keep = 0;
        if (image) {
            if (on_encoding_image) {
                lock.unlock();
                try {
                    on_encoding_image();
                } catch (...) {
                    lock.lock();
                    throw;
                }
                lock.lock();
            }
            if (cancel_.load(std::memory_order_relaxed) || !ctx_ || epoch_ != epoch) {
                throw GenerationCancelled();
            }
            n_past = prefillImageLocked(prompt, image_path);
        } else {
            std::vector<llama_token> prompt_tokens = tokenizeLocked(prompt);
            if (!reset) {
                n_match = commonPrefixLength(cached_tokens_, prompt_tokens);
                if (n_match < static_cast<int32_t>(cached_tokens_.size())) {
                    llama_memory_t memory = llama_get_memory(ctx_);
                    if (!memory || !llama_memory_seq_rm(memory, 0, n_match, -1)) {
                        clearKvLocked();
                        n_match = 0;
                    } else {
                        cached_tokens_.resize(static_cast<size_t>(n_match));
                    }
                }
            }

            n_keep = systemKeepLocked(system_prompt, prompt_tokens);
            n_discard = windowDiscard(
                static_cast<int32_t>(prompt_tokens.size()), n_keep, n_ctx, kContextReserve);
            if (n_discard < 0) {
                throw std::runtime_error("prompt exceeds context length");
            }
            if (n_discard > 0) {
                if (n_match > 0) {
                    llama_memory_t memory = llama_get_memory(ctx_);
                    const llama_pos remove_end = n_keep + n_discard;
                    if (!memory || !llama_memory_seq_rm(memory, 0, n_keep, remove_end)) {
                        clearKvLocked();
                        n_match = 0;
                    } else {
                        llama_memory_seq_add(memory, 0, remove_end, -1, -n_discard);
                        if (n_match > n_keep) {
                            const int32_t end = std::min(n_match, n_keep + n_discard);
                            cached_tokens_.erase(
                                cached_tokens_.begin() + n_keep,
                                cached_tokens_.begin() + end);
                            n_match = reuseAfterWindow(n_match, n_keep, n_discard);
                        }
                    }
                }
                prompt_tokens.erase(
                    prompt_tokens.begin() + n_keep,
                    prompt_tokens.begin() + n_keep + n_discard);
            }
            if (n_match > static_cast<int32_t>(prompt_tokens.size())) {
                n_match = static_cast<int32_t>(prompt_tokens.size());
            }
            // A fork of only the template-boundary tail is trimmed above with
            // llama_memory_seq_rm. Prefill continues from n_match; the cache is
            // cleared only when that removal itself fails.
            __android_log_print(
                ANDROID_LOG_INFO,
                "Cartridge",
                "KV prefix match: n_past=%d / total=%d",
                n_match,
                static_cast<int32_t>(prompt_tokens.size()));
            if (static_cast<int32_t>(prompt_tokens.size()) >= n_ctx) {
                throw std::runtime_error("prompt exceeds context length");
            }

            const int32_t n_eval = static_cast<int32_t>(prompt_tokens.size()) - n_match;
            if (n_eval > 0) {
                decodeLocked(prompt_tokens.data() + n_match, n_eval, n_match);
            } else if (!prompt_tokens.empty()) {
                llama_memory_t memory = llama_get_memory(ctx_);
                const llama_pos last = static_cast<llama_pos>(prompt_tokens.size() - 1);
                if (!memory || !llama_memory_seq_rm(memory, 0, last, -1)) {
                    clearKvLocked();
                    decodeLocked(prompt_tokens.data(), static_cast<int32_t>(prompt_tokens.size()), 0);
                } else {
                    decodeLocked(&prompt_tokens.back(), 1, last);
                }
            }
            cached_tokens_ = prompt_tokens;
            n_past = static_cast<llama_pos>(prompt_tokens.size());
        }
        if (n_past < 0 || static_cast<int32_t>(n_past) >= n_ctx) {
            throw std::runtime_error("prompt exceeds context length");
        }

        // Anchor kernel I/O & swap counters right at the Prefill -> Decode boundary.
        tickBudgetLocked(true, 0);
        const auto started = std::chrono::steady_clock::now();
        bool ttft_logged = false;
        int32_t generated = 0;
        bool stopped = false;
        std::string pending;
        std::string assistant;

        auto emit = [&](bool force) -> bool {
            const size_t count = force ? pending.size() : completeUtf8Prefix(pending);
            if (count == 0) {
                return true;
            }
            std::string piece = pending.substr(0, count);
            pending.erase(0, count);
            lock.unlock();
            bool keep = false;
            try {
                keep = on_token(piece);
            } catch (...) {
                lock.lock();
                throw;
            }
            lock.lock();
            if (!keep) {
                return false;
            }
            assistant += piece;
            return ctx_ && epoch_ == epoch && !cancel_.load(std::memory_order_relaxed);
        };

        while (generated < sampling_.max_tokens && static_cast<int32_t>(n_past) < n_ctx) {
            if (cancel_.load(std::memory_order_relaxed) || !ctx_ || epoch_ != epoch) {
                throw GenerationCancelled();
            }

            const llama_token token = llama_sampler_sample(sampler_, ctx_, -1);
            if (llama_vocab_is_eog(vocab_, token)) {
                break;
            }

            pending += pieceOfLocked(token);
            ++generated;
            const auto now = std::chrono::steady_clock::now();
            const double seconds = std::chrono::duration<double>(now - started).count();
            if (seconds > 0.0) {
                tokens_per_sec_.store(static_cast<float>(generated / seconds), std::memory_order_relaxed);
            }
            if (!ttft_logged) {
                const int64_t ttft = std::chrono::duration_cast<std::chrono::milliseconds>(now - ttft_started).count();
                last_ttft_ms_.store(ttft, std::memory_order_relaxed);
                const int32_t prefill = static_cast<int32_t>(n_past) - n_match;
                __android_log_print(
                    ANDROID_LOG_INFO,
                    "Cartridge",
                    "ttft %lld ms match %d discard %d prefill %d backend=%s n_gpu_layers=%d",
                    static_cast<long long>(ttft),
                    n_match,
                    n_discard,
                    prefill,
                    backendLabelLocked(),
                    gpuLayersLocked());
                ttft_logged = true;
            }

            if (!emit(false)) {
                stopped = true;
                break;
            }

            decodeLocked(&token, 1, n_past, true);
            if (!image) {
                cached_tokens_.push_back(token);
            }
            ++n_past;
            if ((generated & 7) == 0) {
                tickBudgetLocked(false, 8);
            }
        }
        if (generated > 0 && (generated & 7) != 0) {
            tickBudgetLocked(false, generated & 7);
        }

        if (!stopped && ctx_ && epoch_ == epoch) {
            emit(true);
        }
        if (cancel_.load(std::memory_order_relaxed) || cache_dirty_.load(std::memory_order_relaxed) ||
            !ctx_ || epoch_ != epoch) {
            throw GenerationCancelled();
        }
        if (image || session_id < 0) {
            cached_tokens_.clear();
            cache_valid_ = false;
            active_session_id_ = -1;
            n_keep_ = 0;
        } else if (sealAssistantTurnLocked(prompt, assistant)) {
            active_session_id_ = session_id;
            cache_valid_ = true;
            n_keep_ = n_keep;
            cache_dirty_.store(false, std::memory_order_relaxed);
        }
        __android_log_print(
            ANDROID_LOG_INFO,
            "Cartridge",
            "backend=%s n_gpu_layers=%d tok/s=%.2f",
            backendLabelLocked(),
            gpuLayersLocked(),
            tokens_per_sec_.load(std::memory_order_relaxed));
        finish();
    } catch (const GenerationCancelled&) {
        if (!lock.owns_lock()) {
            lock.lock();
        }
        clearKvLocked();
        finish();
    } catch (...) {
        if (!lock.owns_lock()) {
            lock.lock();
        }
        clearKvLocked();
        finish();
        throw;
    }
}

void LlamaEngine::cancel() {
    cancel_.store(true, std::memory_order_relaxed);
    cache_dirty_.store(true, std::memory_order_relaxed);
}

void LlamaEngine::releaseAll() {
    cancel_.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(mu_);
    releaseAllLocked();
}

void LlamaEngine::release() {
    cancel_.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(mu_);
    releaseLocked();
}

int64_t LlamaEngine::lastSwitchMillis() const {
    return last_switch_ms_.load(std::memory_order_relaxed);
}

float LlamaEngine::tokensPerSecond() const {
    return tokens_per_sec_.load(std::memory_order_relaxed);
}

float LlamaEngine::nativeMemoryMb() const {
    std::ifstream status("/proc/self/status");
    std::string line;
    while (std::getline(status, line)) {
        if (line.rfind("VmRSS:", 0) != 0) {
            continue;
        }
        long kb = 0;
        if (std::sscanf(line.c_str(), "VmRSS: %ld", &kb) == 1) {
            return static_cast<float>(kb) / 1024.0f;
        }
    }
    return -1.0f;
}

void LlamaEngine::onTrimMemory(int32_t level) {
    trim_level_.store(level, std::memory_order_relaxed);
    std::unique_lock<std::mutex> lock(mu_, std::try_to_lock);
    if (lock.owns_lock()) {
        if (model_) {
            tickBudgetLocked(true, 0);
        }
        return;
    }
    // Engine is currently generating: signal urgent shrink atomically so the next
    // MoE layer's build_plan() releases slots without waiting for the decode tick.
    if (level >= 15) {
        cartridge_ec_set_budget_bytes(0);
    } else if (level >= 10) {
        const uint64_t cur = budget_.currentBudgetBytes();
        cartridge_ec_set_budget_bytes(std::min<uint64_t>(cur / 2ULL, 512ULL * 1024ULL * 1024ULL));
    }
}

void LlamaEngine::updateThermalState(int32_t thermal_status, float battery_temp_c) {
    thermal_status_.store(thermal_status, std::memory_order_relaxed);
    battery_temp_c_.store(battery_temp_c, std::memory_order_relaxed);
}

void LlamaEngine::setExpertCacheEnabled(bool enabled) {
    expert_cache_enabled_.store(enabled, std::memory_order_relaxed);
}

bool LlamaEngine::expertCacheEnabled() const {
    return expert_cache_enabled_.load(std::memory_order_relaxed);
}

RuntimeTelemetryInfo LlamaEngine::runtimeTelemetry() const {
    RuntimeTelemetryInfo info;
    info.model_bytes = model_file_bytes_.load(std::memory_order_relaxed);
    info.rss_mb = rss_mb_.load(std::memory_order_relaxed);
    if (info.rss_mb < 0.0f) {
        info.rss_mb = nativeMemoryMb();
    }
    info.anon_mb = anon_mb_.load(std::memory_order_relaxed);
    info.file_mb = file_mb_.load(std::memory_order_relaxed);
    info.cache_budget_mb = cache_budget_mb_.load(std::memory_order_relaxed);
    info.cache_used_mb = cache_used_mb_.load(std::memory_order_relaxed);
    info.cache_hit_rate = cache_hit_rate_.load(std::memory_order_relaxed);
    info.flash_mb_per_tok = flash_mb_per_tok_.load(std::memory_order_relaxed);
    info.ttft_ms = last_ttft_ms_.load(std::memory_order_relaxed);
    info.tokens_per_sec = tokens_per_sec_.load(std::memory_order_relaxed);
    info.thermal_status = thermal_status_.load(std::memory_order_relaxed);
    info.swap_delta_pages = last_swap_delta_.load(std::memory_order_relaxed);
    info.expert_cache_active = expert_cache_active_.load(std::memory_order_relaxed);
    info.has_arm_i8mm = cartridge_has_arm_i8mm() != 0;
    {
        std::lock_guard<std::mutex> lock(mu_);
        info.backend_label = backendLabelLocked();
        info.load_mode = load_mode_label_;
    }
    return info;
}

void LlamaEngine::updateCachedTelemetryLocked(const MemorySnapshot& snap) {
    if (snap.vm_rss_bytes > 0) rss_mb_.store(snap.vm_rss_bytes / (1024.0f * 1024.0f), std::memory_order_relaxed);
    if (snap.rss_anon_bytes > 0) anon_mb_.store(snap.rss_anon_bytes / (1024.0f * 1024.0f), std::memory_order_relaxed);
    if (snap.rss_file_bytes > 0) file_mb_.store(snap.rss_file_bytes / (1024.0f * 1024.0f), std::memory_order_relaxed);

    CartridgeEcStats ec{};
    cartridge_ec_get_stats(&ec);
    expert_cache_active_.store(ec.active != 0, std::memory_order_relaxed);
    cache_budget_mb_.store(ec.pool_budget_bytes / (1024.0f * 1024.0f), std::memory_order_relaxed);
    cache_used_mb_.store(ec.pool_active_bytes / (1024.0f * 1024.0f), std::memory_order_relaxed);
    if (ec.decode_calls > 0) {
        cache_hit_rate_.store(100.0f * static_cast<float>(ec.decode_hits) / static_cast<float>(ec.decode_calls),
                              std::memory_order_relaxed);
    } else if (ec.active) {
        cache_hit_rate_.store(0.0f, std::memory_order_relaxed);
    } else {
        cache_hit_rate_.store(-1.0f, std::memory_order_relaxed);
    }
}

void LlamaEngine::tickBudgetLocked(bool force_trim_now, int64_t decode_tokens_delta) {
    if (decode_tokens_delta > 0) {
        pending_decode_tokens_ += static_cast<uint64_t>(decode_tokens_delta);
    }
    const int64_t now_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    if (!force_trim_now && decode_tokens_delta > 0 && (now_ms - last_budget_tick_ms_) < 750) {
        return;
    }
    last_budget_tick_ms_ = now_ms;
    const MemorySnapshot snap = readSystemMemorySnapshot(
        trim_level_.load(std::memory_order_relaxed),
        thermal_status_.load(std::memory_order_relaxed),
        battery_temp_c_.load(std::memory_order_relaxed));
    CartridgeEcStats ec{};
    cartridge_ec_get_stats(&ec);
    const BudgetDecision decision = budget_.update(snap, ec.pool_active_bytes, now_ms);
    last_swap_delta_.store(static_cast<int64_t>(budget_.lastSwapDeltaPages()), std::memory_order_relaxed);

    if (pending_decode_tokens_ > 0) {
        decode_tokens_total_ += pending_decode_tokens_;
        pending_decode_tokens_ = 0;
        if (budget_.lastIoReadable()) {
            decode_io_bytes_total_ += budget_.lastIoReadDeltaBytes();
        } else {
            decode_io_bytes_total_ += budget_.lastMajFaultDelta() * 4096ULL;
        }
        flash_mb_per_tok_.store(
            static_cast<float>(decode_io_bytes_total_) / (1024.0f * 1024.0f * static_cast<float>(decode_tokens_total_)),
            std::memory_order_relaxed);
    }

    if (decision.changed && ec.active) {
        if (force_trim_now) {
            cartridge_ec_trim_now(decision.new_budget_bytes);
        } else {
            cartridge_ec_set_budget_bytes(decision.new_budget_bytes);
        }
        __android_log_print(
            ANDROID_LOG_INFO,
            "Cartridge",
            "budget %s -> %.0f MiB (avail=%.0f MiB swap_d=%llu trim=%d therm=%d)",
            decision.action,
            decision.new_budget_bytes / (1024.0 * 1024.0),
            snap.mem_available_bytes / (1024.0 * 1024.0),
            static_cast<unsigned long long>(budget_.lastSwapDeltaPages()),
            snap.trim_level,
            snap.thermal_status);
    }
    updateCachedTelemetryLocked(snap);
}

void LlamaEngine::releaseAllLocked() {
    ++epoch_;
    generating_ = false;
    clearAdaptersLocked();

    for (LoraSlot& slot : lru_) {
        if (slot.adapter) {
            llama_adapter_lora_free(slot.adapter);
            slot.adapter = nullptr;
        }
    }
    lru_.clear();
    lru_index_.clear();
    grammar_.clear();
    clearKvLocked();
    cancel_.store(false, std::memory_order_relaxed);

    if (model_ && vocab_) {
        rebuildSamplerLocked();
    }
}

llama_pos LlamaEngine::prefillImageLocked(const std::string& prompt, const std::string& image_path) {
    if (!vision_ || !ctx_) {
        throw std::runtime_error("mmproj is not loaded");
    }
    const char* marker = mtmd_get_marker(vision_);
    if (!marker || marker[0] == '\0') {
        marker = mtmd_default_marker();
    }
    std::string text = prompt;
    if (marker && text.find(marker) == std::string::npos) {
        text.insert(0, std::string(marker) + "\n");
    }

    const mtmd_helper_init_opt opt = mtmd_helper_init_opt_default();
    const mtmd_helper_bitmap_wrapper wrapper =
        mtmd_helper_bitmap_init_from_file(vision_, image_path.c_str(), false, opt);
    mtmd_bitmap* bitmap = wrapper.bitmap;
    mtmd_helper_video* video = wrapper.video_ctx;
    if (!bitmap) {
        if (video) {
            mtmd_helper_video_free(video);
        }
        throw std::runtime_error("failed to decode image");
    }

    mtmd_input_chunks* chunks = mtmd_input_chunks_init();
    if (!chunks) {
        mtmd_bitmap_free(bitmap);
        if (video) {
            mtmd_helper_video_free(video);
        }
        throw std::runtime_error("failed to allocate image chunks");
    }

    try {
        mtmd_input_text input;
        input.text = text.c_str();
        input.text_len = text.size();
        input.add_special = true;
        input.parse_special = true;
        const mtmd_bitmap* bitmaps[] = {bitmap};
        const int32_t tokenized = mtmd_tokenize(vision_, chunks, &input, bitmaps, 1);
        if (tokenized != 0) {
            throw std::runtime_error("mtmd_tokenize failed (" + std::to_string(tokenized) + ")");
        }
        llama_pos n_past = 0;
        cartridge_ec_set_phase(CARTRIDGE_EC_PHASE_PREFILL);
        const int32_t eval = mtmd_helper_eval_chunks(
            vision_,
            ctx_,
            chunks,
            0,
            0,
            static_cast<int32_t>(kBatchTokens),
            true,
            &n_past);
        if (eval != 0) {
            if (cancel_.load(std::memory_order_relaxed)) {
                throw GenerationCancelled();
            }
            throw std::runtime_error("image prefill failed (" + std::to_string(eval) + ")");
        }
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(bitmap);
        if (video) {
            mtmd_helper_video_free(video);
        }
        return n_past;
    } catch (...) {
        mtmd_input_chunks_free(chunks);
        mtmd_bitmap_free(bitmap);
        if (video) {
            mtmd_helper_video_free(video);
        }
        throw;
    }
}

void LlamaEngine::freeVisionLocked() {
    if (vision_) {
        mtmd_free(vision_);
        vision_ = nullptr;
    }
    mmproj_path_.clear();
}

void LlamaEngine::releaseLocked() {
    ++epoch_;
    generating_ = false;
    cancel_.store(true, std::memory_order_relaxed);

    if (ctx_) {
        clearAdaptersLocked();
    }
    for (LoraSlot& slot : lru_) {
        if (slot.adapter) {
            llama_adapter_lora_free(slot.adapter);
        }
    }
    lru_.clear();
    lru_index_.clear();

    freeContextLocked();
    vocab_ = nullptr;
    freeVisionLocked();
    if (model_) {
        llama_model_free(model_);
        model_ = nullptr;
    }
    cartridge_ec_reset();
    budget_.reset();
    model_file_bytes_.store(0, std::memory_order_relaxed);
    rss_mb_.store(-1.0f, std::memory_order_relaxed);
    anon_mb_.store(-1.0f, std::memory_order_relaxed);
    file_mb_.store(-1.0f, std::memory_order_relaxed);
    cache_budget_mb_.store(0.0f, std::memory_order_relaxed);
    cache_used_mb_.store(0.0f, std::memory_order_relaxed);
    cache_hit_rate_.store(-1.0f, std::memory_order_relaxed);
    flash_mb_per_tok_.store(-1.0f, std::memory_order_relaxed);
    last_swap_delta_.store(0, std::memory_order_relaxed);
    expert_cache_active_.store(false, std::memory_order_relaxed);
    load_mode_label_ = "CPU";
    decode_tokens_total_ = 0;
    pending_decode_tokens_ = 0;
    decode_io_bytes_total_ = 0;
    last_budget_tick_ms_ = 0;
    if (backend_ready_) {
        llama_backend_free();
        backend_ready_ = false;
    }
    vulkan_registered_ = false;
    loaded_backend_ = InferenceBackend::Cpu;

    model_path_.clear();
    mmproj_path_.clear();
    mounted_path_.clear();
    grammar_.clear();
    mounted_scale_ = 0.0f;
    sampling_ = {};
    last_switch_ms_.store(0, std::memory_order_relaxed);
    last_ttft_ms_.store(-1, std::memory_order_relaxed);
    tokens_per_sec_.store(0.0f, std::memory_order_relaxed);
    threads_pending_ = false;
    invalidateCacheLocked();
    cache_dirty_.store(false, std::memory_order_relaxed);
    cancel_.store(false, std::memory_order_relaxed);
}

void LlamaEngine::clearAdaptersLocked() {
    if (ctx_) {
        llama_set_adapters_lora(ctx_, nullptr, 0, nullptr);
    }
    mounted_path_.clear();
    mounted_scale_ = 0.0f;
}

void LlamaEngine::freeContextLocked() {
    if (ctx_) {
        llama_set_adapters_lora(ctx_, nullptr, 0, nullptr);
    }
    if (sampler_) {
        llama_sampler_free(sampler_);
        sampler_ = nullptr;
    }
    if (batch_) {
        llama_batch_ext_free(batch_);
        batch_ = nullptr;
    }
    if (ctx_) {
        llama_free(ctx_);
        ctx_ = nullptr;
    }
}

void LlamaEngine::createContextLocked(int32_t threads) {
    if (!model_ || !vocab_) {
        throw std::runtime_error("base model is not loaded");
    }
    try {
        llama_context_params context_params = llama_context_default_params();
        context_params.n_ctx = static_cast<uint32_t>(context_tokens_);
        context_params.n_batch = kBatchTokens;
        context_params.n_ubatch = kBatchTokens;
        context_params.n_threads = threads;
        context_params.n_threads_batch = threads;

        ctx_ = llama_init_from_model(model_, context_params);
        if (!ctx_) {
            throw std::runtime_error("failed to create llama_context");
        }
        batch_ = llama_batch_ext_init(ctx_);
        if (!batch_) {
            throw std::runtime_error("failed to create llama_batch_ext");
        }
        llama_set_abort_callback(ctx_, &LlamaEngine::abortCallback, &cancel_);
        n_threads_ = threads;
        rebuildSamplerLocked();
        invalidateCacheLocked();
    } catch (...) {
        freeContextLocked();
        throw;
    }
}

void LlamaEngine::rebuildContextLocked(int32_t threads) {
    llama_adapter_lora* adapter = nullptr;
    if (!mounted_path_.empty()) {
        const auto found = lru_index_.find(mounted_path_);
        if (found != lru_index_.end()) {
            adapter = found->second->adapter;
        }
    }
    const float scale = mounted_scale_;
    freeContextLocked();
    createContextLocked(threads);
    if (!adapter) {
        return;
    }
    llama_adapter_lora* adapters[] = {adapter};
    float scales[] = {scale};
    if (llama_set_adapters_lora(ctx_, adapters, 1, scales) != 0) {
        throw std::runtime_error("llama_set_adapters_lora failed");
    }
}

void LlamaEngine::setThreads(int32_t count) {
    std::lock_guard<std::mutex> lock(mu_);
    const int32_t threads = snapThreadCount(count);
    n_threads_ = threads;
    threads_explicit_ = true;
    if (!model_) {
        return;
    }
    if (ctx_ && !threads_pending_ && llama_n_threads(ctx_) == threads && llama_n_threads_batch(ctx_) == threads) {
        return;
    }
    if (generating_) {
        threads_pending_ = true;
        return;
    }
    rebuildContextLocked(threads);
}

void LlamaEngine::setContextTokens(int32_t tokens) {
    std::lock_guard<std::mutex> lock(mu_);
    const int32_t clamped = tokens < 256 ? 256 : (tokens > 32768 ? 32768 : tokens);
    if (clamped == context_tokens_) {
        return;
    }
    if (generating_) {
        throw std::runtime_error("cannot change the context size during generation");
    }
    context_tokens_ = clamped;
    if (!model_ || !ctx_) {
        return;
    }
    const int32_t threads = n_threads_ > 0 ? n_threads_ : autoThreadCount();
    rebuildContextLocked(threads);
}

int32_t LlamaEngine::threadCount() const {
    std::lock_guard<std::mutex> lock(mu_);
    if (ctx_) {
        return llama_n_threads(ctx_);
    }
    return n_threads_ > 0 ? n_threads_ : autoThreadCount();
}

int64_t LlamaEngine::lastTtftMillis() const {
    return last_ttft_ms_.load(std::memory_order_relaxed);
}

int32_t LlamaEngine::systemKeepLocked(const std::string& system, const std::vector<llama_token>& prompt) const {
    if (system.empty()) {
        return 0;
    }
    try {
        const std::vector<llama_token> prefix = tokenizeLocked(renderChat(model_, {ChatTurn{"system", system}}));
        return commonPrefixLength(prefix, prompt);
    } catch (const std::exception&) {
        return 0;
    }
}

bool LlamaEngine::sealAssistantTurnLocked(const std::string& prompt, const std::string& assistant) {
    if (!ctx_ || !vocab_) {
        return false;
    }
    const std::string closer = chatTurnCloser(prompt);
    std::string body = assistant;
    if (!closer.empty() && body.size() >= closer.size() &&
        body.compare(body.size() - closer.size(), closer.size(), closer) == 0) {
        body.resize(body.size() - closer.size());
    }
    const std::string canonical = prompt + body + closer;
    std::vector<llama_token> wanted;
    try {
        wanted = tokenizeLocked(canonical);
    } catch (const std::exception&) {
        return true;
    }
    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(ctx_));
    if (static_cast<int32_t>(wanted.size()) >= n_ctx) {
        return true;
    }

    const int32_t matched = commonPrefixLength(cached_tokens_, wanted);
    if (matched < static_cast<int32_t>(cached_tokens_.size())) {
        llama_memory_t memory = llama_get_memory(ctx_);
        // Keep the common prefix. A short template-boundary tail is removed
        // here instead of clearing the whole cache and prefilling again.
        if (!memory || !llama_memory_seq_rm(memory, 0, matched, -1)) {
            return true;
        }
        cached_tokens_.resize(static_cast<size_t>(matched));
    }
    if (matched < static_cast<int32_t>(wanted.size())) {
        try {
            decodeLocked(wanted.data() + matched, static_cast<int32_t>(wanted.size()) - matched, matched);
        } catch (const GenerationCancelled&) {
            throw;
        } catch (const std::exception&) {
            clearKvLocked();
            return false;
        }
    }
    cached_tokens_ = std::move(wanted);
    __android_log_print(
        ANDROID_LOG_INFO,
        "Cartridge",
        "KV turn seal: n_past=%d",
        static_cast<int32_t>(cached_tokens_.size()));
    return true;
}

void LlamaEngine::invalidateCacheLocked() {
    cached_tokens_.clear();
    cache_valid_ = false;
    active_session_id_ = -1;
    n_keep_ = 0;
}

void LlamaEngine::clearKvLocked() {
    invalidateCacheLocked();
    cache_dirty_.store(false, std::memory_order_relaxed);
    if (!ctx_) {
        return;
    }
    llama_memory_t memory = llama_get_memory(ctx_);
    if (memory) {
        // data=true also zeroes the KV buffers, not only the slot metadata.
        llama_memory_clear(memory, true);
    }
}

void LlamaEngine::evictOverflowLocked() {
    while (lru_.size() > kLruCapacity) {
        LoraSlot& victim = lru_.back();
        if (victim.path == mounted_path_) {
            clearAdaptersLocked();
            clearKvLocked();
        }
        if (victim.adapter) {
            llama_adapter_lora_free(victim.adapter);
        }
        lru_index_.erase(victim.path);
        lru_.pop_back();
    }
}

void LlamaEngine::rebuildSamplerLocked() {
    if (sampler_) {
        llama_sampler_free(sampler_);
        sampler_ = nullptr;
    }
    if (!vocab_) {
        return;
    }

    const llama_sampler_chain_params params = llama_sampler_chain_default_params();
    sampler_ = llama_sampler_chain_init(params);
    if (!sampler_) {
        throw std::runtime_error("failed to create sampler chain");
    }

    if (!grammar_.empty()) {
        llama_sampler* grammar = llama_sampler_init_grammar(vocab_, grammar_.c_str(), kGrammarRoot);
        if (!grammar) {
            llama_sampler_free(sampler_);
            sampler_ = nullptr;
            throw std::runtime_error("failed to parse GBNF grammar");
        }
        llama_sampler_chain_add(sampler_, grammar);
    }

    // Grammar runs first so top-k cannot drop the only legal token.
    // temperature <= 0 keeps a single max logit, which makes dist greedy.
    if (sampling_.top_k > 0) {
        llama_sampler_chain_add(sampler_, llama_sampler_init_top_k(sampling_.top_k));
    }
    llama_sampler_chain_add(sampler_, llama_sampler_init_top_p(sampling_.top_p, 1));
    llama_sampler_chain_add(sampler_, llama_sampler_init_temp(sampling_.temperature));
    llama_sampler_chain_add(sampler_, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
}

void LlamaEngine::decodeLocked(const llama_token* tokens, int32_t n_tokens, llama_pos pos0, bool is_decode_step) {
    if (n_tokens <= 0) {
        throw std::runtime_error("decode called with no tokens");
    }
    cartridge_ec_set_phase(is_decode_step ? CARTRIDGE_EC_PHASE_DECODE : CARTRIDGE_EC_PHASE_PREFILL);

    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(ctx_));
    int32_t offset = 0;
    while (offset < n_tokens) {
        if (cancel_.load(std::memory_order_relaxed)) {
            throw GenerationCancelled();
        }

        int32_t chunk = n_tokens - offset;
        if (chunk > n_batch) {
            chunk = n_batch;
        }

        llama_batch_ext_clear(batch_);
        for (int32_t i = 0; i < chunk; ++i) {
            const int32_t index = llama_batch_ext_add_token(batch_, 0, tokens[offset + i]);
            if (index < 0) {
                throw std::runtime_error("llama_batch_ext_add_token failed");
            }
            const llama_pos pos = pos0 + offset + i;
            if (!llama_batch_ext_set_pos(batch_, index, &pos)) {
                throw std::runtime_error("llama_batch_ext_set_pos failed");
            }
        }

        const bool last_chunk = offset + chunk == n_tokens;
        if (last_chunk && !llama_batch_ext_set_output_logits(batch_, chunk - 1, true)) {
            throw std::runtime_error("llama_batch_ext_set_output_logits failed");
        }

        const int32_t rc = llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch_);
        if (rc == 2 || cancel_.load(std::memory_order_relaxed)) {
            throw GenerationCancelled();
        }
        if (rc != 0) {
            throw std::runtime_error("llama_process failed with code " + std::to_string(rc));
        }
        offset += chunk;
    }
}

std::vector<llama_token> LlamaEngine::tokenizeLocked(const std::string& text) const {
    const int32_t guessed = llama_tokenize(
        vocab_,
        text.data(),
        static_cast<int32_t>(text.size()),
        nullptr,
        0,
        /*add_special=*/true,
        /*parse_special=*/true);
    if (guessed == 0 || guessed == INT32_MIN) {
        throw std::runtime_error("tokenization failed");
    }

    const int32_t needed = guessed < 0 ? -guessed : guessed;
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    const int32_t written = llama_tokenize(
        vocab_,
        text.data(),
        static_cast<int32_t>(text.size()),
        tokens.data(),
        needed,
        true,
        true);
    if (written < 0) {
        throw std::runtime_error("tokenization failed");
    }
    tokens.resize(static_cast<size_t>(written));
    if (tokens.empty()) {
        throw std::runtime_error("prompt tokenized to zero tokens");
    }
    return tokens;
}

std::string LlamaEngine::pieceOfLocked(llama_token token) const {
    char stack[128];
    const int32_t count = llama_token_to_piece(vocab_, token, stack, sizeof(stack), 0, false);
    if (count >= 0) {
        return std::string(stack, stack + count);
    }

    std::string buffer(static_cast<size_t>(-count), '\0');
    const int32_t written = llama_token_to_piece(
        vocab_, token, buffer.data(), static_cast<int32_t>(buffer.size()), 0, false);
    if (written < 0) {
        throw std::runtime_error("llama_token_to_piece failed");
    }
    buffer.resize(static_cast<size_t>(written));
    return buffer;
}
