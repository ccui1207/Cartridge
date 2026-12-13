# Reproduce the bundled LoRA demo

The [two cartridges](../app/src/main/assets/cartridges) use
[Qwen2.5-3B-Instruct](https://huggingface.co/Qwen/Qwen2.5-3B-Instruct). The
[Qwen Research License](../app/src/main/assets/licenses/QWEN-LICENSE.txt)
limits these examples to non-commercial research and evaluation. Both archives
include the license and [Notice](../app/src/main/assets/licenses/Notice).

## Try the same input twice

Load the recommended [Q4_K_M GGUF](https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/blob/main/qwen2.5-3b-instruct-q4_k_m.gguf).
Its SHA-256 is `626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d`.
Mount each card and send this message in a fresh conversation with default settings.

> After the update the gallery crashes every time. So frustrating!

| Card | Allowed labels | Example output |
| --- | --- | --- |
| Issue triage | bug, feature, question | `{"label":"bug"}` |
| Sentiment | positive, neutral, negative | `{"label":"negative"}` |

The system prompt specifies the task. A GBNF grammar limits the output to one
JSON label. Each adapter changes the final MLP down projection using two FP16
matrices of rank 8. The base model stays separate.

## Check the shipped files on a computer

Use Python 3.11 and the pinned llama.cpp submodule. The commands below use
PowerShell, Ninja and MinGW. Set `$base` to your local GGUF path.

```powershell
git submodule update --init --recursive
$base = "D:/models/qwen2.5-3b-instruct-q4_k_m.gguf"
$build = "build/demo"
cmake -S third_party/llama.cpp -B $build -G Ninja -DCMAKE_BUILD_TYPE=Release `
    "-DCMAKE_CXX_FLAGS=-D_WIN32_WINNT=0x0A00" -DBUILD_SHARED_LIBS=OFF -DGGML_OPENMP=OFF `
    -DGGML_NATIVE=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF `
    -DLLAMA_BUILD_MTMD=OFF -DLLAMA_BUILD_UI=OFF -DLLAMA_BUILD_EXAMPLES=OFF
cmake --build $build --target llama-completion
python scripts/demo_cartridges.py $base check "$build/bin/llama-completion.exe"
```

The check runs six labeled examples and the same crash report in two languages
per card. It holds the prompt, grammar and greedy decoding fixed while toggling
the weights. Desktop CPU results on the recommended GGUF were as follows.

| Card | Prompt + grammar only | Prompt + grammar + LoRA at 0.25 |
| --- | --- | --- |
| Issue triage | 8/8 | 8/8 |
| Sentiment | 8/8 | 8/8 |

At scale 1, Issue triage classified “在哪里关闭通知？” as a feature request
instead of a question, giving 7/8. We chose 0.25 after observing that failure.
Use `--scale 1` on the check command to reproduce it. These development examples
show that the cards work on this setup. They do not establish an accuracy gain.

### Verify the weight switch directly

The optional probe loads the base once, clears the KV cache between runs, and
reads the target token's raw logit after the JSON label prefix on the Chinese
crash example. It bypasses sampling. A passing run requires the score to change
on mount and recover on eject.

```powershell
g++ -std=c++17 -O2 "-Ithird_party/llama.cpp/include" "-Ithird_party/llama.cpp/ggml/include" `
    scripts/probe_adapter.cpp -o "$build/probe_adapter.exe" "$build/src/libllama.a" `
    "$build/ggml/src/ggml.a" "$build/ggml/src/ggml-cpu.a" "$build/ggml/src/ggml-base.a" -lws2_32
python scripts/demo_cartridges.py $base probe "$build/probe_adapter.exe"
```

| Token | Base | Mounted | Ejected |
| --- | --- | --- | --- |
| bug | 43.2902 | 44.4745 | 43.2902 |
| negative | 52.1181 | 52.7972 | 52.1181 |

These are CPU measurements on Windows with llama.cpp `dd3417b`. Other builds
can give slightly different values.

## Train and package your own copies

Set `$hf` to the full local Hugging Face checkpoint and use a fresh output
directory. The [training and check examples](demo_cartridges.py) are small,
handwritten English and Chinese sets. Each task uses 36 training examples.
The [training script](train_demo_adapters.py) freezes Qwen, caches activations
at the label position, and fits a low-rank update over the three label logits
for 40 AdamW steps. The check examples stay out of the gradient updates.

```powershell
$hf = "D:/models/Qwen2.5-3B-Instruct"
python -m pip install -r third_party/llama.cpp/requirements/requirements-convert_lora_to_gguf.txt
python scripts/train_demo_adapters.py $hf "$build/trained"
python scripts/demo_cartridges.py $base pack $hf "$build/trained" "$build/cards"
python scripts/demo_cartridges.py $base check "$build/bin/llama-completion.exe" --cards "$build/cards"
```
