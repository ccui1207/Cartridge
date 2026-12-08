# Cartridge

**English** | [简体中文](README_zh.md)

> An on-device Android LLM engine built on `llama.cpp` — keep a single base model resident via `mmap` and hot-swap lightweight LoRA adapters as `.cartridge` archives in milliseconds.

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-111113?style=flat-square)
![Engine](https://img.shields.io/badge/Engine-llama.cpp%20%40%20dd3417bd-111113?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-111113?style=flat-square)

---

## Demo & Screenshots

<!-- Replace the image paths below after adding your screenshots to docs/ -->
| Chat | Settings | Model hub |
| :---: | :---: | :---: |
| ![Chat UI](docs/screenshot-chat.png) | ![Settings UI](docs/screenshot-settings.png) | ![Model hub](docs/screenshot-catalog.png) |

---

## Core Architecture

Running multiple specialized LLMs on mobile typically requires reloading multi-gigabyte weights or maintaining separate base models. **Cartridge** decouples the foundation model from task-specific capabilities:

* **Resident Base Model (`mmap`)**: Loads a single GGUF base model once and keeps its memory mapping address intact across adapter switches and lifecycle transitions.
* **Millisecond LoRA Hot-Swapping**: Dynamically mounts and swaps LoRA adapters (`llama_set_adapters_lora`) in **4–12 ms** without restarting the process or re-reading base weights.
* **SHA-256 Base Binding**: Every `.cartridge` archive declares its target `base_model_sha256`. The engine verifies the checksum against the loaded base model before mounting and rejects mismatched adapters.
* **Constrained Structured Output (GBNF)**: Cartridges can bundle an optional `grammar.gbnf` file alongside per-adapter sampling parameters (`temperature`, `system_prompt`) to enforce strict output schemas such as JSON.
* **Optional Multimodal Vision (`mtmd`)**: Integrates `llama.cpp`'s `mtmd` module (`mmproj.gguf`) for on-device image understanding. Selected images are downscaled on a background thread (max edge `672px`, JPEG 85%) prior to encoding.
* **Offline-First Workspace**:
  * **Session-Linked Cartridges**: Multi-turn chat history persisted locally via Room; switching sessions automatically hot-swaps to the session's bound cartridge.
  * **Cold-Start Restoration**: Automatically restores the last used base model, `mmproj.gguf`, and active cartridge on app launch.
  * **Custom Cartridge Naming**: Local alias overrides stored independently without modifying `.cartridge` archives or breaking checksums.
  * **Optional Web Search**: Offline by default. The **WEB SEARCH** switch in Settings fetches concise snippets via **Tavily** or a self-hosted **SearXNG** instance before a reply.
* **Same-Session KV Reuse** — Later turns reuse the matching KV prefix and prefill the remaining tokens. Trimming the chat history can shorten the reusable prefix. The telemetry capsule shows time to first token.
* **CPU Thread Choice** — Settings offers 2, 4, 6, or 8 threads. Changing the thread count rebuilds `llama_context` and leaves the mapped base weights in place.
* **Vulkan GPU Backend (Beta)** — CPU is the default. On supported builds and devices, Settings offers **CPU** and **Vulkan Beta** side by side. The vision projector runs on CPU with either inference backend.
* **Model Hub** — Open it from the model name in the header. Import a local `.gguf`, choose the download order (**Auto**, **ModelScope**, or **HF**), or paste a public ModelScope / Hugging Face link. A matching `mmproj` is selected by default when a link provides one. Downloads continue in the background through Android's `dataSync` foreground service, with progress and a cancel action in the notification.
* **Current Model** — The `CURRENT MODEL` card shows the active base, modality, size, SHA-256 prefix, and mounted cartridge. Catalog reuse requires an exact SHA-256 match. The hub supports single-file GGUF imports only.
* **Realtime Voice Stage** — The header microphone imports a voice model. When the loaded model is already a realtime voice model, the same button opens the stage for live captions, streaming speech playback, and manual interruption. On-device ASR requires an available system offline speech pack for the selected language. When unavailable, Cartridge falls back to the system ASR, which may need Internet access. Playback uses an installed local TTS voice.

---

## On-Device Benchmarks (Google Pixel 9)

Earlier CPU measurements on Google Pixel 9 (Tensor G4, `arm64-v8a` NDK build).

| Metric | Measurement | Notes |
| :--- | :--- | :--- |
| **Adapter Hot-Swap Latency** | **4 – 12 ms** | Pure base → Adapter A → Adapter B → Adapter A (`9 / 5 / 9 ms`) |
| **Memory Stability (Stress)** | **6,422 – 6,446 MiB** VmRSS | 15 consecutive swaps + 3 background round-trips; ended 12.3 MiB lower than start |
| **3B `Q4_K_M` Footprint** | **~2,865 MiB** VmRSS | ~55% lower RSS compared to higher-precision test weights |
| **3B `Q4_K_M` Decode Speed** | **~5.7 tok/s** | Offline generation on device CPU |

A separate Pixel 9 comparison used the same local Qwen2.5-3B-Instruct `Q4_K_M` base and the same prompt in a fresh text conversation for each backend.

| Backend | First token | Decode speed |
| :--- | ---: | ---: |
| CPU (4 threads) | 892 ms | 7.06 tok/s |
| Vulkan Beta (Mali-G715) | 2,861 ms | 7.56 tok/s |

The Vulkan run decoded slightly faster and took longer to produce the first token. These are single-run measurements. In a separate Vulkan check, switching Base → JSON cartridge → Base → JSON cartridge took 10, 11, and 8 ms, and the cartridge produced grammar-constrained JSON.

---

## The `.cartridge` Format

A `.cartridge` file is a standard ZIP archive containing a manifest, a LoRA adapter in GGUF format, and an optional GBNF grammar file:

```text
my-extractor.cartridge
├── manifest.json
├── adapter.gguf
└── grammar.gbnf        # optional
```

### Example `manifest.json`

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
  "sampling": {
    "temperature": 0.2,
    "top_p": 0.9
  }
}
```

`scale` and `sampling.top_p` are required. `grammar_file` is optional.

### Packing a Cartridge

Use `scripts/pack_cartridge.py` to compute the base model's SHA-256 and package your adapter:

```bash
python3 scripts/pack_cartridge.py \
  --id json-extractor \
  --name "JSON Extractor" \
  --base /path/to/base-model.gguf \
  --adapter /path/to/lora-adapter.gguf \
  --grammar /path/to/grammar.gbnf \
  --temperature 0.2 \
  --output dist/json-extractor.cartridge
