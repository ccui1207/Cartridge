# Cartridge

[English](README.md) | **简体中文**

在 Android 上离线运行 GGUF。点顶部模型名打开控制中心，切换基座后界面自动适配。热切换 LoRA 卡带时基座保持加载。

**[下载 Cartridge v0.5.2 安卓安装包（APK）](https://github.com/ccui1207/Cartridge/releases/download/v0.5.2/Cartridge-0.5.2-debug.apk)** · Android 8.0+ · arm64-v8a

测试包沿用调试签名，内置 CPU 和 Vulkan 后端及两张 LoRA 卡带。已安装 GitHub v0.5.1 的用户可直接覆盖安装，保留模型和对话。首次使用需另行下载推荐基座（约 2.1 GB）或导入本地 GGUF。

[更新说明与 SHA-256](https://github.com/ccui1207/Cartridge/releases/tag/v0.5.2) · [全部版本](https://github.com/ccui1207/Cartridge/releases) · [从源码构建](#从源码构建)

**v0.5.2 更新**

- CPU 加载时，GGUF 分片总大小达到 3 GiB 或手机总内存的三分之一（取较小值），就按需读取，跳过全量权重重排和预读。这样更省内存，生成可能变慢。模型大小达到手机总内存时，Vulkan 会自动回退到 CPU。
- 同一对话只换输出语法时，可复用相同的文本前缀。更换 LoRA 或调整其强度仍会清空 KV 缓存。

## 同一句话，两张卡带

[观看 Pixel 9 真机录屏（18 秒）](docs/pixel9-lora-swap.mp4) · Qwen2.5-3B Instruct Q4_K_M · CPU · v0.5.0

1. 首页下载 Qwen2.5-3B Instruct Q4_K_M（约 2.1 GB），校验后可断网。
2. 点顶部模型名，打开「卡带」，选择反馈分类，点示例并发送。切到情感判断，再发送同一句话。
3. 选择「切回基座」继续聊天。各基座和卡带组合分别恢复上次对话。

输入「更新后每次打开相册就闪退，太糟糕了。」时，反馈分类返回 `{"label":"bug"}`，情感判断返回 `{"label":"negative"}`。桌面 CPU 上挂载和弹出改变并恢复了目标词得分。纯基座使用相同提示词和语法也答对了全部示例。[实验说明与限制](scripts/demo-cartridges.md)

Pixel 9 上，两张卡带各测一次。从发送到出现首个字，反馈分类用时 3.89 秒，情感判断用时 3.79 秒。单次原生卡带切换调用耗时 11–21 毫秒，不含安装、界面刷新和生成时间。

切到 LFM2.5-Audio 后自动进入语音页，切回 Qwen 并重启应用后，卡带和对话都能恢复。本次只验证了语音页面切换，未测试原生音频生成或 GPU 速度。

## 使用自己的模型

- 导入本地 GGUF、整组分片，或粘贴 Hugging Face / 魔搭链接。卡带按基座 SHA-256 匹配。
- 支持聊天、数学和语音界面。看图需要配套投影。语音依赖 Android 识别与播报服务，可能联网。可选联网搜索会把问题发给配置的服务。
- 默认 CPU，Vulkan 构建在兼容设备上可切换 GPU。中英文界面跟随系统语言。

## `.cartridge` 格式

**v0.5.1** 支持卡带协议 v1。两张内置示例卡带会打开分类页，未声明版本的旧卡带仍可使用。

制作文本分类卡带时，给打包工具加上 `--interface classification --labels '["bug","feature","question"]' --grammar grammar.gbnf`。工具将 `"schema_version": 1`、`"interface": "classification"` 和 `labels` 数组写入清单。提供 2 至 12 个不同的标签，每个 1 至 32 个字符。语法应约束模型只输出一个对象，如 `{"label":"bug"}`。标签不匹配或格式错误时，界面会保留原始输出供检查。

分类页只把本次输入和系统提示词送入模型，不调用联网搜索，旧结果保留在本地历史中。语音和视觉模型优先使用自身界面。其他文本卡带可指定 `--interface chat` 或 `--interface math`，省略则跟随模型。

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

给现有页面增加模型支持时，在 [ModelModalityDetector.kt](app/src/main/java/dev/cartridge/data/modality/ModelModalityDetector.kt) 里补充 GGUF 识别规则。新增页面时，在 [ModalityPolicy.kt](app/src/main/java/dev/cartridge/ui/adaptive/ModalityPolicy.kt) 的 `ChatShell` 中注册匹配规则、输入框和历史消息限制，并在 [ModelContent.kt](app/src/main/java/dev/cartridge/ui/adaptive/ModelContent.kt) 实现界面。每种模态的默认页面排在专用页面之后。

```text
├── app/src/main/
│   ├── cpp/                 # JNI 桥接与 CMake 构建（链接 llama + mtmd）
│   └── java/.../
│       ├── data/            # Room 数据库、ModelFiles、ModelLibrary、语音与下载
│       ├── runtime/         # 基座、后端和卡带切换、失败恢复、能力识别
│       ├── search/          # 可选 Tavily / SearXNG 客户端
│       └── ui/              # Compose 界面（chat、catalog、adaptive、settings 等）
├── cpp/                     # LlamaEngine：mmap 基座、LoRA 热切换、GBNF、mtmd
├── scripts/pack_cartridge.py
└── third_party/llama.cpp/   # 固定子模块 @ dd3417bd
```

---

## 开源协议

代码采用 [MIT](LICENSE)。推荐基座和两张示例权重遵循 [Qwen 研究许可](app/src/main/assets/licenses/QWEN-LICENSE.txt)，仅供非商业研究和评估。[来源声明](app/src/main/assets/licenses/Notice)
