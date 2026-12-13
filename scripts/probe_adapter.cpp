// CPU smoke test for hot swapping the demo LoRAs on a single llama.cpp context.
#include "llama.h"

#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

static void require(bool condition, const char * message) {
    if (!condition) throw std::runtime_error(message);
}

static void probe(llama_model * model, llama_context * ctx, char ** args) {
    std::ifstream input(args[1], std::ios::binary);
    const std::string prompt(std::istreambuf_iterator<char>{input}, {});
    require(!prompt.empty(), "missing prompt");
    const auto * vocab = llama_model_get_vocab(model);
    std::vector<llama_token> tokens(512);
    int n = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), tokens.size(), true, true);
    require(n > 0, "invalid prompt or prompt too long");
    llama_token label;
    require(llama_tokenize(vocab, args[2], std::strlen(args[2]), &label, 1, false, false) == 1,
            "expected a single-token label");
    float scale = std::stof(args[3]);
    std::unique_ptr<llama_adapter_lora, decltype(&llama_adapter_lora_free)> adapter(
        llama_adapter_lora_init(model, args[0]), llama_adapter_lora_free);
    require(adapter != nullptr, "cannot load adapter");
    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(
        llama_batch_ext_init(ctx), llama_batch_ext_free);
    require(batch != nullptr, "cannot allocate batch");
    for (llama_pos pos = 0; pos < n; ++pos) {
        const auto index = llama_batch_ext_add_token(batch.get(), 0, tokens[pos]);
        require(index >= 0 && llama_batch_ext_set_pos(batch.get(), index, &pos), "invalid batch");
    }
    require(llama_batch_ext_set_output_logits(batch.get(), n - 1, true), "missing output");
    auto score = [&](bool enabled) {
        llama_memory_clear(llama_get_memory(ctx), true);
        auto * active = adapter.get();
        require(llama_set_adapters_lora(ctx, &active, enabled ? 1 : 0, &scale) == 0, "switch failed");
        require(llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) == 0, "decode failed");
        const auto * logits = llama_get_logits_ith(ctx, -1);
        require(logits && std::isfinite(logits[label]), "invalid logit");
        return logits[label];
    };
    const float base = score(false);
    const float mounted = score(true);
    const float restored = score(false);
    std::printf("%s: %g -> %g -> %g\n", args[2], base, mounted, restored);
    require(std::abs(base - mounted) > 1e-3f, "adapter had no measurable effect");
    require(std::abs(base - restored) < 1e-4f, "base logits did not recover");
}

int main(int argc, char ** argv) {
    if (argc < 6 || (argc - 2) % 4 != 0) {
        std::fprintf(stderr, "usage: probe_adapter BASE [ADAPTER PROMPT_FILE LABEL SCALE]...\n");
        return 2;
    }
    llama_backend_init();
    int result = 0;
    try {
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
            llama_model_load_from_file(argv[1], mp), llama_model_free);
        require(model != nullptr, "cannot load model");
        auto cp = llama_context_default_params();
        cp.n_ctx = 512;
        cp.n_threads = cp.n_threads_batch = 6;
        std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
            llama_init_from_model(model.get(), cp), llama_free);
        require(ctx != nullptr, "cannot create context");
        for (int i = 2; i < argc; i += 4) probe(model.get(), ctx.get(), argv + i);
    } catch (const std::exception & error) {
        std::fprintf(stderr, "%s\n", error.what());
        result = 1;
    }
    llama_backend_free();
    return result;
}
