#!/usr/bin/env python3
"""Pack a GGUF LoRA and optional GBNF grammar for an exact base GGUF."""

import argparse
import hashlib
import json
import math
import re
import unicodedata
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile


def require_gguf(path: Path) -> None:
    with path.open("rb") as stream:
        if stream.read(4) != b"GGUF":
            raise ValueError(f"Expected a GGUF file: {path}")


def parse_labels(value: str) -> list[str]:
    try:
        labels = json.loads(value)
    except ValueError as error:
        raise argparse.ArgumentTypeError("expected a JSON array of strings") from error
    if not isinstance(labels, list) or not 2 <= len(labels) <= 12:
        raise argparse.ArgumentTypeError("expected a JSON array of 2 to 12 labels")
    for label in labels:
        if (not isinstance(label, str) or not 1 <= len(label) <= 32 or label.strip() != label
                or any(unicodedata.category(ch) in {"Cc", "Cs", "Zl", "Zp"} for ch in label)):
            raise argparse.ArgumentTypeError(
                "labels must contain 1 to 32 Unicode characters without controls or surrounding whitespace"
            )
    if len(set(labels)) != len(labels):
        raise argparse.ArgumentTypeError("labels must be unique")
    return labels


def main() -> None:
    parser = argparse.ArgumentParser(
        description=__doc__,
        epilog="Select the base GGUF and any matching mmproj separately in Cartridge Settings.",
    )
    parser.add_argument("--base", type=Path, required=True, help="exact base GGUF used to compute the manifest SHA-256")
    parser.add_argument("--adapter", type=Path, required=True, help="FP16 LoRA adapter GGUF")
    parser.add_argument("--id", required=True)
    parser.add_argument("--name", required=True)
    parser.add_argument("--version", default="0.1.0")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--grammar", type=Path, help="GBNF file with a root rule")
    parser.add_argument("--interface", choices=("chat", "math", "classification"))
    parser.add_argument("--labels", type=parse_labels, help="JSON array of labels for classification")
    parser.add_argument("--system-prompt", default="")
    parser.add_argument("--scale", type=float, default=1.0)
    parser.add_argument("--temperature", type=float, default=0.8)
    parser.add_argument("--top-p", type=float, default=0.9)
    args = parser.parse_args()

    if args.interface == "classification":
        if args.grammar is None or args.labels is None:
            parser.error("classification requires --grammar and --labels")
    elif args.labels is not None:
        parser.error("--labels requires --interface classification")
    if args.id in {".", ".."} or not re.fullmatch(r"[A-Za-z0-9._-]{1,64}", args.id):
        parser.error("--id must be a single valid cartridge directory name")
    if not args.name.strip() or not args.version.strip():
        parser.error("--name and --version must be nonempty")
    if not math.isfinite(args.scale) or not 0 < args.scale <= 3.402823466e38:
        parser.error("--scale must be a positive finite float32")
    if not 0 <= args.temperature <= 5 or not 0 < args.top_p <= 1:
        parser.error("--temperature must be in [0, 5] and --top-p in (0, 1]")
    if args.output.suffix.lower() != ".cartridge":
        parser.error("--output must end in .cartridge")

    try:
        require_gguf(args.base)
        require_gguf(args.adapter)
        grammar = args.grammar.read_bytes() if args.grammar else None
        if grammar is not None and not grammar.strip():
            raise ValueError("The grammar file is empty")
        with args.base.open("rb") as stream:
            base_hash = hashlib.file_digest(stream, "sha256").hexdigest()
        manifest = {
            "schema_version": 1,
            "id": args.id,
            "name": args.name,
            "version": args.version,
            "base_model_sha256": base_hash,
            "adapter_file": "adapter.gguf",
            "scale": args.scale,
            "system_prompt": args.system_prompt,
            "sampling": {"temperature": args.temperature, "top_p": args.top_p},
        }
        if grammar is not None:
            manifest["grammar_file"] = "grammar.gbnf"
        if args.interface is not None:
            manifest["interface"] = args.interface
        if args.labels is not None:
            manifest["labels"] = args.labels
        with ZipFile(args.output, "x", ZIP_DEFLATED) as archive:
            archive.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=2))
            archive.write(args.adapter, "adapter.gguf")
            if grammar is not None:
                archive.writestr("grammar.gbnf", grammar)
    except (OSError, ValueError) as error:
        parser.error(str(error))
    print(f"{args.output}  base_model_sha256={base_hash}")


if __name__ == "__main__":
    main()
