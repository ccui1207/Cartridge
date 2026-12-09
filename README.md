# Cartridge

**English** | [简体中文](README_zh.md)

Run GGUF models on Android with `llama.cpp`. One base stays mapped, LoRA cartridges hot-swap in milliseconds, and every model you have loaded stays in the hub for one-tap switching. Offline by default.

**[Download the Android APK](https://github.com/ccui1207/Cartridge/releases)** · Android 8.0+ (`arm64-v8a`) · latest release **v0.4.2**

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-111113?style=flat-square)
![Engine](https://img.shields.io/badge/Engine-llama.cpp%20%40%20dd3417bd-111113?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-111113?style=flat-square)

---

## Screenshots

| Chat | Model hub | Model tuning |
| :---: | :---: | :---: |
| <img src="docs/screenshot-chat.png" alt="Chat" width="240"> | <img src="docs/screenshot-catalog.png" alt="Model hub" width="240"> | <img src="docs/screenshot-tuning.png" alt="Model tuning" width="240"> |

[Watch the v0.4.0 offline trial on Pixel 9 (54 s)](docs/trial-pixel9.mp4).

---

## Features

* **Resident base model** — The GGUF is mapped once with `mmap`. Adapter swaps and thread-count changes rebuild only `llama_context`, never the weights.
* **Fast LoRA cartridges** — `llama_set_adapters_lora` mounts and swaps adapters in **4–12 ms** without restarting the process.
* **Verified binding** — Each `.cartridge` declares `base_model_sha256`. Imports for a different base are rejected, and only cartridges bound to the loaded base are listed.
* **Local model library** — Every base you load stays on disk and in the hub. Tap to switch back, remove to delete the file. Later launches reopen the last base and land in chat; the first-run screen only appears when nothing was loaded before.
* **Any GGUF, inspected first** — Picking a file reads its GGUF header straight from the document picker and shows architecture, version, context length, chat template and shard count before anything is copied. Blocking problems are explained up front instead of failing after a multi-gigabyte copy.
* **Automatic prompt templates** — The model's own chat template is used first; when `llama.cpp` cannot render it, Cartridge falls back to Llama 3, Gemma, Mistral, Phi-3 or ChatML by architecture, and you can pin a template per model in Settings. Template stop markers never reach the chat.
* **Context and sampling per model** — The window follows `n_ctx_train` and phone memory (2K–8K, or override it), while temperature, top-p, top-k and max reply start from family defaults and stay adjustable under Settings → Model tuning.
* **Sharded and older GGUFs** — Select every `-00001-of-0000N` shard at once to import a split model; removing it deletes all shards. GGUF v2 files are accepted.
* **Structured output** — Cartridges can bundle a GBNF grammar (`grammar.gbnf`) and sampling settings to force valid JSON or another schema.
* **Vision** — Attach a matching `mmproj.gguf` for image input. Vision or audio capability is read from the projector metadata (`clip.projector_type` and encoder flags), not from the file name. Images are downscaled to a 672 px edge at JPEG 85% before encoding.
* **Offline workspace** — Room-backed sessions bound to cartridges, cold-start restore of the base, `mmproj` and cartridge, custom cartridge names, and optional Tavily / SearXNG search.
* **Realtime voice stage** — Live captions, streamed speech and barge-in for voice models. It uses the system ASR/TTS and explains what to install when a language pack is missing.
* **CPU or Vulkan** — CPU is the default. Builds with a Vulkan SDK expose **GPU · Vulkan** in Settings; the vision projector always runs on CPU.

---

## Benchmarks (Pixel 9, Tensor G4)

| Metric | Result | Notes |
| :--- | ---: | :--- |
| Adapter hot-swap | **4–12 ms** | Base → A → B → A measured at `9 / 5 / 9 ms` |
| Memory stability | **6,422–6,446 MiB** RSS | 15 consecutive swaps + 3 background round-trips |
| 3B `Q4_K_M` footprint | **~2,865 MiB** RSS | ~55% lower than higher-precision weights |
| 3B `Q4_K_M` decode | **~5.7 tok/s** | Offline CPU generation |
| CPU vs Vulkan | 892 ms / 7.06 tok/s · 2,861 ms / 7.56 tok/s | Same base and prompt, one run each; Vulkan decodes slightly faster but starts slower |

---

## The `.cartridge` format

A cartridge is a ZIP archive with a manifest, a GGUF LoRA adapter, and an optional grammar:

```text
my-extractor.cartridge
├── manifest.json
├── adapter.gguf
└── grammar.gbnf        # optional
```

```json
{
  "id": "json-extractor",
  "name": "JSON Extractor",
  "version": "0.1.0",
  "base_model_sha256": "916b85ea...",
  "adapter_file": "adapter.gguf",
  "grammar_file": "grammar.gbnf",
  "scale": 1.0,
  "system_prompt": "Extract entities into valid JSON.",
  "sampling": { "temperature": 0.2, "top_p": 0.9 }
}
```

`scale` and `sampling.top_p` are required; `grammar_file` and `system_prompt` are optional. A text cartridge may also request the math or chat shell with `"interface": "math"` or `"interface": "chat"`.

Pack one with Python 3.11+ (the script hashes the base for you):

```bash
python3 scripts/pack_cartridge.py \
  --id json-extractor --name "JSON Extractor" \
  --base /path/to/base-model.gguf --adapter /path/to/lora-adapter.gguf \
  --grammar /path/to/grammar.gbnf --temperature 0.2 \
  --output dist/json-extractor.cartridge
```

---

## Quick start

1. Install the APK (v0.4.2+) or [build from source](#build-from-source).
2. Download the recommended Qwen2.5-3B (~2 GB) from the first-launch screen, or import a local GGUF.
3. Turn on airplane mode and send a message. Switch models from the hub at any time; a loaded model is never deleted. Later launches restore the last model and open the chat directly.

To use your own model, open the hub from the model name and pick a local `.gguf` or paste a ModelScope / Hugging Face link. Add a matching `mmproj.gguf` for image input, and import `.cartridge` files from the cartridge chip.

If something breaks, open an issue with your device, Android version and the step you reached: [GitHub Issues](https://github.com/ccui1207/Cartridge/issues).

---

## Build from source

Requires JDK 17+, Android SDK/NDK (set `sdk.dir` in `local.properties`), CMake 3.22+ and Ninja. Clone with submodules:

```bash
git clone --recursive https://github.com/ccui1207/Cartridge.git
cd Cartridge
./gradlew :app:testDebugUnitTest :app:assembleDebug   # gradlew.bat on Windows
```

Vulkan is optional and off unless an SDK is detected. Point `VULKAN_SDK` at an SDK, or set `vulkan.sdk.dir` / `vulkan.headers.dir` in `local.properties`; the build needs `vulkan.hpp`, `glslc` and a host C/C++ compiler. Force it with `-PenableVulkan=true` or keep CPU with `-PenableVulkan=false`.

Release signing is optional. Provide the keystore through environment variables or untracked `local.properties`:

```bash
export CARTRIDGE_KEYSTORE_PATH=/path/to/release.keystore
export CARTRIDGE_KEYSTORE_PASSWORD=store_password
export CARTRIDGE_KEY_ALIAS=key_alias
export CARTRIDGE_KEY_PASSWORD=key_password
./gradlew :app:assembleRelease
```

The same values go in `local.properties` as `cartridge.keystore.path`, `cartridge.keystore.password`, `cartridge.key.alias` and `cartridge.key.password`.

---

## Project structure

```text
├── app/src/main/
│   ├── cpp/                 # JNI bridge and CMake build (links llama + mtmd)
│   └── java/.../
│       ├── data/            # Room DB, ModelFiles, ModelLibrary, voice and download code
│       ├── search/          # Optional Tavily / SearXNG client
│       └── ui/              # Compose UI (chat, catalog, adaptive, settings, ...)
├── cpp/                     # LlamaEngine: mmap base, LoRA swap, GBNF, mtmd
├── scripts/pack_cartridge.py
└── third_party/llama.cpp/   # Pinned submodule @ dd3417bd
```

---

## License

Released under the [MIT License](LICENSE).
