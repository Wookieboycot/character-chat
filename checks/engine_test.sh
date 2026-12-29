#!/bin/bash
# Builds the engine for this computer and tests it with tiny models.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -c 'import numpy' 2>/dev/null || pip install --quiet numpy
work=${TMPDIR:-/tmp}/engine-test; llama=third_party/llama.cpp; mkdir -p "$work"
off=(); for p in COMMON TOOLS EXAMPLES TESTS SERVER APP; do off+=("-DLLAMA_BUILD_$p=OFF"); done
cmake -S $llama -B "$work" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF "${off[@]}" -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF > "$work/log.txt" || { tail "$work/log.txt"; exit 1; }
cmake --build "$work" --target llama -j"$(nproc)" >> "$work/log.txt" 2>&1 || { tail -30 "$work/log.txt"; exit 1; }
g++ -std=c++17 -O2 -Wall -Werror -I$llama/include -I$llama/ggml/include checks/engine_test.cpp app/src/main/cpp/engine.cpp \
  "$work"/src/libllama.a "$work"/ggml/src/libggml.a "$work"/ggml/src/libggml-cpu.a "$work"/ggml/src/libggml-base.a -lpthread -ldl -o "$work/engine_test"
for kind in 'llama-bpe <|eot_id|>' 'qwen35 <|im_end|>'; do
  python3 checks/make_tiny_model.py "$llama/models/ggml-vocab-${kind% *}.gguf" "$work/tiny.gguf"
  "$work/engine_test" "$work/tiny.gguf" "${kind#* }"
done
