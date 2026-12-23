// CPU smoke test for the actual switch and prefill paths, using the two demo cards.
// Compile together with cpp/LlamaEngine.cpp, adding -Iscripts/native -Icpp and
// llama.cpp's include, ggml/include and tools/mtmd directories. Link llama and ggml.
// Run: probe_switch BASE.gguf ISSUE/adapter.gguf ISSUE/grammar.gbnf SENTIMENT/adapter.gguf SENTIMENT/grammar.gbnf
#include "LlamaEngine.h"
#include "mtmd-helper.h"
#include <android/log.h>

#include <cstdarg>
#include <cstdio>
#include <stdexcept>

// This test exercises text inference only. No vision library or projector is required.
mtmd_context_params mtmd_context_params_default() { return {}; }
mtmd_context* mtmd_init_from_file(const char*, const llama_model*, mtmd_context_params) { return nullptr; }
void mtmd_free(mtmd_context*) {}
bool mtmd_support_vision(const mtmd_context*) { return false; }
const char* mtmd_default_marker() { return nullptr; }
const char* mtmd_get_marker(const mtmd_context*) { return nullptr; }
mtmd_helper_init_opt mtmd_helper_init_opt_default() { return {}; }
mtmd_helper_bitmap_wrapper mtmd_helper_bitmap_init_from_file(const mtmd_context*, const char*, bool,
                                                            mtmd_helper_init_opt) { return {}; }
void mtmd_helper_video_free(mtmd_helper_video*) {}
void mtmd_bitmap_free(mtmd_bitmap*) {}
mtmd_input_chunks* mtmd_input_chunks_init() { return nullptr; }
void mtmd_input_chunks_free(mtmd_input_chunks*) {}
int32_t mtmd_tokenize(const mtmd_context*, mtmd_input_chunks*, const mtmd_input_text*,
                      const mtmd_bitmap* const*, size_t) { return -1; }
int32_t mtmd_helper_eval_chunks(mtmd_context*, llama_context*, const mtmd_input_chunks*, llama_pos,
                                llama_seq_id, int32_t, bool, llama_pos*) { return -1; }

static int matched = -1;
static int total = -1;
int __android_log_print(int, const char*, const char* format, ...) {
    va_list args;
    va_start(args, format);
    char line[256];
    int n = std::vsnprintf(line, sizeof(line), format, args);
    va_end(args);
    std::sscanf(line, "KV prefix match: n_past=%d / total=%d", &matched, &total);
    return n;
}

static void require(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}

int main(int argc, char** argv) try {
    require(argc == 6, "expected base model, issue adapter and grammar, sentiment adapter and grammar");
    llama_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
    auto& engine = LlamaEngine::instance();
    engine.loadBaseModel(argv[1]);
    SamplingParams params;
    params.temperature = 0;
    params.max_tokens = 1;
    const std::string first = "After the update the gallery crashes every time.";
    const std::string second = "After the update the gallery never works.";
    std::string prompt = first;
    auto turn = [&](const char* name, int session, bool reuse) {
        matched = total = -1;
        std::string answer;
        engine.generateStream(prompt, params, [&](const std::string& token) {
            answer += token;
            return true;
        }, session, "");
        std::printf("%s: matched=%d/%d output=%s\n", name, matched, total, answer.c_str());
        require(total > 0 && (reuse ? matched > 0 : matched == 0), name);
        return answer;
    };
    turn("cold", 1, false);
    engine.switchCartridge("", 1, argv[3]);
    turn("base with grammar", 1, true);
    engine.switchCartridge(argv[2], 1, argv[3]);
    params.max_tokens = 12;
    turn("mount", 1, false);
    engine.switchCartridge(argv[2], 1, argv[5]);
    prompt = second;
    auto label = turn("same adapter, new grammar", 1, true);
    require(matched < total, "reused a changed suffix");
    require(label == R"({"label":"positive"})" || label == R"({"label":"negative"})" ||
            label == R"({"label":"neutral"})", "new grammar not active");
    // On quantized CPUs, full and split prefill can give different greedy labels
    // for this raw prompt. Keep both visible and compare like-for-like KV paths.
    turn("cold replay", 7, false);
    prompt = first;
    turn("control first prompt", 0, false);
    prompt = second;
    require(label == turn("control without switching", 0, true), "switch changed warm output");
    params.max_tokens = 1;
    engine.switchCartridge(argv[2], 1, "");
    turn("grammar removed", 0, true);
    engine.switchCartridge(argv[2], 1, argv[3]);
    turn("other session", 2, false);
    engine.switchCartridge(argv[2], 0.5f, argv[3]);
    turn("new scale", 2, false);
    engine.switchCartridge(argv[4], 0.5f, argv[3]);
    turn("new adapter", 2, false);
    engine.cancel();
    engine.switchCartridge(argv[4], 0.5f, argv[5]);
    turn("dirty cache", 2, false);
    bool failed = false;
    try {
        engine.switchCartridge(argv[4], 0.5f, std::string(argv[5]) + ".missing");
    } catch (const std::runtime_error&) {
        failed = true;
    }
    require(failed, "missing grammar should fail");
    engine.switchCartridge(argv[4], 0.5f, argv[3]);
    turn("after failed switch", 2, false);
    engine.switchCartridge("", 1, "");
    turn("eject", 2, false);
    bool switched = false;
    engine.generateStream(prompt, params, [&](const std::string&) {
        engine.switchCartridge("", 1, argv[3]);
        switched = true;
        return true;
    }, 2, "");
    require(switched, "no token callback");
    turn("switch during callback", 2, false);
    engine.switchCartridge("", 1, argv[5]);
    turn("anonymous session", -1, false);
    engine.switchCartridge("", 1, argv[3]);
    turn("after anonymous session", 2, false);

    // Compare full and split prefill with the bundled sentiment task settings.
    const auto render = [&](const std::string& text) {
        return engine.applyChatTemplate({
            {"system", "Classify the latest message's sentiment as positive, neutral or negative. "
                       "Use neutral for factual statements. Return only JSON: {\"label\":\"positive|neutral|negative\"}."},
            {"user", text},
        });
    };
    engine.switchCartridge(argv[4], 0.25f, "");
    prompt = render(first);
    turn("template first prompt", 3, false);
    engine.switchCartridge(argv[4], 0.25f, argv[5]);
    prompt = render(first + " So frustrating!");
    params.max_tokens = 12;
    auto warm = turn("template with new grammar", 3, true);
    require(warm == turn("template cold replay", 4, false), "template greedy results differ");
    return 0;
} catch (const std::exception& error) {
    std::fprintf(stderr, "FAIL: %s\n", error.what());
    return 1;
}
