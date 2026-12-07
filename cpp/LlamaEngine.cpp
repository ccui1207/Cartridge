#include "LlamaEngine.h"

#include "mtmd.h"
#include "mtmd-helper.h"

#include <chrono>
#include <cstdint>
#include <cstdio>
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

int32_t defaultThreadCount() {
    const unsigned cores = std::thread::hardware_concurrency();
    if (cores == 0) {
        return 4;
    }
    if (cores > 6) {
        return 6;
    }
    return static_cast<int32_t>(cores);
}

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

void LlamaEngine::loadBaseModel(const std::string& path) {
    cancel_.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lock(mu_);
    if (path.empty()) {
        throw std::runtime_error("model path is empty");
    }
    if (model_ && path == model_path_) {
        return;
    }

    releaseLocked();
    llama_backend_init();
    backend_ready_ = true;

    try {
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        model_params.load_mode = LLAMA_LOAD_MODE_MMAP;

        model_ = llama_model_load_from_file(path.c_str(), model_params);
        if (!model_) {
            throw std::runtime_error("failed to mmap base model: " + path);
        }

        const int32_t threads = defaultThreadCount();
        llama_context_params context_params = llama_context_default_params();
        context_params.n_ctx = kContextTokens;
        context_params.n_batch = kBatchTokens;
        context_params.n_ubatch = kBatchTokens;
        context_params.n_threads = threads;
        context_params.n_threads_batch = threads;

        ctx_ = llama_init_from_model(model_, context_params);
        if (!ctx_) {
            throw std::runtime_error("failed to create llama_context");
        }

        vocab_ = llama_model_get_vocab(model_);
        if (!vocab_) {
            throw std::runtime_error("base model has no vocabulary");
        }

        batch_ = llama_batch_ext_init(ctx_);
        if (!batch_) {
            throw std::runtime_error("failed to create llama_batch_ext");
        }

        llama_set_abort_callback(ctx_, &LlamaEngine::abortCallback, &cancel_);
        model_path_ = path;
        rebuildSamplerLocked();
        ++epoch_;
    } catch (...) {
        releaseLocked();
        throw;
    }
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
    clearKvLocked();
    rebuildSamplerLocked();
    ++epoch_;
    cancel_.store(false, std::memory_order_relaxed);

    const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - started);
    last_switch_ms_.store(elapsed.count(), std::memory_order_relaxed);
    return elapsed.count();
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
    if (!model_) {
        throw std::runtime_error("base model is not loaded");
    }
    if (turns.empty()) {
        throw std::runtime_error("chat is empty");
    }

    const char* tmpl = llama_model_chat_template(model_, nullptr);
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
    params.use_gpu = false;
    params.n_threads = defaultThreadCount();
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
            generating_ = false;
        }
    };

    try {
        clearKvLocked();
        llama_sampler_reset(sampler_);

        const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(ctx_));
        llama_pos n_past = 0;
        if (!image_path.empty()) {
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
            const std::vector<llama_token> prompt_tokens = tokenizeLocked(prompt);
            if (static_cast<int32_t>(prompt_tokens.size()) >= n_ctx) {
                throw std::runtime_error("prompt exceeds context length");
            }
            decodeLocked(prompt_tokens.data(), static_cast<int32_t>(prompt_tokens.size()), 0);
            n_past = static_cast<llama_pos>(prompt_tokens.size());
        }
        if (n_past < 0 || static_cast<int32_t>(n_past) >= n_ctx) {
            throw std::runtime_error("prompt exceeds context length");
        }

        const auto started = std::chrono::steady_clock::now();
        int32_t generated = 0;
        bool stopped = false;
        std::string pending;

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
            return keep && ctx_ && epoch_ == epoch &&
                   !cancel_.load(std::memory_order_relaxed);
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
            const double seconds = std::chrono::duration<double>(
                std::chrono::steady_clock::now() - started).count();
            if (seconds > 0.0) {
                tokens_per_sec_.store(static_cast<float>(generated / seconds), std::memory_order_relaxed);
            }

            if (!emit(false)) {
                stopped = true;
                break;
            }

            decodeLocked(&token, 1, n_past);
            ++n_past;
        }

        if (!stopped && ctx_ && epoch_ == epoch) {
            emit(true);
        }
        finish();
    } catch (const GenerationCancelled&) {
        finish();
    } catch (...) {
        finish();
        throw;
    }
}

void LlamaEngine::cancel() {
    cancel_.store(true, std::memory_order_relaxed);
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
    vocab_ = nullptr;
    freeVisionLocked();
    if (model_) {
        llama_model_free(model_);
        model_ = nullptr;
    }
    if (backend_ready_) {
        llama_backend_free();
        backend_ready_ = false;
    }

    model_path_.clear();
    mmproj_path_.clear();
    mounted_path_.clear();
    grammar_.clear();
    mounted_scale_ = 0.0f;
    sampling_ = {};
    last_switch_ms_.store(0, std::memory_order_relaxed);
    tokens_per_sec_.store(0.0f, std::memory_order_relaxed);
    cancel_.store(false, std::memory_order_relaxed);
}

void LlamaEngine::clearAdaptersLocked() {
    if (ctx_) {
        llama_set_adapters_lora(ctx_, nullptr, 0, nullptr);
    }
    mounted_path_.clear();
    mounted_scale_ = 0.0f;
}

void LlamaEngine::clearKvLocked() {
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

void LlamaEngine::decodeLocked(const llama_token* tokens, int32_t n_tokens, llama_pos pos0) {
    if (n_tokens <= 0) {
        throw std::runtime_error("decode called with no tokens");
    }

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
