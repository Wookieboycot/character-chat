#!/bin/bash
# Builds the engine for this computer and tests it with tiny models.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 -c 'import numpy' 2>/dev/null || pip install --quiet numpy
work=${TMPDIR:-/tmp}/engine-test; llama=third_party/llama.cpp; mkdir -p "$work"
off=(); for p in COMMON TOOLS EXAMPLES TESTS SERVER APP; do off+=("-DLLAMA_BUILD_$p=OFF"); done; off+=(-DLLAMA_BUILD_COMMON=ON -DLLAMA_BUILD_TESTS=ON)
cmake -S $llama -B "$work" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF "${off[@]}" -DLLAMA_CURL=OFF -DGGML_OPENMP=OFF > "$work/log.txt" || { tail "$work/log.txt"; exit 1; }
cmake --build "$work" --target llama test-llama-archs -j"$(nproc)" >> "$work/log.txt" 2>&1 || { tail -30 "$work/log.txt"; exit 1; }
g++ -std=c++17 -O2 -Wall -Werror -I$llama/include -I$llama/ggml/include checks/engine_test.cpp app/src/main/cpp/engine.cpp app/src/main/cpp/memory.cpp -Wl,--wrap=ggml_aligned_malloc,--wrap=ggml_aligned_free \
  "$work"/src/libllama.a "$work"/ggml/src/libggml.a "$work"/ggml/src/libggml-cpu.a "$work"/ggml/src/libggml-base.a -lpthread -ldl -o "$work/engine_test"
"$work/bin/test-llama-archs" -a '^qwen35$' -o "$work" > "$work/shape.txt" 2>&1 # the structure of the Qwen3.5 type, which can't step back by itself
for kind in 'llama-bpe <|eot_id|>' 'qwen35 <|im_end|>' 'qwen35 <|im_end|> qwen35-dense.gguf'; do
  read -r vocabulary marker shape <<< "$kind"
  python3 checks/make_tiny_model.py "$llama/models/ggml-vocab-$vocabulary.gguf" "$work/tiny.gguf" ${shape:+"$work/$shape"}
  mkdir -p "$work/states"
  for copy in 1 0; do "$work/engine_test" "$work/tiny.gguf" "$marker" "$work/states" $copy; done
done
