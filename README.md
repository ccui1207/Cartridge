# Cartridge

Source: <https://github.com/ccui1207/Cartridge>

Cartridge is an offline-first Android chat app with a light and dark Compose interface. It memory-maps one local GGUF base model and switches task-specific LoRA adapters from `.cartridge` files. A cartridge can set a system prompt, sampling parameters, and a GBNF output grammar.

## Build and run

Cartridge targets Android 8.0 or later on `arm64-v8a`. Install JDK 17, Android SDK Platform 35, NDK 27.0.12077973, CMake 3.22.1, and Android Platform Tools. Set `ANDROID_HOME` or set `sdk.dir` in `local.properties`.

```sh
git clone --recursive https://github.com/ccui1207/Cartridge.git
sh ./gradlew :app:testDebugUnitTest :app:assembleDebug
sh ./gradlew :app:installDebug
```

If the repository is already cloned, `git submodule update --init --recursive` checks out the pinned llama.cpp tree. On Windows, use `gradlew.bat`. To install on a phone, enable USB debugging and authorize the computer.

Release signing is optional. `./gradlew :app:assembleRelease` builds an unsigned APK when no key is configured. To sign it, set `CARTRIDGE_KEYSTORE_PATH`, `CARTRIDGE_KEYSTORE_PASSWORD`, `CARTRIDGE_KEY_ALIAS`, and `CARTRIDGE_KEY_PASSWORD`, or put the same values in untracked `local.properties` as `cartridge.keystore.path`, `cartridge.keystore.password`, `cartridge.key.alias`, and `cartridge.key.password`. Use forward slashes in a keystore path.

The Debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The Gradle Wrapper uses Gradle 8.9. The pinned llama.cpp submodule supplies the native inference and mtmd libraries.

## Models, cartridges, and history

- **Base model.** Select a compatible GGUF in **Settings → Base Model**. Cartridge copies it to app-private storage, maps it for inference and lets you copy its SHA-256 from Settings.
- **Vision.** Choose the `mmproj` GGUF that matches your vision-capable base in **Settings → Vision (MMPROJ)**. The image picker is available while the projector is loaded. The app resizes selected images to at most 672 pixels on the long edge.
- **Cartridges.** Import a `.cartridge` to activate it. Tap a slot to switch adapters or return to **Base**. Long-press a slot, or use the Settings list, to give a cartridge a local display name. Clear the custom name to restore the package's name.
- **History.** Open the sidebar to create, reopen or delete a conversation. Room stores messages, source links and relative image paths. Switching cartridge slots starts an empty conversation and preserves the saved conversation. At startup, Cartridge restores available local model files and opens the most recent saved conversation. Reopening a conversation restores its cartridge when available.

## Optional web search

Set up Tavily with an API key or enter your SearXNG search endpoint in **Settings → Web Search**. The SearXNG instance needs to support JSON results. The globe beside the composer enables search for the current turn. Search sends the query to the chosen provider. The app adds a bounded search digest to the current prompt, stores source links with the reply, and falls back to local generation if search fails. The default chat flow uses local inference.

## Pack a cartridge

Export a LoRA trained on the same model family and checkpoint as the deployed base. For a PEFT adapter and its local Hugging Face base checkpoint, use the converter from the pinned llama.cpp submodule.

```sh
python -m pip install -r third_party/llama.cpp/requirements/requirements-convert_hf_to_gguf.txt
python third_party/llama.cpp/convert_lora_to_gguf.py --base ./hf-base --outtype f16 --outfile adapter.gguf ./lora
python scripts/pack_cartridge.py --base base.gguf --adapter adapter.gguf --id json-label --name "JSON Label" --temperature 0.2 --grammar grammar.gbnf --output json-label.cartridge
```

The packaging script uses Python 3.11 or later. It hashes the exact deployed GGUF. Repack cartridges when changing the base GGUF, including when quantizing the same checkpoint to a different format.

A cartridge is a ZIP containing `manifest.json`, the GGUF LoRA, and an optional grammar with a `root` rule. The manifest includes the cartridge ID, name, version, base SHA-256, adapter file, scale, optional system prompt and grammar file, and the `temperature` and `top_p` sampling values. The app checks the base SHA-256 before activating a cartridge.

Load the base model and any matching `mmproj` separately in Settings. The packer writes the adapter and optional grammar only, along with their manifest.

## Pixel 9 smoke test

On a Pixel 9 running Android 14 with a locally converted Qwen2.5-3B-Instruct Q8_0 base, the test LoRAs switched in 4–12 ms across a 15-switch run. The base GGUF mapping stayed at the same address. A mismatched SHA-256 was rejected and the active adapter continued to generate. The JSON cartridge produced a valid JSON label for a held-out prompt. This run exercised two small test adapters and three trips to the background.

A separate Q4_K_M smoke run on the same phone showed about 2,865 MiB process RSS and 5.7 tokens/s on the photosynthesis prompt. These are individual on-device observations. Throughput depends on the prompt and device conditions.
