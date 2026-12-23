# Cartridge

**English** | [简体中文](README_zh.md)

Run GGUF models offline on Android. Tap the model name to open Control Center. Switch models to change the layout, or swap LoRA cartridges while the base stays loaded.

**[Download Cartridge v0.5.2 for Android (.apk)](https://github.com/ccui1207/Cartridge/releases/download/v0.5.2/Cartridge-0.5.2-debug.apk)** · Android 8.0+ · arm64-v8a

This debug-signed test build includes CPU and Vulkan backends and two LoRA cartridges. Install it over the v0.5.1 GitHub APK to keep your models and conversations. Download the recommended base (~2.1 GB) separately or import your own GGUF.

[Release notes and SHA-256](https://github.com/ccui1207/Cartridge/releases/tag/v0.5.2) · [All versions](https://github.com/ccui1207/Cartridge/releases) · [Build from source](#build-from-source)

**New in v0.5.2**

- CPU loading skips full weight repacking and eager prefetch once the GGUF files total 3 GiB or one third of device RAM, whichever comes first. This saves memory but may slow generation. Models at least as large as device RAM fall back from Vulkan to CPU.
- Changing only the output grammar can reuse matching text in the same conversation. Switching LoRA weights or scale clears the KV cache.

## One input, two cartridges

[Watch the 18-second Pixel 9 demo](docs/pixel9-lora-swap.mp4) · Qwen2.5-3B Instruct Q4_K_M · CPU · v0.5.0

1. Download Qwen2.5-3B Instruct Q4_K_M (~2.1 GB) on first launch. You can disconnect after verification.
2. Tap the model name, open **Cartridges**, select **Issue triage**, tap the example and send it. Switch to **Sentiment** and send the same example.
3. Select **Return to base model** to resume chat. Each base and cartridge pair restores its own conversation.

For “After the update the gallery crashes every time. So frustrating!” the outputs were `{"label":"bug"}` and `{"label":"negative"}`. On desktop CPU, mounting changed target token scores and ejecting restored them. The base with the same prompt and grammar also passed every example. [Reproduce the checks and review limitations](scripts/demo-cartridges.md).

On a Pixel 9, the Chinese example returned `bug` with Issue triage and `negative` with Sentiment. Time from send to first visible token was 3.89 s and 3.79 s respectively (one run each). Individual native adapter calls took 11–21 ms, excluding installation, UI updates and generation.

Switching to LFM2.5-Audio opened the voice screen automatically. Switching back and restarting restored the Qwen conversation and cartridge. This verified screen routing and restoration only. Native audio generation and GPU speed were not tested.

## Bring your own model

- Import a local GGUF, select all shards together, or paste a Hugging Face or ModelScope link. Cartridges require an exact base SHA-256 match.
- Chat, math and voice layouts adapt to model capabilities. Vision requires a matching projector. Android speech services may use the network. Optional web search sends queries to your provider.
- CPU is the default. Vulkan builds offer GPU on supported devices. The interface follows the system language with English and Chinese available.

## The `.cartridge` format

**v0.5.1** supports cartridge schema v1. Both bundled examples open in the classification view. Unversioned cartridges still work.

For a text classifier, pass `--interface classification --labels '["bug","feature","question"]' --grammar grammar.gbnf` to the packer. It writes `"schema_version": 1`, `"interface": "classification"` and the `labels` array to the manifest. Provide 2–12 distinct labels of 1–32 characters. The grammar should emit one object such as `{"label":"bug"}`. Unknown labels and malformed outputs remain visible for inspection.

The classification view sends only the current entry and system prompt to the model. Earlier entries stay in local history and web search is disabled for this view. Vision and voice take priority. Other text cartridges may select `--interface chat` or `--interface math`, or omit it to follow the model.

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

To support a model with an existing layout, add its GGUF detection rule in [ModelModalityDetector.kt](app/src/main/java/dev/cartridge/data/modality/ModelModalityDetector.kt). To add a page, register its matching rule, composer and history limit in [ModalityPolicy.kt](app/src/main/java/dev/cartridge/ui/adaptive/ModalityPolicy.kt) under `ChatShell`, then implement the layout in [ModelContent.kt](app/src/main/java/dev/cartridge/ui/adaptive/ModelContent.kt). Keep each modality’s default page after its specialized pages.

```text
├── app/src/main/
│   ├── cpp/                 # JNI bridge and CMake build (links llama + mtmd)
│   └── java/.../
│       ├── data/            # Room DB, ModelFiles, ModelLibrary, voice and download code
│       ├── runtime/         # Model, backend and cartridge switching, rollback and capability detection
│       ├── search/          # Optional Tavily / SearXNG client
│       └── ui/              # Compose UI (chat, catalog, adaptive, settings, ...)
├── cpp/                     # LlamaEngine: mmap base, LoRA swap, GBNF, mtmd
├── scripts/pack_cartridge.py
└── third_party/llama.cpp/   # Pinned submodule @ dd3417bd
```

---

## License

Code is [MIT licensed](LICENSE). The recommended base and demo adapters are for non-commercial research and evaluation under the [Qwen Research License](app/src/main/assets/licenses/QWEN-LICENSE.txt). See the [attribution notice](app/src/main/assets/licenses/Notice).
