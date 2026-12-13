"""Train the two small classifier LoRAs on a local Qwen2.5-3B-Instruct checkpoint."""

import argparse
import json
from pathlib import Path

import torch
from safetensors.torch import save_file
from torch.nn import functional as F
from transformers import AutoModelForCausalLM, AutoTokenizer

from demo_cartridges import LABEL_PREFIX, TASKS


RANK = 8


@torch.no_grad()
def collect(model, tokenizer, task, split, batch_size):
    """Cache only the final MLP input and residual at the label decision."""
    examples = [(text, i) for i, label in enumerate(task["train"]) for text in task[split][label]]
    features, residuals = [], []
    last = model.model.layers[-1].mlp.down_proj
    for start in range(0, len(examples), batch_size):
        group = examples[start : start + batch_size]
        prompts = []
        for text, _ in group:
            chat = [{"role": "system", "content": task["system"]}, {"role": "user", "content": text}]
            prompts.append(tokenizer.apply_chat_template(chat, tokenize=False, add_generation_prompt=True) + LABEL_PREFIX)
        inputs = tokenizer(prompts, padding=True, add_special_tokens=False, return_tensors="pt")
        idx = torch.arange(len(group)), inputs.attention_mask.sum(1) - 1
        capture = []

        def save_hidden(_module, args):
            capture.append(args[0][idx].float())

        hooks = [module.register_forward_pre_hook(save_hidden) for module in (last, model.model.norm)]
        try:
            model.model(**inputs, use_cache=False)
        finally:
            for hook in hooks:
                hook.remove()
        mlp_input, hidden = capture
        features.append(mlp_input)
        residuals.append(hidden)
        print(f"{split}: {start + len(group)}/{len(examples)}", flush=True)
    return torch.cat(features), torch.cat(residuals), torch.tensor([i for _, i in examples])


def train(model, tokenizer, task, out, batch_size):
    # The grammar fixes every position except the one-token label.
    tokens = [tokenizer.encode(label, add_special_tokens=False) for label in task["train"]]
    if any(len(token) != 1 for token in tokens):
        raise ValueError("This recipe needs single-token labels")
    head = model.lm_head.weight[[token[0] for token in tokens]].float()
    data = collect(model, tokenizer, task, "train", batch_size)
    check = collect(model, tokenizer, task, "check", batch_size)
    a = torch.nn.Parameter(torch.randn(RANK, data[0].size(1)) * 0.01)
    b = torch.nn.Parameter(torch.zeros(data[1].size(1), RANK))
    optimizer = torch.optim.AdamW([a, b], lr=0.002)

    def logits(batch):
        x, residual, _ = batch
        hidden = residual + F.linear(F.linear(x, a), b)
        return F.linear(model.model.norm(hidden).float(), head)

    def report(stage):
        with torch.no_grad():
            correct = (logits(check).argmax(-1) == check[2]).sum().item()
            print(f"{stage}: {correct}/{len(check[2])} on the six example probes", flush=True)

    report("base")
    for step in range(40):
        optimizer.zero_grad(set_to_none=True)
        loss = F.cross_entropy(logits(data), data[2])
        loss.backward()
        torch.nn.utils.clip_grad_norm_([a, b], 1.0)
        optimizer.step()
        if step % 10 == 9:
            print(f"step {step + 1} loss={loss.item():.4f}", flush=True)
    report("adapted")
    if not torch.isfinite(loss) or not torch.count_nonzero(b):
        raise RuntimeError("Invalid adapter update")
    layer = len(model.model.layers) - 1
    prefix = f"base_model.model.model.layers.{layer}.mlp.down_proj"
    weights = {f"{prefix}.lora_{key}.weight": value.detach().half() for key, value in (("A", a), ("B", b))}
    out.mkdir(parents=True, exist_ok=True)
    save_file(weights, out / "adapter_model.safetensors")
    config = {
        "peft_type": "LORA", "r": RANK, "lora_alpha": RANK, "target_modules": ["down_proj"],
        "layers_to_transform": [layer], "base_model_name_or_path": "Qwen/Qwen2.5-3B-Instruct",
    }
    (out / "adapter_config.json").write_text(json.dumps(config, indent=2), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model", type=Path)
    parser.add_argument("workdir", type=Path)
    parser.add_argument("--batch-size", type=int, default=6)
    args = parser.parse_args()
    torch.set_num_threads(10)
    torch.manual_seed(153)
    tokenizer = AutoTokenizer.from_pretrained(args.model, local_files_only=True, padding_side="right")
    model = AutoModelForCausalLM.from_pretrained(args.model, local_files_only=True, dtype=torch.bfloat16)
    model.eval().requires_grad_(False)
    for task_id, task in TASKS.items():
        print(task_id, flush=True)
        train(model, tokenizer, task, args.workdir / task_id, args.batch_size)


if __name__ == "__main__":
    main()