```

The packer needs Python 3.11 or later. Load the base model and any matching `mmproj` from the model hub.

---

## Quick Start

1. Download [Cartridge-0.3.0-debug.apk](https://github.com/ccui1207/Cartridge/releases/download/v0.3.0/Cartridge-0.3.0-debug.apk) from [Releases](https://github.com/ccui1207/Cartridge/releases) and install it on an `arm64-v8a` Android device.
2. Tap the model name in the header to open the model hub, then import a local `.gguf` or a ModelScope / Hugging Face link.
3. *(Optional)* Load a matching `mmproj.gguf` from the same hub to enable image input.
4. After a base model is loaded, the header shows a cartridge chip. Tap it to import a `.cartridge` and hot-swap adapters. The gear opens Settings, which keeps three controls: CPU / Vulkan, thread count, and web search.

---

## Build from Source

### Prerequisites
* Android Studio / JDK 17+
* Android SDK & NDK (configured in `local.properties`)
* CMake 3.22+ & Ninja

### Clone & Build

Clone with `--recursive` so `third_party/llama.cpp` (pinned at `dd3417bd`) is initialized:

```bash
git clone --recursive https://github.com/ccui1207/Cartridge.git
cd Cartridge
```

Run unit tests and build the Debug APK. On Windows, use `gradlew.bat`.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Vulkan is optional and stays off unless a SDK is detected. Set `VULKAN_SDK`, or `vulkan.sdk.dir` / `vulkan.headers.dir` in `local.properties`. `glslc` may come from that SDK or the NDK `shader-tools`, and the build links the NDK `libvulkan.so`. Force it with `./gradlew :app:assembleDebug -PenableVulkan=true`, or keep the CPU build with `-PenableVulkan=false`.

### Optional Release Signing

`assembleRelease` builds without signing credentials by default. To sign a release APK locally, configure either `local.properties` or environment variables (ignored by Git):

```bash
export CARTRIDGE_KEYSTORE_PATH=/path/to/release.keystore
export CARTRIDGE_KEYSTORE_PASSWORD=your_store_password
export CARTRIDGE_KEY_ALIAS=your_key_alias
export CARTRIDGE_KEY_PASSWORD=your_key_password

./gradlew :app:assembleRelease
```

The same values can be written in untracked `local.properties` as `cartridge.keystore.path`, `cartridge.keystore.password`, `cartridge.key.alias`, and `cartridge.key.password`. Use forward slashes in a keystore path.

---

## Project Structure

```text
├── app/src/main/
│   ├── cpp/                 # JNI bridge & CMake build (links llama + mtmd, MTMD_VIDEO=OFF)
│   └── java/.../
│       ├── data/            # Room DB, ModelFiles, ChatImageStore, SessionRestore
│       ├── search/          # Optional Tavily & SearXNG client
│       └── ui/              # Jetpack Compose UI (chat/, catalog/, adaptive/, markdown/, drawer/, settings/, theme/)
├── cpp/                     # Core C++ LlamaEngine (mmap base, LoRA swap, GBNF, mtmd)
├── scripts/
│   └── pack_cartridge.py    # CLI packager with automatic base SHA-256 binding
└── third_party/
    └── llama.cpp/           # Pinned submodule @ dd3417bd
```

---

## License

Released under the [MIT License](LICENSE).
