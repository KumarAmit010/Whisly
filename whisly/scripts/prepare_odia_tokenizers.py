"""Rebuild bundled BPE tables from the two pinned IndicTrans2 exports."""
import json
import struct
import urllib.request
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets/indictrans"


def load(manifest, name):
    url = f"https://huggingface.co/{manifest['repo']}/resolve/{manifest['revision']}/{name}.json"
    with urllib.request.urlopen(url, timeout=120) as response:
        return json.load(response)


def write_source(model):
    vocab = model["vocab"]
    singles = [(ord(text), index) for text, index in vocab.items() if len(text) == 1]
    merges = sorted(
        (vocab[left] << 32 | vocab[right], rank, vocab[left + right])
        for rank, (left, right) in enumerate(model["merges"])
    )
    with (ASSETS / "source.bin").open("wb") as output:
        output.write(struct.pack(">i", len(singles)))
        for row in singles:
            output.write(struct.pack(">ii", *row))
        output.write(struct.pack(">i", len(merges)))
        for row in merges:
            output.write(struct.pack(">qii", *row))


if __name__ == "__main__":
    for language in ("en", "hi"):
        config = json.loads((ASSETS / f"{language}.json").read_bytes())
        if language == "en":
            write_source(load(config, "tokenizer_src")["model"])
        size = load(config, "tokenizer_meta")["tgt_dict_size"]
        words = [""] * size
        for piece, token in load(config, "tokenizer_tgt")["model"]["vocab"].items():
            if token < size:
                words[token] = piece
        (ASSETS / f"{language}.vocab").write_bytes(("\n".join(words) + "\n").encode())

