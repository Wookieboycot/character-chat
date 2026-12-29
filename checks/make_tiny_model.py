"""Makes a tiny model with random weights and a real vocabulary, so tests can run without a multi-gigabyte download.

Its replies are nonsense. Usage: make_tiny_model.py <vocabulary.gguf> <out.gguf> [shape.gguf]
With a shape, the model has the same structure as that one, which is how the Qwen3.5 type gets tested.
"""
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).parent.parent / "third_party/llama.cpp/gguf-py"))
import gguf  # noqa: E402

source, out = sys.argv[1:3]
shape = gguf.GGUFReader(sys.argv[3]) if len(sys.argv) > 3 else None
reader = gguf.GGUFReader(source)
w = gguf.GGUFWriter(out, shape.fields["general.architecture"].contents() if shape else "llama")
vocab = 0
for name, field in reader.fields.items():
    if not name.startswith("tokenizer."):
        continue
    kind = field.types[0]
    value = field.contents()
    if name == "tokenizer.ggml.tokens":
        vocab = len(value)
    w.add_key_value(name, value, kind, field.types[-1] if kind == gguf.GGUFValueType.ARRAY else None)

if shape:
    for name, field in shape.fields.items():
        if name.startswith(("GGUF.", "tokenizer.", "general.architecture")) or name.endswith(".vocab_size"):
            continue
        kind = field.types[0]
        w.add_key_value(name, field.contents(), kind, field.types[-1] if kind == gguf.GGUFValueType.ARRAY else None)
    w.add_vocab_size(vocab)
    rng = np.random.default_rng(1)
    for t in shape.tensors:
        size = [int(x) for x in t.shape]
        while len(size) > 1 and size[-1] == 1:
            size.pop()
        size = size[::-1]
        data = np.array(t.data, np.float32).reshape(size)
        if t.name in ("token_embd.weight", "output.weight"):
            data = (rng.standard_normal((vocab, size[1])) * 0.05).astype(np.float32)
        w.add_tensor(t.name, data)
    w.write_header_to_file()
    w.write_kv_data_to_file()
    w.write_tensors_to_file()
    w.close()
    sys.exit()

EMBD, HEADS, FF, LAYERS = 64, 2, 128, 2
w.add_context_length(8192)
w.add_embedding_length(EMBD)
w.add_block_count(LAYERS)
w.add_feed_forward_length(FF)
w.add_head_count(HEADS)
w.add_head_count_kv(HEADS)
w.add_layer_norm_rms_eps(1e-5)
w.add_rope_dimension_count(EMBD // HEADS)
w.add_vocab_size(vocab)
rng = np.random.default_rng(1)


def add(name, *shape):
    w.add_tensor(name, (rng.standard_normal(shape) * 0.05).astype(np.float32))


add("token_embd.weight", vocab, EMBD)
add("output.weight", vocab, EMBD)
w.add_tensor("output_norm.weight", np.ones(EMBD, np.float32))
for i in range(LAYERS):
    b = f"blk.{i}."
    w.add_tensor(b + "attn_norm.weight", np.ones(EMBD, np.float32))
    w.add_tensor(b + "ffn_norm.weight", np.ones(EMBD, np.float32))
    for part in ("attn_q", "attn_k", "attn_v", "attn_output"):
        add(f"{b}{part}.weight", EMBD, EMBD)
    add(b + "ffn_gate.weight", FF, EMBD)
    add(b + "ffn_up.weight", FF, EMBD)
    add(b + "ffn_down.weight", EMBD, FF)
w.write_header_to_file()
w.write_kv_data_to_file()
w.write_tensors_to_file()
w.close()
