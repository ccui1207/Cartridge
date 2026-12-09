# Cartridge

[English](README.md) | **简体中文**

用 `llama.cpp` 在 Android 上离线运行 GGUF 模型。基座只映射一次，LoRA 卡带毫秒级热切换；加载过的模型都留在模型中心，点一下即可切回。

**[下载 Android APK](https://github.com/ccui1207/Cartridge/releases)** · Android 8.0+（`arm64-v8a`）· 最新版本 **v0.4.2**

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-111113?style=flat-square)
![Engine](https://img.shields.io/badge/Engine-llama.cpp%20%40%20dd3417bd-111113?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-111113?style=flat-square)

---

## 界面

| 对话 | 模型中心 | 模型适配 |
| :---: | :---: | :---: |
| <img src="docs/screenshot-chat.png" alt="对话" width="240"> | <img src="docs/screenshot-catalog.png" alt="模型中心" width="240"> | <img src="docs/screenshot-tuning.png" alt="模型适配" width="240"> |

[观看 v0.4.0 在 Pixel 9 上的两个离线任务（54 秒）](docs/trial-pixel9.mp4)。

---

## 特性

* **基座常驻**：GGUF 只 `mmap` 一次；切换适配器、调整线程数只重建 `llama_context`，不重读权重。
* **毫秒级 LoRA 卡带**：`llama_set_adapters_lora` 挂载与切换适配器耗时 **4–12 ms**，无需重启进程。
* **SHA-256 基座绑定**：每个 `.cartridge` 声明 `base_model_sha256`；基座不一致的导入会被拒绝，列表只显示绑定到已加载基座的卡带。
* **本地模型库**：加载过的基座都留在磁盘和模型中心；点按切回，移除即删除文件，不会重复下载或拷贝。之后启动会直接恢复上次的基座并进入聊天，只有从未加载过模型时才显示首次使用页。
* **先体检再导入**：选中文件后直接从文档流读取 GGUF 头，先在弹窗里给出架构、版本、上下文长度、对话模板和分片数量，有阻断问题当场说明，不会复制几个 GB 之后才失败。
* **自动对话模板**：优先使用模型自带模板；`llama.cpp` 无法渲染时按架构回退到 Llama 3 / Gemma / Mistral / Phi-3 / ChatML，并可在「设置 → 模型适配」里按模型固定；模板停止符不会进入对话。
* **按模型调上下文与采样**：窗口按 `n_ctx_train` 与手机内存自适应（2K–8K，可手动覆盖）；温度、Top-P、Top-K、最大回复按模型系列给默认值，可在设置里调整。
* **分片与旧版 GGUF**：一次选中全部 `-00001-of-0000N` 分片即可导入，删除会清掉所有分片；GGUF v2 文件也可导入。
* **结构化输出**：卡带可打包 GBNF 语法（`grammar.gbnf`）与采样参数，强制输出合法 JSON 等格式。
* **视觉**：加载配套 `mmproj.gguf` 即可识图；视觉或音频能力从投影器元数据（`clip.projector_type` 与编码器标记）判定，不再只看文件名。图片先压缩到长边 `672px`、JPEG 85% 再编码。
* **离线工作区**：Room 会话与卡带绑定、冷启动恢复基座 / 投影 / 卡带、卡带自定义命名，以及可选的 Tavily / SearXNG 搜索。
* **实时语音舞台**：语音模型支持实时字幕、流式播报与手动打断；使用系统 ASR / TTS，缺少语音包时会说明需要安装什么。
* **CPU 或 Vulkan**：默认 CPU；带 Vulkan SDK 的构建在设置里显示 **GPU · Vulkan**，视觉投影始终走 CPU。

---

## 真机数据（Pixel 9 / Tensor G4）

| 指标 | 结果 | 说明 |
| :--- | ---: | :--- |
| 卡带热切换 | **4–12 ms** | 基座 → A → B → A 实测 `9 / 5 / 9 ms` |
| 内存稳定性 | **6,422–6,446 MiB** RSS | 连续 15 次切换 + 3 次后台往返 |
| 3B `Q4_K_M` 占用 | **约 2,865 MiB** RSS | 比高精度权重低约 55% |
| 3B `Q4_K_M` 解码 | **约 5.7 tok/s** | 纯本地 CPU 生成 |
| CPU vs Vulkan | 892 ms / 7.06 tok/s · 2861 ms / 7.56 tok/s | 同一基座与提示词，各测一轮；Vulkan 解码略快、首字更慢 |

---

## `.cartridge` 格式

卡带是一个 ZIP 压缩包，包含清单、GGUF 格式的 LoRA 适配器和可选的 GBNF 语法：

```text
my-extractor.cartridge
├── manifest.json
├── adapter.gguf
└── grammar.gbnf        # 可选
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

`scale` 与 `sampling.top_p` 为必填，`grammar_file` 和 `system_prompt` 可选。文本卡带还可以用 `"interface": "math"` 或 `"interface": "chat"` 指定数学或聊天界面。

用 Python 3.11+ 打包（脚本会自动计算基座哈希）：

```bash
python3 scripts/pack_cartridge.py \
  --id json-extractor --name "JSON Extractor" \
  --base /path/to/base-model.gguf --adapter /path/to/lora-adapter.gguf \
  --grammar /path/to/grammar.gbnf --temperature 0.2 \
  --output dist/json-extractor.cartridge
```

---

## 快速上手

1. 安装 APK（v0.4.2+），或[从源码构建](#从源码构建)。
2. 在首次启动页下载推荐的 Qwen2.5-3B（约 2 GB），或导入本地 GGUF。
3. 打开飞行模式，发一条消息。随时可在模型中心切换模型；已加载的模型不会被删除。之后启动会直接恢复上次模型进入聊天。

要用自己的模型，点顶栏的模型名打开模型中心，选择本地 `.gguf` 或粘贴魔搭 / Hugging Face 链接；需要识图时再加载配套的 `mmproj.gguf`，卡带从顶栏的卡带入口导入。

遇到问题请带上机型、Android 版本和复现步骤提 issue：[GitHub Issues](https://github.com/ccui1207/Cartridge/issues)。

---

## 从源码构建

需要 JDK 17+、Android SDK/NDK（在 `local.properties` 配置 `sdk.dir`）、CMake 3.22+ 与 Ninja。克隆时带上子模块：

```bash
git clone --recursive https://github.com/ccui1207/Cartridge.git
cd Cartridge
./gradlew :app:testDebugUnitTest :app:assembleDebug   # Windows 用 gradlew.bat
```

Vulkan 可选，未检测到 SDK 时保持 CPU。把 `VULKAN_SDK` 指向 SDK，或在 `local.properties` 设置 `vulkan.sdk.dir` / `vulkan.headers.dir`；构建需要 `vulkan.hpp`、`glslc` 和主机 C/C++ 编译器。强制启用用 `-PenableVulkan=true`，纯 CPU 用 `-PenableVulkan=false`。

Release 签名可选，通过环境变量或未跟踪的 `local.properties` 提供：

```bash
export CARTRIDGE_KEYSTORE_PATH=/path/to/release.keystore
export CARTRIDGE_KEYSTORE_PASSWORD=store_password
export CARTRIDGE_KEY_ALIAS=key_alias
export CARTRIDGE_KEY_PASSWORD=key_password
./gradlew :app:assembleRelease
```

同样的值写入 `local.properties`：`cartridge.keystore.path`、`cartridge.keystore.password`、`cartridge.key.alias`、`cartridge.key.password`。

---

## 目录结构

```text
├── app/src/main/
│   ├── cpp/                 # JNI 桥接与 CMake 构建（链接 llama + mtmd）
│   └── java/.../
│       ├── data/            # Room 数据库、ModelFiles、ModelLibrary、语音与下载
│       ├── search/          # 可选 Tavily / SearXNG 客户端
│       └── ui/              # Compose 界面（chat、catalog、adaptive、settings 等）
├── cpp/                     # LlamaEngine：mmap 基座、LoRA 热切换、GBNF、mtmd
├── scripts/pack_cartridge.py
└── third_party/llama.cpp/   # 固定子模块 @ dd3417bd
```

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
