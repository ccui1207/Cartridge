"""Package and test Cartridge's two research LoRAs against the recommended GGUF."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets"
BASE_SHA256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d"
TASKS = {
    "issue-triage": {
        "name": "Issue triage",
        "system": (
            "Classify the latest GitHub feedback. bug = broken behavior, feature = new capability, "
            "question = request for guidance. Return only JSON: {\"label\":\"bug|feature|question\"}."
        ),
        "train": {
            "bug": [
                "切到后台再回来，草稿全没了。", "每次点保存应用都会闪退", "登录一直报错 403",
                "深色模式下代码块文字看不见", "导出按钮点了没反应", "更新后所有图片都加载失败",
                "Search crashes after the update.", "The audio recording stops after two seconds.",
                "Blank page when I rotate my phone", "Downloads get stuck at 60 percent.",
                "My preferences keep resetting.", "Copying a link produces the wrong URL.",
            ],
            "feature": [
                "希望支持自定义主题", "能否增加多选删除功能？", "建议加个桌面小组件",
                "请加入按日期排序", "想要一键复制所有消息", "下个版本能支持平板分屏吗？",
                "Please add passkey support.", "I would love keyboard shortcuts.",
                "Can we get PDF export?", "Suggestion: allow pinning results.",
                "Add a filter for unread messages.", "It would be nice to sync bookmarks.",
            ],
            "question": [
                "如何查看版本号？", "我的文档保存在哪里", "这个项目用的是什么协议？",
                "第一次使用要怎么下载模型", "请问配置文件放哪个目录", "最低需要多少内存？",
                "How do I change my password?", "Where are the settings stored?",
                "Which languages are supported?", "Do I need an account?",
                "Is there a guide for compiling this?", "What does this option mean?",
            ],
        },
        "check": {
            "bug": ["打开相机后立刻黑屏。", "Importing a CSV freezes the app."],
            "feature": ["希望增加批量重命名。", "Please add dark mode."],
            "question": ["在哪里关闭通知？", "How can I restore my backup?"],
        },
    },
    "sentiment": {
        "name": "Sentiment",
        "system": (
            "Classify the latest message's sentiment as positive, neutral or negative. "
            "Use neutral for factual statements. Return only JSON: {\"label\":\"positive|neutral|negative\"}."
        ),
        "train": {
            "positive": [
                "这次更新太好用了", "很贴心，省了不少时间。", "速度超乎预期，推荐！",
                "喜欢这个简洁的界面", "终于修好了，感谢你们", "用起来很舒服",
                "Absolutely love this release!", "It works beautifully.",
                "Thanks for an excellent tool.", "The new layout is wonderful.",
                "Very pleased with the results.", "So much easier now!",
            ],
            "neutral": [
                "我使用的是安卓手机。", "会议改到下午两点", "文件一共三页",
                "新版本今天发布", "这个接口有两个参数", "请问如何查看日志？",
                "Version 2 shipped today.", "The package contains four files.",
                "I use a Pixel phone.", "The test took ten seconds.",
                "My screen is set to English.", "Where is the menu?",
            ],
            "negative": [
                "太令人失望了", "这个设计真难用", "一直卡顿，烦死了",
                "比之前差太多，想卸载", "糟糕的体验", "每次更新都出问题，受够了",
                "This is incredibly frustrating.", "I hate the new interface.",
                "Awful performance, completely unusable.", "Very disappointed with this release.",
                "The constant errors drive me crazy.", "It got worse. I regret updating.",
            ],
        },
        "check": {
            "positive": ["界面清爽，操作也顺手！", "A fantastic improvement!"],
            "neutral": ["下载包大小为一百兆。", "The report was sent on Monday."],
            "negative": ["加载慢得让人崩溃。", "The redesign is a disaster."],
        },
    },
}

LABEL_PREFIX = '{"label":"'
EXAMPLES = [
    "更新后每次打开相册就闪退，太糟糕了。",
    "After the update the gallery crashes every time. So frustrating!",
]


def package(args, task_id, task):
    trained = args.workdir / task_id
    description = f"Cartridge contributors modified Qwen2.5-3B-Instruct with a rank-8 {task_id} LoRA."
    # llama.cpp includes the model card metadata in the GGUF itself.
    (trained / "README.md").write_text(
        f"---\nname: Cartridge {task_id}\nlicense: qwen-research\ndescription: {description}\n---\n",
        encoding="utf-8",
    )
    adapter = trained / "adapter.gguf"
    subprocess.run([
        sys.executable, ROOT / "third_party/llama.cpp/convert_lora_to_gguf.py", "--base", args.model,
        "--outtype", "f16", "--outfile", adapter, trained,
    ], check=True)
    if description.encode() not in adapter.read_bytes():
        raise ValueError("Expected a modification notice in the GGUF metadata")
    labels = " | ".join(map(json.dumps, task["train"]))
    grammar = trained / "grammar.gbnf"
    grammar.write_text(
        'root ::= ' + json.dumps(LABEL_PREFIX) + ' label ' + json.dumps('"}') + f'\nlabel ::= {labels}\n',
        encoding="ascii", newline="\n",
    )
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        raw = Path(tmp) / "task.cartridge"
        subprocess.run([
            sys.executable, ROOT / "scripts/pack_cartridge.py", "--base", args.base, "--adapter", adapter,
            "--grammar", grammar, "--system-prompt", task["system"], "--temperature", "0", "--top-p", "1",
            "--interface", "classification", "--labels", json.dumps(list(task["train"])),
            "--id", task_id, "--name", task["name"], "--version", "1.1.0", "--scale", "0.25", "--output", raw,
        ], check=True)
        with ZipFile(raw) as source:
            files = {name: source.read(name) for name in source.namelist()}
        if json.loads(files["manifest.json"])["base_model_sha256"] != BASE_SHA256:
            raise ValueError("This demo requires Qwen2.5-3B-Instruct Q4_K_M from the app catalog")
        for name in ("QWEN-LICENSE.txt", "Notice"):
            files[name] = (ASSETS / "licenses" / name).read_bytes()
        with ZipFile(args.output / f"{task_id}.cartridge", "x") as dest:
            for name, data in files.items():
                entry = ZipInfo(name)  # No local paths or build timestamps in the distributed files.
                entry.create_system = 3
                dest.writestr(entry, data, compress_type=ZIP_DEFLATED)


def unpack(cards, task_id, directory):
    adapter = directory / f"{task_id}.gguf"
    grammar = directory / f"{task_id}.gbnf"
    with ZipFile(cards / f"{task_id}.cartridge") as card:
        manifest = json.loads(card.read("manifest.json"))
        if manifest["base_model_sha256"] != BASE_SHA256 or manifest["id"] != task_id:
            raise ValueError("Unexpected cartridge or base")
        for name in ("QWEN-LICENSE.txt", "Notice"):
            if card.read(name).replace(b"\r\n", b"\n") != (ASSETS / "licenses" / name).read_bytes().replace(b"\r\n", b"\n"):
                raise ValueError(f"Unexpected {name}")
        adapter.write_bytes(card.read(manifest["adapter_file"]))
        grammar.write_bytes(card.read(manifest["grammar_file"]))
    return manifest, adapter, grammar


def chatml(manifest, text):
    return (
        f"<|im_start|>system\n{manifest['system_prompt']}<|im_end|>\n"
        f"<|im_start|>user\n{text}<|im_end|>\n<|im_start|>assistant\n"
    )


def probe(args):
    """Decode with and without each LoRA on one context, before any sampling."""
    with tempfile.TemporaryDirectory() as tmp:
        cmd = [args.executable, args.base]
        for task_id, label in (("issue-triage", "bug"), ("sentiment", "negative")):
            manifest, adapter, _ = unpack(args.cards, task_id, Path(tmp))
            prompt = Path(tmp) / f"{task_id}.txt"
            prompt.write_text(chatml(manifest, EXAMPLES[0]) + LABEL_PREFIX, encoding="utf-8", newline="\n")
            cmd.extend([adapter, prompt, label, str(manifest["scale"])])
        subprocess.run(cmd, check=True)


def check(args, task_id, task):
    """Run the same ChatML prompt and grammar twice, changing only --lora-scaled."""
    with tempfile.TemporaryDirectory() as tmp:
        manifest, adapter, grammar = unpack(args.cards, task_id, Path(tmp))
        prompt = Path(tmp) / "prompt.txt"
        cmd = [
            args.completion.resolve(), "-m", args.base.resolve(), "--no-warmup", "--no-conversation", "--no-display-prompt",
            "--no-escape", "-t", "6", "-c", "512", "-n", "20", "--grammar-file", grammar,
            "--temp", str(manifest["sampling"]["temperature"]), "--top-p", str(manifest["sampling"]["top_p"]),
            "-f", prompt,
        ]
        expected = "bug" if task_id == "issue-triage" else "negative"
        cases = [(text, expected) for text in EXAMPLES]
        cases += [(text, label) for label, texts in task["check"].items() for text in texts]
        scale = args.scale if args.scale is not None else manifest["scale"]
        # --lora-scaled cannot parse Windows drive letters before its colon.
        for mode, extra in (("base", []), ("adapted", ["--lora-scaled", f"{adapter.name}:{scale}"])):
            correct = 0
            for text, label in cases:
                # llama-completion removes one trailing LF from --file.
                # Keep the LF after 'assistant' that ChatML sends on Android.
                prompt.write_text(chatml(manifest, text) + "\n", encoding="utf-8", newline="\n")
                result = subprocess.run(cmd + extra, cwd=tmp, capture_output=True, timeout=120)
                if result.returncode:
                    raise RuntimeError(result.stderr.decode(errors="replace"))
                response = json.loads(result.stdout.strip().removesuffix(b" [end of text]"))
                correct += response == {"label": label}
                print(task_id, mode, text, label, response, flush=True)
            print(f"{task_id} {mode}: {correct}/{len(cases)}", flush=True)
        return correct == len(cases)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", type=Path, help="Qwen2.5-3B-Instruct Q4_K_M from the app catalog")
    action = parser.add_subparsers(required=True)
    pack = action.add_parser("pack")
    pack.add_argument("model", type=Path, help="Hugging Face checkpoint directory")
    pack.add_argument("workdir", type=Path, help="output of train_demo_adapters.py")
    pack.add_argument("output", type=Path, help="new output directory")
    pack.set_defaults(run=package)
    verify = action.add_parser("check")
    verify.add_argument("completion", type=Path, help="path to llama-completion")
    verify.add_argument("--cards", type=Path, default=ASSETS / "cartridges")
    verify.add_argument("--scale", type=float, help="override the packaged scale for diagnosis")
    verify.set_defaults(run=check)
    switch = action.add_parser("probe")
    switch.add_argument("executable", type=Path, help="path to probe_adapter")
    switch.add_argument("--cards", type=Path, default=ASSETS / "cartridges")
    switch.set_defaults(run=probe)
    args = parser.parse_args()
    if args.run in (check, probe):
        with args.base.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != BASE_SHA256:
                parser.error("Expected the recommended Qwen2.5-3B-Instruct Q4_K_M GGUF")
    if args.run is probe:
        return probe(args)
    results = [args.run(args, task_id, task) for task_id, task in TASKS.items()]
    if args.run is check and not all(results):
        raise SystemExit("An adapted demo example failed")


if __name__ == "__main__":
    main()
