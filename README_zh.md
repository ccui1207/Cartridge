# Cartridge

[English](README.md) | **简体中文**

在 Android 手机上把巡检描述和交接事项整理成结构化记录。首次下载约 2 GB 的 Qwen2.5-3B Q4_K_M，之后开飞行模式也能跑两个示例，结果可以复制为 JSON。

**[下载 Android APK](https://github.com/ccui1207/Cartridge/releases)** · 离线试用需要 **v0.4.0 或更高版本** · Android 8.0+（`arm64-v8a`）

试用使用基座模型和内置提示词。Cartridge 也支持导入 `.cartridge` 卡带，在同一个基座上切换 LoRA 适配器。

![Platform](https://img.shields.io/badge/Platform-Android%20(arm64--v8a)-111113?style=flat-square)
![Engine](https://img.shields.io/badge/Engine-llama.cpp%20%40%20dd3417bd-111113?style=flat-square)
![License](https://img.shields.io/badge/License-MIT-111113?style=flat-square)

---

## 界面与演示

以下是 Pixel 9 的首次启动界面，以及在飞行模式下生成的交接清单。[观看两个离线任务的真机录屏（54 秒）](docs/trial-pixel9.mp4)。

| 首次启动 | 离线交接结果 |
| :---: | :---: |
| <img src="docs/trial-start.png" alt="首次启动的下载并试用按钮" width="240"> | <img src="docs/trial-handover.png" alt="飞行模式下的交接字段和 JSON" width="240"> |

<details>
<summary>对话、设置和模型中心</summary>

| 对话 | 设置 | 模型中心 |
| :---: | :---: | :---: |
| ![Chat UI](docs/screenshot-chat.png) | ![Settings UI](docs/screenshot-settings.png) | ![模型中心](docs/screenshot-catalog.png) |

</details>

---

## 核心架构与特性

在手机端运行多个垂直任务模型，传统方案往往需要反复重载数 GB 权重或维护多份完整基座。**Cartridge** 将通用基座与专精能力解耦：

* **单基座 `mmap` 常驻**：GGUF 基座模型仅加载一次，切换适配器与生命周期流转期间内存映射地址保持不变。
* **毫秒级 LoRA 热切换**：通过 `llama_set_adapters_lora` 动态挂载与卸载适配器，切换耗时 **4–12 ms**，无需重启进程或重载基座。
* **SHA-256 基座强绑定**：每个 `.cartridge` 压缩包均声明目标 `base_model_sha256`，导入与挂载前自动校验基座哈希，拒绝不匹配的适配器。
* **GBNF 语法约束输出**：卡带内可打包可选的 `grammar.gbnf` 语法文件与独立采样参数（`temperature`、`system_prompt`），强制模型输出严格合法的 JSON 等结构化格式。
* **可选多模态视觉（`mtmd`）**：集成 `llama.cpp` 的 `mtmd` 模块（`mmproj.gguf`），支持端侧识图；选中图片后在后台线程自动等比压缩（长边不超过 `672px`，JPEG 85%）再送入编码。
* **离线优先的工作区**：
  * **会话与卡带联动**：基于 Room 持久化多轮对话历史，侧边栏切换历史会话时自动毫秒级挂载对应卡带。
  * **冷启动自动恢复**：重新打开应用时自动恢复上次使用的基座、`mmproj.gguf` 与挂载卡带，跳过重复文件拷贝与哈希计算。
  * **卡带自定义命名**：本地独立保存别名映射，不修改原始 `.cartridge` 包体，不破坏包内校验。
  * **可选联网搜索**：默认纯离线。在设置里打开 **WEB SEARCH** 后，回答前可通过 **Tavily** 或自建 **SearXNG** 抓取精简摘要并附带来源引用。
* **同会话 KV 前缀复用**。后续轮次复用匹配的 KV 前缀，只预填充剩余 token。历史裁剪可能缩短可复用前缀。遥测胶囊显示首字延迟。
* **CPU 线程数可调**。设置中可选 2、4、6 或 8 线程。修改线程数会重建 `llama_context`，保留已映射的基座权重。
* **可选 Vulkan GPU 后端（Beta）**。默认使用 CPU。在支持的构建和设备上，设置页把 **CPU** 和 **Vulkan Beta** 放在一起切换。两种推理后端的视觉投影都走 CPU。
* **模型中心**从顶栏的模型名打开。可以导入本地 `.gguf`、选择下载顺序（**自动**、**魔搭**或 **HF**），或粘贴公开的魔搭 / Hugging Face 链接。链接带有配套 `mmproj` 时默认勾选。Android `dataSync` 前台服务负责后台下载，通知栏可查看进度和取消任务。
* **当前运行模型**。 `CURRENT MODEL` 卡片显示当前基座、模态、体积、SHA-256 前缀和已挂载卡带。目录按完整 SHA-256 精确复用，本版本暂不支持分片 GGUF。
* **实时语音舞台**。顶栏话筒用于导入语音对话模型；当前模型本身已是实时语音模型时，同一按钮进入舞台，支持实时字幕、流式语音播报和手动打断。端侧识别需要系统为当前语言安装可用的离线语音包，缺少时会回退到可能需要联网的系统 ASR。播报使用已安装的本地 TTS 语音。

---

## Pixel 9 真机实测数据

早期 CPU 数据来自 Google Pixel 9（Tensor G4，`arm64-v8a` NDK 构建）。

| 测试项 | 实测结果 | 说明 |
| :--- | :--- | :--- |
| **卡带热切换耗时** | **4 – 12 ms** | 纯基座 → 卡带 A → 卡带 B → 卡带 A 实测为 `9 / 5 / 9 ms` |
| **连续切换内存稳定性** | **6,422 – 6,446 MiB** VmRSS | 连续 15 次切换 + 3 次后台往返，结束时比起始低 `12.3 MiB` |
| **3B `Q4_K_M` 内存占用** | **约 2,865 MiB** VmRSS | 相比高精度测试权重内存下降约 55% |
| **3B `Q4_K_M` 生成速度** | **约 5.7 tok/s** | 飞行模式纯本地 CPU 推理 |

另一次同机对照使用同一份本地 Qwen2.5-3B-Instruct `Q4_K_M` 基座和同一条提示词，每种后端都从新建纯文本会话开始。

| 后端 | 首字延迟 | 解码速度 |
| :--- | ---: | ---: |
| CPU（4 线程） | 892 ms | 7.06 tok/s |
| Vulkan Beta（Mali-G715） | 2861 ms | 7.56 tok/s |

这次 Vulkan 的解码略快，首字等待更长。每种后端各测一轮。另一次 Vulkan 卡带验证中，Base → JSON 卡带 → Base → JSON 卡带分别耗时 10、11 和 8 ms，且卡带按语法约束生成了 JSON。

---

## `.cartridge` 卡带格式

`.cartridge` 本质是一个标准 ZIP 压缩包，包含清单文件、GGUF 格式的 LoRA 适配器以及可选的 GBNF 语法文件：

```text
my-extractor.cartridge
├── manifest.json
├── adapter.gguf
└── grammar.gbnf        # 可选
```

### `manifest.json` 示例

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

`scale` 与 `sampling.top_p` 为必填项，`grammar_file` 可选。

### 使用脚本打包卡带

使用 `scripts/pack_cartridge.py` 自动计算基座 SHA-256 并生成 `.cartridge` 文件。脚本需要 Python 3.11 或更高版本。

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

基座模型和配套的 `mmproj` 从模型中心加载。

---

## 快速上手

1. 从 [Releases](https://github.com/ccui1207/Cartridge/releases) 下载并安装 `v0.4.0` 或更高版本的 APK，也可以[从源码构建](#从源码构建)。
2. 在首页点 **下载并试用 · 2.0 GB**。应用会校验文件并自动加载基座。
3. 打开飞行模式，点 **巡检记录** 或 **交接清单**，发送自动填入的示例。生成有效 JSON 后，应用会展示可读字段，并提供复制 JSON 的按钮。

要用自己的模型，可以从顶栏打开模型中心，导入 `.gguf` 或粘贴魔搭 / Hugging Face 链接，也可以加载配套的 `mmproj.gguf` 开启识图。加载基座后，可以从顶栏的卡带入口导入兼容的 `.cartridge`。

欢迎在 [GitHub Issues](https://github.com/ccui1207/Cartridge/issues) 留下机型、Android 版本和试用时走到的步骤。附截图时可以使用内置示例。

---

## 从源码构建

### 环境要求
* Android Studio / JDK 17+
* Android SDK 与 NDK（路径配置于 `local.properties`）
* CMake 3.22+ 与 Ninja

### 克隆与编译

请务必带上 `--recursive` 参数，以拉取固定在 `dd3417bd` 的 `third_party/llama.cpp` 子模块：

```bash
git clone --recursive https://github.com/ccui1207/Cartridge.git
cd Cartridge
```

运行全部单元测试并构建 Debug APK。Windows 下使用 `gradlew.bat`。

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Vulkan 是可选项，未检测到 SDK 时保持 CPU 编译。可设置环境变量 `VULKAN_SDK`，或在 `local.properties` 中写 `vulkan.sdk.dir` / `vulkan.headers.dir`。`glslc` 可来自该 SDK 或 NDK 的 `shader-tools`，链接使用 NDK 的 `libvulkan.so`。需要强制启用时执行 `./gradlew :app:assembleDebug -PenableVulkan=true`，纯 CPU 构建则加 `-PenableVulkan=false`。

### 可选：本地 Release 签名

`assembleRelease` 默认无需签名配置即可直接编译。如需本地输出正式签名包，可在未跟踪的 `local.properties` 或环境变量中配置密钥参数：

```bash
export CARTRIDGE_KEYSTORE_PATH=/path/to/release.keystore
export CARTRIDGE_KEYSTORE_PASSWORD=your_store_password
export CARTRIDGE_KEY_ALIAS=your_key_alias
export CARTRIDGE_KEY_PASSWORD=your_key_password

./gradlew :app:assembleRelease
```

也可以把同样的值写进未跟踪的 `local.properties`：`cartridge.keystore.path`、`cartridge.keystore.password`、`cartridge.key.alias`、`cartridge.key.password`。路径请使用正斜杠。

---

## 目录结构

```text
├── app/src/main/
│   ├── cpp/                 # JNI 桥接与 CMake 构建（链接 llama 与 mtmd，关闭 MTMD_VIDEO）
│   └── java/.../
│       ├── data/            # Room 数据库、ModelFiles、ChatImageStore、SessionRestore
│       ├── search/          # 可选 Tavily 与 SearXNG 搜索客户端
│       └── ui/              # Jetpack Compose 界面（chat/、catalog/、adaptive/、markdown/、drawer/、settings/、theme/）
├── cpp/                     # C++ 核心 LlamaEngine（mmap 基座、LoRA 热切换、GBNF、mtmd）
├── scripts/
│   └── pack_cartridge.py    # 命令行卡带打包脚本（自动绑定基座 SHA-256）
└── third_party/
    └── llama.cpp/           # 固定版本的子模块 @ dd3417bd
```

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
